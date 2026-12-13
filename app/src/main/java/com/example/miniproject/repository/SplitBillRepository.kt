package com.example.miniproject.repository

import com.example.miniproject.SupabaseClient as MySupabaseClient
import com.example.miniproject.data.GroupMember
import com.example.miniproject.data.ParticipantGroup
import com.example.miniproject.data.SplitBill
import com.example.miniproject.data.SplitItem
import com.example.miniproject.data.SplitMember
import com.example.miniproject.data.SplitAllocation
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

class SplitBillRepository(
    private val supabase: io.github.jan.supabase.SupabaseClient = MySupabaseClient.instance
) {
    // Supabase generates every primary key (default gen_random_uuid()).
    // The UUIDs created in the UI are only temporary keys and are never sent to the database.
    private val json = Json { encodeDefaults = true }

    // Serialize a row but drop its id column so Supabase generates it.
    // created_at is dropped too: the database fills it in (default now()), and sending an empty
    // value makes Postgres reject the row ("invalid input syntax for type timestamp").
    private inline fun <reified T> noId(value: T, idColumn: String): JsonObject =
        JsonObject(json.encodeToJsonElement(value).jsonObject.filterKeys { it != idColumn && it != "created_at" })

    // created_at arrives as an ISO timestamp; bills without one sort last within their date
    private fun createdAtMillis(raw: String?): Long =
        raw?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0L

    // ==========================================
    // SPLIT BILL — CRUD
    // ==========================================
    suspend fun getSplitBillsForUser(userId: String): Result<List<SplitBill>> =
        withContext(Dispatchers.IO) {
            try {
                // Bills you created ...
                val own = supabase.postgrest["split_bills"]
                    .select {
                        filter { eq("user_id", userId) }
                    }
                    .decodeList<SplitBill>()

                // ... plus bills where you are a participant (a split_members row with your user id).
                // If this second lookup fails, still show your own bills.
                val shared = try {
                    val billIds = supabase.postgrest["split_members"]
                        .select { filter { eq("user_id", userId) } }
                        .decodeList<SplitMember>()
                        .map { it.splitBillId }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .filter { id -> own.none { it.splitBillId == id } }

                    if (billIds.isEmpty()) emptyList()
                    else supabase.postgrest["split_bills"]
                        .select { filter { isIn("split_bill_id", billIds) } }
                        .decodeList<SplitBill>()
                } catch (e: Exception) {
                    android.util.Log.e("SplitBillRepo", "loading shared bills failed", e)
                    emptyList()
                }

                // Newest bill date first; on the same date, the most recently created bill first
                Result.success(
                    (own + shared).distinctBy { it.splitBillId }.sortedWith(
                        compareByDescending<SplitBill> { it.billDate.take(10) }
                            .thenByDescending { createdAtMillis(it.createdAt) }
                    )
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun getSplitBill(splitBillId: String): Result<SplitBill> =
        withContext(Dispatchers.IO) {
            try {
                val bill = supabase.postgrest["split_bills"]
                    .select { filter { eq("split_bill_id", splitBillId) } }
                    .decodeSingle<SplitBill>()
                Result.success(bill)
            } catch (e: Exception) {
                android.util.Log.e("SplitBillRepo", "getSplitBill failed", e)
                Result.failure(e)
            }
        }

    suspend fun createSplitBill(bill: SplitBill): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val result = supabase.postgrest["split_bills"]
                    .insert(noId(bill, "split_bill_id")) { select() }
                    .decodeSingle<SplitBill>()
                Result.success(result.splitBillId)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun updateSplitBill(bill: SplitBill): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                supabase.postgrest["split_bills"]
                    .update(noId(bill, "split_bill_id")) {
                        filter { eq("split_bill_id", bill.splitBillId) }
                    }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun deleteSplitBill(splitBillId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                supabase.postgrest["split_bills"]
                    .delete {
                        filter { eq("split_bill_id", splitBillId) }
                    }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun updateStatus(splitBillId: String, status: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                supabase.postgrest["split_bills"]
                    .update(mapOf("status" to status)) {
                        filter { eq("split_bill_id", splitBillId) }
                    }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    // ==========================================
    // SPLIT MEMBER — CRUD
    // ==========================================
    suspend fun getMembers(splitBillId: String): Result<List<SplitMember>> =
        withContext(Dispatchers.IO) {
            try {
                val list = supabase.postgrest["split_members"]
                    .select {
                        filter { eq("split_bill_id", splitBillId) }
                    }
                    .decodeList<SplitMember>()
                Result.success(list)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun addMember(member: SplitMember): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val result = supabase.postgrest["split_members"]
                    .insert(noId(member, "split_member_id")) { select() }
                    .decodeSingle<SplitMember>()
                Result.success(result.splitMemberId)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun removeMember(splitMemberId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                supabase.postgrest["split_members"]
                    .delete {
                        filter { eq("split_member_id", splitMemberId) }
                    }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    // ==========================================
    // SPLIT ITEM — CRUD
    // ==========================================
    suspend fun getItems(splitBillId: String): Result<List<SplitItem>> =
        withContext(Dispatchers.IO) {
            try {
                val list = supabase.postgrest["split_items"]
                    .select {
                        filter { eq("split_bill_id", splitBillId) }
                    }
                    .decodeList<SplitItem>()
                Result.success(list)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun addItem(item: SplitItem): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val result = supabase.postgrest["split_items"]
                    .insert(noId(item, "split_item_id")) { select() }
                    .decodeSingle<SplitItem>()
                Result.success(result.splitItemId)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun deleteItem(splitItemId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                supabase.postgrest["split_items"]
                    .delete {
                        filter { eq("split_item_id", splitItemId) }
                    }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    // ==========================================
    // SPLIT ALLOCATION — CRUD
    // ==========================================
    suspend fun getAllocations(splitBillId: String): Result<List<SplitAllocation>> =
        withContext(Dispatchers.IO) {
            try {
                val items = supabase.postgrest["split_items"]
                    .select { filter { eq("split_bill_id", splitBillId) } }
                    .decodeList<SplitItem>()

                val allAllocations = mutableListOf<SplitAllocation>()
                items.forEach { item ->
                    val allocations = supabase.postgrest["split_allocations"]
                        .select { filter { eq("split_item_id", item.splitItemId) } }
                        .decodeList<SplitAllocation>()
                    allAllocations.addAll(allocations)
                }
                Result.success(allAllocations)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun getAllocationsByItem(splitItemId: String): Result<List<SplitAllocation>> =
        withContext(Dispatchers.IO) {
            try {
                val list = supabase.postgrest["split_allocations"]
                    .select { filter { eq("split_item_id", splitItemId) } }
                    .decodeList<SplitAllocation>()
                Result.success(list)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun addAllocation(allocation: SplitAllocation): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val result = supabase.postgrest["split_allocations"]
                    .insert(noId(allocation, "split_allocation_id")) { select() }
                    .decodeSingle<SplitAllocation>()
                Result.success(result.splitAllocationId)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun updateAllocation(allocation: SplitAllocation): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                supabase.postgrest["split_allocations"]
                    .update(allocation) {
                        filter { eq("split_allocation_id", allocation.splitAllocationId) }
                    }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun markAsPaid(splitAllocationId: String, paidAt: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val updated = supabase.postgrest["split_allocations"]
                    .update(buildJsonObject {
                        put("is_paid", true)
                        put("paid_at", java.time.Instant.ofEpochMilli(paidAt).toString())
                    }) {
                        select()
                        filter { eq("split_allocation_id", splitAllocationId) }
                    }
                    .decodeList<JsonObject>()

                if (updated.isEmpty()) {
                    Result.failure(Exception("Could not mark this share as paid (no permission or row not found)"))
                } else {
                    Result.success(Unit)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    // ==========================================
    // PARTICIPANT GROUP — CRUD
    suspend fun getGroupsForUser(userId: String): Result<List<ParticipantGroup>> =
        withContext(Dispatchers.IO) {
            try {
                val owned = supabase.postgrest["participant_group"]
                    .select { filter { eq("user_id", userId) } }
                    .decodeList<ParticipantGroup>()

                val ownedIds = owned.map { it.groupId }.toSet()
                val sharedIds = supabase.postgrest["participant_group_members"]
                    .select { filter { eq("user_id", userId) } }
                    .decodeList<GroupMember>()
                    .map { it.groupId }
                    .distinct()
                    .filter { it !in ownedIds }

                val shared = if (sharedIds.isEmpty()) emptyList() else
                    supabase.postgrest["participant_group"]
                        .select { filter { isIn("group_id", sharedIds) } }
                        .decodeList<ParticipantGroup>()

                Result.success(owned + shared)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun createGroup(group: ParticipantGroup): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val result = supabase.postgrest["participant_group"]
                    .insert(noId(group, "group_id")) { select() }
                    .decodeSingle<ParticipantGroup>()
                Result.success(result.groupId)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun deleteGroup(groupId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                supabase.postgrest["participant_group"]
                    .delete { filter { eq("group_id", groupId) } }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun createGroupWithMembers(
        group: ParticipantGroup,
        members: List<GroupMember>
    ): Result<String> =
        withContext(Dispatchers.IO) {
            var groupId: String? = null
            try {
                val newGroupId = createGroup(group).getOrThrow()
                groupId = newGroupId
                if (members.isNotEmpty()) {
                    // NOTE: "group_member_id" must match the @SerialName of GroupMember's id column
                    supabase.postgrest["participant_group_members"]
                        .insert(members.map { noId(it.copy(groupId = newGroupId), "group_member_id") })
                }
                Result.success(newGroupId)
            } catch (e: Exception) {
                android.util.Log.e("SplitBillRepo", "createGroupWithMembers failed", e)
                groupId?.let { deleteGroup(it) }
                Result.failure(e)
            }
        }

    suspend fun getGroupMembers(groupId: String): Result<List<GroupMember>> =
        withContext(Dispatchers.IO) {
            try {
                val list = supabase.postgrest["participant_group_members"]
                    .select { filter { eq("group_id", groupId) } }
                    .decodeList<GroupMember>()
                Result.success(list)
            } catch (e: Exception) {
                android.util.Log.e("SplitBillRepo", "getGroupMembers failed", e)
                Result.failure(e)
            }
        }

    // ==========================================
    // BATCH CREATE
    // ==========================================
    data class SplitBillData(
        val bill: SplitBill,
        val members: List<SplitMember>,
        val items: List<SplitItem>,
        val allocations: List<SplitAllocation>
    )

    suspend fun createCompleteSplitBill(data: SplitBillData): Result<String> =
        withContext(Dispatchers.IO) {
            var billId: String? = null
            try {
                val newBillId = createSplitBill(data.bill).getOrThrow()
                billId = newBillId

                // temp id (from the UI) -> real id (from Supabase)
                val memberIds = mutableMapOf<String, String>()
                data.members.forEach { m ->
                    memberIds[m.splitMemberId] =
                        addMember(m.copy(splitBillId = newBillId)).getOrThrow()
                }

                val itemIds = mutableMapOf<String, String>()
                data.items.forEach { i ->
                    itemIds[i.splitItemId] = addItem(
                        i.copy(
                            splitBillId = newBillId,
                            payerId = i.payerId?.let { memberIds[it] }
                        )
                    ).getOrThrow()
                }

                data.allocations.forEach { a ->
                    addAllocation(
                        a.copy(
                            splitItemId = itemIds.getValue(a.splitItemId),
                            splitMemberId = memberIds.getValue(a.splitMemberId),
                            payerId = a.payerId?.let { memberIds[it] }
                        )
                    ).getOrThrow()
                }
                Result.success(newBillId)
            } catch (e: Exception) {
                android.util.Log.e("SplitBillRepo", "createCompleteSplitBill failed", e)
                // Don't leave a half-created bill behind
                billId?.let { deleteSplitBill(it) }
                Result.failure(e)
            }
        }

    // Replace everything inside an existing bill. The new rows are inserted first and the old rows
    // removed afterwards, so a failure half way never leaves the bill empty.
    suspend fun updateCompleteSplitBill(billId: String, data: SplitBillData): Result<Unit> =
        withContext(Dispatchers.IO) {
            val newMemberIds = mutableListOf<String>()
            val newItemIds = mutableListOf<String>()
            val newAllocationIds = mutableListOf<String>()
            try {
                val oldMemberIds = getMembers(billId).getOrThrow().map { it.splitMemberId }
                val oldItemIds = getItems(billId).getOrThrow().map { it.splitItemId }
                val oldAllocationIds = getAllocations(billId).getOrThrow().map { it.splitAllocationId }

                // 1. insert the new rows (temp id from the UI -> real id from Supabase)
                val memberIds = mutableMapOf<String, String>()
                data.members.forEach { m ->
                    val id = addMember(m.copy(splitBillId = billId)).getOrThrow()
                    memberIds[m.splitMemberId] = id
                    newMemberIds += id
                }
                val itemIds = mutableMapOf<String, String>()
                data.items.forEach { i ->
                    val id = addItem(
                        i.copy(splitBillId = billId, payerId = i.payerId?.let { memberIds[it] })
                    ).getOrThrow()
                    itemIds[i.splitItemId] = id
                    newItemIds += id
                }
                data.allocations.forEach { a ->
                    val id = addAllocation(
                        a.copy(
                            splitItemId = itemIds.getValue(a.splitItemId),
                            splitMemberId = memberIds.getValue(a.splitMemberId),
                            payerId = a.payerId?.let { memberIds[it] }
                        )
                    ).getOrThrow()
                    newAllocationIds += id
                }

                // 2. remove the old rows
                if (oldAllocationIds.isNotEmpty()) {
                    supabase.postgrest["split_allocations"]
                        .delete { filter { isIn("split_allocation_id", oldAllocationIds) } }
                }
                if (oldItemIds.isNotEmpty()) {
                    supabase.postgrest["split_items"]
                        .delete { filter { isIn("split_item_id", oldItemIds) } }
                }
                if (oldMemberIds.isNotEmpty()) {
                    supabase.postgrest["split_members"]
                        .delete { filter { isIn("split_member_id", oldMemberIds) } }
                }

                // 3. update the bill row itself
                supabase.postgrest["split_bills"]
                    .update(noId(data.bill, "split_bill_id")) {
                        filter { eq("split_bill_id", billId) }
                    }
                Result.success(Unit)
            } catch (e: Exception) {
                android.util.Log.e("SplitBillRepo", "updateCompleteSplitBill failed", e)
                // undo the rows inserted in step 1
                runCatching {
                    if (newAllocationIds.isNotEmpty()) supabase.postgrest["split_allocations"]
                        .delete { filter { isIn("split_allocation_id", newAllocationIds) } }
                    if (newItemIds.isNotEmpty()) supabase.postgrest["split_items"]
                        .delete { filter { isIn("split_item_id", newItemIds) } }
                    if (newMemberIds.isNotEmpty()) supabase.postgrest["split_members"]
                        .delete { filter { isIn("split_member_id", newMemberIds) } }
                }
                Result.failure(e)
            }
        }

    // Rename a group and replace its people (new people inserted first, old ones removed after)
    suspend fun updateGroupWithMembers(
        group: ParticipantGroup,
        members: List<GroupMember>
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val oldIds = getGroupMembers(group.groupId).getOrThrow().map { it.groupMemberId }

                if (members.isNotEmpty()) {
                    // NOTE: "group_member_id" must match the @SerialName of GroupMember's id column
                    supabase.postgrest["participant_group_members"]
                        .insert(members.map { noId(it.copy(groupId = group.groupId), "group_member_id") })
                }
                if (oldIds.isNotEmpty()) {
                    supabase.postgrest["participant_group_members"]
                        .delete { filter { isIn("group_member_id", oldIds) } }
                }
                supabase.postgrest["participant_group"]
                    .update(buildJsonObject { put("name", group.name) }) {
                        filter { eq("group_id", group.groupId) }
                    }
                Result.success(Unit)
            } catch (e: Exception) {
                android.util.Log.e("SplitBillRepo", "updateGroupWithMembers failed", e)
                Result.failure(e)
            }
        }

    // ==========================================
    // USER SEARCH
    // ==========================================
    // Map<String, Any> can't be decoded by kotlinx.serialization (Any has no serializer),
    // which made every search throw. Decode to JsonObject and flatten to strings instead.
    suspend fun searchUserById(userId: String): Result<Map<String, String>?> =
        withContext(Dispatchers.IO) {
            try {
                val user = supabase.postgrest["profiles"]
                    .select {
                        filter { eq("User_id", userId) }
                        limit(1)
                    }
                    .decodeSingleOrNull<JsonObject>()

                android.util.Log.d("SplitBillRepo", "searchUserById($userId) -> $user")
                Result.success(
                    user?.entries
                        ?.mapNotNull { (key, value) ->
                            (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
                        }
                        ?.toMap()
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
}
