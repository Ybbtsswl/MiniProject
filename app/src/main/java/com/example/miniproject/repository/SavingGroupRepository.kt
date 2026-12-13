package com.example.miniproject.repository

import com.example.miniproject.SupabaseClient
import com.example.miniproject.data.*
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class SavingGroupRepository {
    private val supabase = SupabaseClient.instance

    suspend fun pendingInvitations(userId: String): Result<List<PendingSavingGroupInvitation>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val invitations = supabase.from("saving_group_invitations").select {
                    filter {
                        eq("invitee_id", userId)
                        eq("status", "PENDING")
                    }
                    order("created_at", Order.DESCENDING)
                }.decodeList<SavingGroupInvitationRecord>()
                if (invitations.isEmpty()) return@runCatching emptyList()
                // Names are optional enrichment: their failure must not hide an invitation.
                val groups = runCatching { supabase.from("saving_groups").select {
                    filter { isIn("group_id", invitations.map { it.groupId }.distinct()) }
                }.decodeList<SavingGroupRecord>().associateBy { it.groupId } }
                    .getOrElse { if (it is CancellationException) throw it else emptyMap() }
                val users = runCatching { supabase.from("saving_group_user_directory").select {
                    filter { isIn("id", invitations.map { it.inviterId }.distinct()) }
                }.decodeList<SavingGroupDirectoryUser>().associateBy { it.id } }
                    .getOrElse { if (it is CancellationException) throw it else emptyMap() }
                invitations.map { invitation ->
                    PendingSavingGroupInvitation(
                        invitationId = invitation.invitationId,
                        groupName = groups[invitation.groupId]?.groupName ?: "Savings group",
                        inviterName = users[invitation.inviterId]?.fullName
                            ?.takeIf { it.isNotBlank() } ?: "Group owner",
                    )
                }
            }
        }

    suspend fun load(): Result<SavingGroupData> = withContext(Dispatchers.IO) {
        runCatching {
            val groups =
                supabase.from("saving_groups").select {
                    order("created_at", Order.DESCENDING)
                }.decodeList<SavingGroupRecord>()

            val groupIds = groups.map { it.groupId }
            val members = if (groupIds.isEmpty()) emptyList() else
                supabase.from("saving_group_members").select {
                    filter { isIn("group_id", groupIds) }
                }.decodeList<SavingGroupMemberRecord>()
            val invitations = if (groupIds.isEmpty()) emptyList() else
                supabase.from("saving_group_invitations").select {
                    filter { isIn("group_id", groupIds) }
                }.decodeList<SavingGroupInvitationRecord>()
            val contributions = if (groupIds.isEmpty()) emptyList() else
                supabase.from("saving_group_contributions").select {
                    filter { isIn("group_id", groupIds) }
                }.decodeList<SavingGroupContributionRecord>()
            val users =
                supabase.from("saving_group_user_directory").select()
                    .decodeList<SavingGroupDirectoryUser>()

            SavingGroupData(groups, members, invitations, contributions, users)
        }
    }

    suspend fun createGroup(
        name: String,
        target: Double,
        start: String,
        deadline: String,
    ): Result<SavingGroupRecord> = withContext(Dispatchers.IO) {
        runCatching {
            // The database function derives the owner from auth.uid(). This prevents a stale or
            // mismatched client owner ID from being rejected by the saving_groups RLS policy.
            supabase.postgrest
                .rpc(
                    "create_saving_group",
                    parameters =
                        buildJsonObject {
                            put("p_group_name", name)
                            put("p_target_amount", target)
                            put("p_start_date", start)
                            put("p_deadline", deadline)
                        },
                )
                // This RPC returns a single composite object, not an array of rows.
                .decodeAs<SavingGroupRecord>()
        }
    }

    suspend fun invite(groupId: String, inviterId: String, inviteeId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val authenticatedId = supabase.auth.currentUserOrNull()?.id
                    ?: error("Please sign in before inviting members.")
                val group = supabase.from("saving_groups").select {
                    filter { eq("group_id", groupId) }
                }.decodeSingleOrNull<SavingGroupRecord>()
                require(group?.ownerId == authenticatedId && inviterId == authenticatedId) {
                    "Only the group owner can invite members."
                }
                supabase.from("saving_group_invitations").insert(
                    buildJsonObject {
                        put("group_id", groupId)
                        put("inviter_id", authenticatedId)
                        put("invitee_id", inviteeId)
                    }
                )
                Unit
            }
        }

    suspend fun updateGroup(
        groupId: String,
        ownerId: String,
        name: String,
        target: Double,
        start: String,
        deadline: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            supabase.from("saving_groups").update(
                buildJsonObject {
                    put("group_name", name)
                    put("target_amount", target)
                    put("start_date", start)
                    put("deadline", deadline)
                }
            ) {
                filter {
                    eq("group_id", groupId)
                    eq("owner_id", ownerId)
                }
            }
            Unit
        }
    }

    suspend fun deleteMember(groupId: String, memberId: String, ownerId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                supabase.from("saving_group_members").delete {
                    filter {
                        eq("group_id", groupId)
                        eq("user_id", memberId)
                    }
                }
                Unit
            }
        }

    suspend fun respond(invitationId: String, status: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                supabase.from("saving_group_invitations").update(
                    buildJsonObject { put("status", status) }
                ) { filter { eq("invitation_id", invitationId) } }
                Unit
            }
        }

    suspend fun contribute(groupId: String, userId: String, amount: Double): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                supabase.from("saving_group_contributions").insert(
                    buildJsonObject {
                        put("group_id", groupId)
                        put("user_id", userId)
                        put("amount", amount)
                    }
                )
                Unit
            }
        }

    suspend fun replaceOwnContribution(groupId: String, userId: String, amount: Double): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                // Keep one logical total for the member: clear all previous rows,
                // then insert the replacement value once.
                supabase.from("saving_group_contributions").update(
                    buildJsonObject { put("amount", 0.0) }
                ) {
                    filter {
                        eq("group_id", groupId)
                        eq("user_id", userId)
                    }
                }
                val remaining = supabase.from("saving_group_contributions").select {
                    filter {
                        eq("group_id", groupId)
                        eq("user_id", userId)
                    }
                }.decodeList<SavingGroupContributionRecord>()
                check(remaining.all { it.amount == 0.0 }) {
                    "Unable to replace the contribution. Apply the contribution update policy in Supabase."
                }
                if (amount > 0.0) {
                    supabase.from("saving_group_contributions").insert(
                        buildJsonObject {
                            put("group_id", groupId)
                            put("user_id", userId)
                            put("amount", amount)
                        }
                    )
                }
                Unit
            }
        }

    suspend fun deleteGroup(groupId: String, ownerId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                supabase.from("saving_groups").delete {
                    filter {
                        eq("group_id", groupId)
                        eq("owner_id", ownerId)
                    }
                }
                Unit
            }
        }
}
