/*
 * ============================================================================
 * Module 2: Savings Management (FR-SVG-001 to FR-SVG-009)
 * File: SavingsManagement.kt
 * ============================================================================
 */
package com.example.miniproject.screen.management

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.DialogProperties
import com.example.miniproject.ui.theme.MoneeBorder
import com.example.miniproject.ui.theme.MoneeButtonBrush
import com.example.miniproject.ui.theme.MoneeGradientButton
import com.example.miniproject.ui.theme.MoneeInk
import com.example.miniproject.ui.theme.MoneeMuted
import com.example.miniproject.screen.ProfileAvatarImage
import java.time.LocalDate
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.launch

// ============================================================================
// 1. SAVINGS & GROUP CHALLENGE DATA MODELS (MATCHING UML CLASS DIAGRAM)
// ============================================================================
enum class SavingsSubTab(val label: String) {
    PERSONAL("Personal Goals"),
    GROUP("Group Goals"),
}

data class SavingsContribution(val id: String, val amount: Double, val date: String)

/**
 * UML Entity: Saving Goal +String goalId, +String userId, +String goalName, +String description,
 * +double targetAmount, +double currentAmount, +double remainingAmount, +String deadline, +double
 * progressPercentage, +String status = "ACTIVE"
 */
data class SavingGoal(
    val goalId: String,
    val userId: String,
    val goalName: String,
    val description: String = "",
    val targetAmount: Double,
    val currentAmount: Double = 0.0,
    val remainingAmount: Double = max(0.0, targetAmount - currentAmount),
    val deadline: String,
    val progressPercentage: Double =
        if (targetAmount > 0.0) min(100.0, (currentAmount / targetAmount) * 100.0) else 0.0,
    val status: String = "ACTIVE", // "ACTIVE" | "COMPLETED" | "EXPIRED"
    val startDate: String = LocalDate.now().toString(),
    val contributions: List<SavingsContribution> = emptyList(),
)

data class RegisteredUser(
    val id: String,
    val name: String,
    val email: String,
    val initials: String,
    val avatarColor: Color,
    val avatarUrl: String? = null,
)

data class GroupMemberProgress(
    val name: String,
    val goal: String,
    val saved: Double,
    val targetShare: Double,
    val isMe: Boolean = false,
    val userId: String = "",
) {
    val progressPct: Double
        get() = if (targetShare > 0.0) min(100.0, (saved / targetShare) * 100.0) else 0.0
}

data class GroupInvitation(
    val userId: String,
    val name: String,
    val status: String, // "Pending" | "Accepted" | "Declined"
)

data class GroupChallenge(
    val id: String,
    val name: String,
    val owner: String,
    val target: Double,
    val startDate: String,
    val deadline: String,
    val members: List<GroupMemberProgress>,
    val invitations: List<GroupInvitation> = emptyList(),
    val ownerId: String = "",
) {
    val totalSaved: Double
        get() = members.sumOf { it.saved }

    val progressPct: Double
        get() = if (target > 0.0) min(100.0, (totalSaved / target) * 100.0) else 0.0

    val successMessage: String?
        get() {
            val me = members.firstOrNull { it.isMe } ?: return null
            val others = members.filterNot { it.isMe }
            val isWinner = others.isNotEmpty() && others.all { me.saved > it.saved }
            val exceedsTarget = me.targetShare > 0.0 && me.saved > me.targetShare
            return when {
                isWinner && exceedsTarget ->
                    "Congratulation you are the winner and your savings is more than the target in this group savings."
                isWinner -> "Congratulation you are the winner in the group savings"
                exceedsTarget -> "Congratulation your savings is more than the target"
                else -> null
            }
        }
}

data class PendingGroupInvite(
    val id: String,
    val challengeName: String,
    val invitedBy: String,
    val target: Double,
    val startDate: String,
    val deadline: String,
    val members: List<GroupMemberProgress>,
)

fun computeSavingGoalStatus(currentAmount: Double, targetAmount: Double, deadline: String): String {
    if (currentAmount >= targetAmount) return "COMPLETED"
    val today = LocalDate.now()
    val dl = runCatching { LocalDate.parse(deadline) }.getOrNull()
    return if (dl != null && dl.isBefore(today)) "EXPIRED" else "ACTIVE"
}

// ============================================================================
// 2. SAVINGS VIEWMODEL
// ============================================================================
// ============================================================================
// 3. SAVINGS MANAGEMENT SCREEN & DIALOGS
// ============================================================================
@Composable
fun SavingsManagementScreen(
    vm: SavingsViewModel,
    isOffline: Boolean = false,
    showMessage: (String) -> Unit,
    onAddGoal: () -> Unit,
    onCreateChallengeScreenChange: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var editingGoal by remember { mutableStateOf<SavingGoal?>(null) }
    var deletingGoal by remember { mutableStateOf<SavingGoal?>(null) }
    var detailsGoalId by remember { mutableStateOf<String?>(null) }

    var showCreateChallengeDialog by remember { mutableStateOf(false) }
    var inviteChallengeId by remember { mutableStateOf<String?>(null) }
    var groupContribChallengeId by remember { mutableStateOf<String?>(null) }
    var groupInviteError by remember { mutableStateOf<String?>(null) }
    var deletingChallenge by remember { mutableStateOf<GroupChallenge?>(null) }
    var editingChallenge by remember { mutableStateOf<GroupChallenge?>(null) }
    var deletingMember by remember { mutableStateOf<Pair<GroupChallenge, GroupMemberProgress>?>(null) }
    var editingGroupContribution by remember { mutableStateOf<Pair<String, Double>?>(null) }

    if (editingChallenge != null) {
        val challenge = editingChallenge!!
        CreateGroupChallengeScreen(
            initial = challenge,
            title = "Edit Group Challenge",
            confirmText = "Save Changes",
            onBack = {
                editingChallenge = null
                onCreateChallengeScreenChange(false)
            },
            onCreate = { name, target, start, dl ->
                scope.launch {
                    vm.updateGroupChallenge(challenge.id, name, target, start, dl)
                        .onSuccess {
                            editingChallenge = null
                            onCreateChallengeScreenChange(false)
                            showMessage(it)
                        }
                        .onFailure { showMessage(it.message ?: "Unable to update group challenge.") }
                }
            },
        )
        return
    }

    if (showCreateChallengeDialog) {
        CreateGroupChallengeScreen(
            onBack = {
                showCreateChallengeDialog = false
                onCreateChallengeScreenChange(false)
            },
            onCreate = { name, target, start, dl ->
                scope.launch {
                    vm.createGroupChallenge(name, target, start, dl)
                        .onSuccess {
                            showCreateChallengeDialog = false
                            onCreateChallengeScreenChange(false)
                            showMessage(it)
                        }
                        .onFailure { showMessage(it.message ?: "Invalid input") }
                }
            },
        )
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier =
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
                        .clip(RoundedCornerShape(50.dp))
                        .background(MoneeColors.CardWhite)
                        .border(1.dp, MoneeBorder, RoundedCornerShape(50.dp))
                        .padding(4.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    SavingsSubTab.values().forEach { sub ->
                        val active = vm.savingsSubTab == sub
                        Box(
                            modifier =
                                Modifier.weight(1f)
                                    .clip(RoundedCornerShape(50.dp))
                                    .then(
                                        if (active) Modifier.background(MoneeButtonBrush)
                                        else Modifier.background(Color.Transparent)
                                    )
                                    .clickable {
                                        vm.savingsSubTab = sub
                                        vm.selectedChallengeId = null
                                    }
                                    .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    sub.label,
                                    fontSize = 16.sp,
                                    fontWeight =
                                        if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (active) MoneeInk else MoneeMuted,
                                )
                                if (
                                    sub == SavingsSubTab.GROUP &&
                                        vm.pendingInvitations.isNotEmpty()
                                ) {
                                    Surface(
                                        color = MoneeColors.WarningOrange,
                                        shape = CircleShape,
                                    ) {
                                        Text(
                                            "${vm.pendingInvitations.size}",
                                            color = Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier =
                                                Modifier.padding(
                                                    horizontal = 5.dp,
                                                    vertical = 1.dp,
                                                ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (vm.savingsSubTab == SavingsSubTab.PERSONAL) {
            val totalTarget = vm.savingsGoals.sumOf { it.targetAmount }
            val totalSaved = vm.savingsGoals.sumOf { it.currentAmount }
            val overallPct =
                if (totalTarget > 0.0) min(100.0, (totalSaved / totalTarget) * 100.0) else 0.0

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                    PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Box(
                        modifier =
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            MoneeColors.HeroStart,
                                            MoneeColors.HeroMiddle,
                                            MoneeColors.HeroEnd,
                                        )
                                    )
                                )
                                .padding(16.dp)
                    ) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "TOTAL PERSONAL SAVINGS",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MoneeColors.InkDark.copy(alpha = 0.75f),
                                )
                                Surface(
                                    color = MoneeColors.InkDark.copy(alpha = 0.1f),
                                    shape = RoundedCornerShape(50),
                                ) {
                                    Text(
                                        String.format(Locale.US, "%.1f%%", overallPct),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MoneeColors.InkDark,
                                        modifier =
                                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                            Text(
                                formatRM(totalSaved),
                                fontSize = 24.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = MoneeColors.InkDark,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(
                                progress = { (overallPct / 100.0).toFloat() },
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(50)),
                                color = MoneeColors.InkDark,
                                trackColor = MoneeColors.InkDark.copy(alpha = 0.15f),
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "Target: ${formatRM(totalTarget)}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MoneeColors.InkDark,
                                )
                                Text(
                                    "Remaining: ${formatRM(max(0.0, totalTarget - totalSaved))}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MoneeColors.InkDark,
                                )
                            }
                        }
                    }
                }

                item {
                    Text(
                        "YOUR GOALS (${vm.savingsGoals.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MoneeColors.Slate500,
                    )
                        if (isOffline && vm.savingsGoals.isEmpty()) {
                            Text(
                                "No internet. This data will be saved on your phone. It will sync when you're online.",
                                color = MoneeColors.DangerRed,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            )
                        }
                }

                items(vm.savingsGoals, key = { it.goalId }) { goal ->
                    SavingsGoalCard(
                        goal = goal,
                        onViewDetails = { detailsGoalId = goal.goalId },
                        onEdit = { editingGoal = goal },
                        onDelete = { deletingGoal = goal },
                    )
                }
            }
        } else {
            val selectedCh = vm.groupChallenges.find { it.id == vm.selectedChallengeId }
            if (selectedCh != null) {
                GroupChallengeDetailContent(
                    challenge = selectedCh,
                    inviteError = groupInviteError,
                    onBack = { vm.selectedChallengeId = null },
                    onInvite = {
                        if (isOffline) {
                            groupInviteError = "No internet. You cannot invite other users until you are online."
                        } else if (selectedCh.ownerId == vm.currentUserId) {
                            groupInviteError = null
                            inviteChallengeId = selectedCh.id
                        } else {
                            groupInviteError = null
                            showMessage("Only the group owner can invite members.")
                        }
                    },
                    onContribute = { groupContribChallengeId = selectedCh.id },
                    onEdit = {
                        if (selectedCh.ownerId == vm.currentUserId) {
                            editingChallenge = selectedCh
                            onCreateChallengeScreenChange(true)
                        } else {
                            showMessage("Only the group owner can edit this challenge.")
                        }
                    },
                    onRemoveMember = { member -> deletingMember = selectedCh to member },
                    onEditContribution = { member -> editingGroupContribution = selectedCh.id to member.saved },
                    onRemove = { deletingChallenge = selectedCh },
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (vm.pendingInvitations.isNotEmpty()) {
                        item {
                            Text(
                                "PENDING INVITATIONS (${vm.pendingInvitations.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MoneeColors.WarningOrange,
                            )
                        }
                        items(vm.pendingInvitations, key = { it.id }) { inv ->
                            Surface(
                                color = MoneeColors.WarningBg,
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(1.dp, MoneeColors.WarningBorder),
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        inv.challengeName,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MoneeColors.InkDark,
                                    )
                                    Text(
                                        "Invited by ${inv.invitedBy} · Target ${formatRM(inv.target)}",
                                        fontSize = 11.sp,
                                        color = MoneeColors.Slate700,
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    vm.respondToInvitation(inv.id, false)
                                                        .onSuccess(showMessage)
                                                        .onFailure { showMessage(it.message ?: "Unable to decline invitation.") }
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(10.dp),
                                        ) {
                                            Text(
                                                "Decline",
                                                color = MoneeColors.Slate700,
                                                fontSize = 12.sp,
                                            )
                                        }
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    vm.respondToInvitation(inv.id, true)
                                                        .onSuccess(showMessage)
                                                        .onFailure { showMessage(it.message ?: "Unable to accept invitation.") }
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(10.dp),
                                            colors =
                                                ButtonDefaults.buttonColors(
                                                    containerColor = MoneeColors.BrandYellow,
                                                    contentColor = Color(0xFF202020),
                                                ),
                                        ) {
                                            Text(
                                                "Accept",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "GROUP CHALLENGES (${vm.groupChallenges.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MoneeColors.Slate500,
                            )
                        }
                    }

                    if (isOffline && vm.groupChallenges.isEmpty()) {
                        item {
                            Text(
                                "No internet. This data will be saved on your phone. It will sync when you're online.",
                                color = MoneeColors.DangerRed,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    items(vm.groupChallenges, key = { it.id }) { ch ->
                        Surface(
                            color = MoneeColors.CardWhite,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, MoneeColors.Slate100),
                            modifier =
                                Modifier.fillMaxWidth().clickable { vm.selectedChallengeId = ch.id },
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column {
                                        Text(
                                            ch.name,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MoneeColors.InkDark,
                                        )
                                        Text(
                                            "${ch.members.size} members · Due ${formatShortDate(ch.deadline)}",
                                            fontSize = 11.sp,
                                            color = MoneeColors.Slate400,
                                        )
                                    }
                                    Surface(
                                        color = MoneeColors.BrandBadgeBg,
                                        shape = RoundedCornerShape(50),
                                    ) {
                                        Text(
                                            String.format(Locale.US, "%.1f%%", ch.progressPct),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MoneeColors.BrandDarkGold,
                                            modifier =
                                                Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                LinearProgressIndicator(
                                    progress = { (ch.progressPct / 100.0).toFloat() },
                                    modifier =
                                        Modifier.fillMaxWidth()
                                            .height(7.dp)
                                            .clip(RoundedCornerShape(50)),
                                    color = MoneeColors.BrandGold,
                                    trackColor = MoneeColors.Slate100,
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        "${formatRM(ch.totalSaved)} / ${formatRM(ch.target)}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MoneeColors.Slate700,
                                    )
                                    Text(
                                        "View Group >",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MoneeColors.BrandDarkGold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        } // Content column

        // Personal goals use the same persistent bottom action as Expenses.
        if (vm.savingsSubTab == SavingsSubTab.PERSONAL ||
            (vm.savingsSubTab == SavingsSubTab.GROUP && vm.selectedChallengeId == null)
        ) {
            Box(
                modifier =
                    Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(listOf(Color.Transparent, MoneeColors.CardWhite))
                        )
                        .navigationBarsPadding()
                        .padding(top = 24.dp, bottom = 16.dp)
            ) {
                MoneeGradientButton(
                    onClick = {
                        if (vm.savingsSubTab == SavingsSubTab.PERSONAL) {
                            onAddGoal()
                        } else {
                            showCreateChallengeDialog = true
                            onCreateChallengeScreenChange(true)
                        }
                    },
                    modifier =
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(56.dp),
                ) {
                    Text(
                        if (vm.savingsSubTab == SavingsSubTab.PERSONAL) "+ Add Goal" else "+ Create Challenge",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

    editingGoal?.let { g ->
        SavingsGoalFormDialog(
            title = "Edit Savings Goal",
            confirmText = "Save Changes",
            initial = g,
            onDismiss = { editingGoal = null },
            onSave = { name, desc, target, _, dl ->
                scope.launch {
                    try {
                        vm.updateSavingsGoal(g.goalId, name, desc, target, dl)
                            .onSuccess {
                                editingGoal = null
                                showMessage(it)
                            }
                            .onFailure { showMessage(it.message ?: "Invalid input") }
                    } catch (error: Exception) {
                        showMessage(error.message ?: "Unable to save changes.")
                    }
                }
            },
        )
    }

    deletingGoal?.let { g ->
        ConfirmDeleteDialog(
            title = "Delete Savings Goal",
            message =
                "Are you sure you want to delete \"${g.goalName}\" and its contribution history?",
            onDismiss = { deletingGoal = null },
            onConfirm = {
                scope.launch {
                    try {
                        vm.deleteSavingsGoal(g.goalId)
                        deletingGoal = null
                        showMessage("Savings goal removed.")
                    } catch (error: Exception) {
                        showMessage(error.message ?: "Unable to save changes.")
                    }
                }
            },
        )
    }

    detailsGoalId?.let { id ->
        val liveGoal = vm.savingsGoals.find { it.goalId == id }
        if (liveGoal != null) {
            SavingsGoalDetailsDialog(
                goal = liveGoal,
                isOffline = isOffline,
                onDismiss = { detailsGoalId = null },
                onAddContribution = { amount, date ->
                    scope.launch {
                        try {
                            vm.addSavingsContribution(liveGoal.goalId, amount, date)
                                .onSuccess { showMessage(it) }
                                .onFailure { showMessage(it.message ?: "Error") }
                        } catch (error: Exception) {
                            showMessage(error.message ?: "Unable to save changes.")
                        }
                    }
                },
                onDeleteContribution = { contributionId ->
                    scope.launch {
                        try {
                            vm.deleteSavingsContribution(liveGoal.goalId, contributionId)
                                .onSuccess { }
                                .onFailure { showMessage(it.message ?: "Unable to delete contribution.") }
                        } catch (error: Exception) {
                            showMessage(error.message ?: "Unable to delete contribution.")
                        }
                    }
                },
            )
        }
    }

    inviteChallengeId?.let { cid ->
        val liveCh = vm.groupChallenges.find { it.id == cid }
        if (liveCh != null) {
            InviteFriendsDialog(
                challenge = liveCh,
                users = vm.registeredUsers,
                onDismiss = { inviteChallengeId = null },
                onInvite = { u -> vm.inviteFriendToChallenge(liveCh.id, u) },
            )
        }
    }

    groupContribChallengeId?.let { cid ->
        val liveCh = vm.groupChallenges.find { it.id == cid }
        if (liveCh != null) {
            GroupContributionDialog(
                challengeName = liveCh.name,
                isOffline = isOffline,
                onDismiss = { groupContribChallengeId = null },
                onSubmit = { amt ->
                    scope.launch {
                        vm.contributeToGroupChallenge(liveCh.id, amt)
                            .onSuccess {
                                groupContribChallengeId = null
                                showMessage(it)
                            }
                            .onFailure { showMessage(it.message ?: "Invalid amount") }
                    }
                },
            )
        }
    }

    editingGroupContribution?.let { (cid, currentAmount) ->
        val liveCh = vm.groupChallenges.find { it.id == cid }
        if (liveCh != null) {
            GroupContributionDialog(
                challengeName = liveCh.name,
                isOffline = isOffline,
                initialAmount = currentAmount,
                editMode = true,
                onDismiss = { editingGroupContribution = null },
                onSubmit = { amount ->
                    scope.launch {
                        vm.updateOwnGroupContribution(liveCh.id, amount)
                            .onSuccess {
                                editingGroupContribution = null
                                showMessage(it)
                            }
                            .onFailure { showMessage(it.message ?: "Unable to update contribution.") }
                    }
                },
            )
        }
    }

    deletingChallenge?.let { challenge ->
        ConfirmDeleteDialog(
            title = "Remove Group Challenge",
            message = "Are you sure you want to remove \"${challenge.name}\" and its contribution history?",
            onDismiss = { deletingChallenge = null },
            onConfirm = {
                scope.launch {
                    vm.deleteGroupChallenge(challenge.id)
                        .onSuccess {
                            deletingChallenge = null
                            vm.selectedChallengeId = null
                            showMessage(it)
                        }
                        .onFailure { showMessage(it.message ?: "Unable to remove group challenge.") }
                }
            },
        )
    }

    deletingMember?.let { (challenge, member) ->
        ConfirmDeleteDialog(
            title = "Remove Member",
            message = "Are you sure you want to remove ${member.name} from this group?",
            onDismiss = { deletingMember = null },
            onConfirm = {
                scope.launch {
                    vm.removeGroupMember(challenge.id, member.userId)
                        .onSuccess {
                            deletingMember = null
                            showMessage(it)
                        }
                        .onFailure { showMessage(it.message ?: "Unable to remove member.") }
                }
            },
        )
    }
}

@Composable
fun SavingsGoalCard(
    goal: SavingGoal,
    onViewDetails: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val status = goal.status
    val badgeBg =
        when (status) {
            "COMPLETED" -> MoneeColors.BrandSoft
            "EXPIRED" -> MoneeColors.DangerBg
            else -> MoneeColors.BrandLight
        }
    val badgeText =
        when (status) {
            "COMPLETED" -> MoneeColors.BrandDarkGold
            "EXPIRED" -> MoneeColors.DangerRed
            else -> MoneeColors.BrandDeep
        }

    Surface(
        color = MoneeColors.CardWhite,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MoneeColors.Slate100),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        goal.goalName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = MoneeColors.InkDark,
                    )
                    if (goal.description.isNotBlank()) {
                        Text(
                            goal.description,
                            fontSize = 11.sp,
                            color = MoneeColors.Slate500,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        "Deadline: ${formatShortDate(goal.deadline)}",
                        fontSize = 11.sp,
                        color = MoneeColors.Slate400,
                    )
                }
                Surface(color = badgeBg, shape = RoundedCornerShape(50)) {
                    Text(
                        status,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeText,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "${formatRM(goal.currentAmount)} of ${formatRM(goal.targetAmount)}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MoneeColors.InkDark,
                )
                Text(
                    "${goal.progressPercentage.toInt()}%",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MoneeColors.Slate700,
                )
            }
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { (goal.progressPercentage / 100.0).toFloat() },
                modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(50)),
                color = if (status == "EXPIRED") MoneeColors.DangerRed else MoneeColors.BrandGold,
                trackColor = MoneeColors.Slate100,
            )
            Text(
                "Remaining: ${formatRM(goal.remainingAmount)}",
                fontSize = 10.sp,
                color = MoneeColors.Slate500,
                modifier = Modifier.padding(top = 6.dp),
            )
            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(
                    onClick = onViewDetails,
                    modifier = Modifier.weight(1f).height(34.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors =
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = MoneeColors.Slate100,
                            contentColor = MoneeColors.Slate700,
                        ),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Text("Details", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }

                Button(
                    onClick = onViewDetails,
                    modifier = Modifier.weight(1f).height(34.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = MoneeColors.BrandBadgeBg,
                            contentColor = MoneeColors.BrandDarkGold,
                        ),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Text("+ Contribute", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }

                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(34.dp),
                ) {
                    Box(
                        modifier = Modifier.size(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFE8E1F7)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "Edit",
                            modifier = Modifier.size(15.dp),
                            tint = Color(0xFF202020),
                        )
                    }
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(34.dp),
                ) {
                    Box(
                        modifier = Modifier.size(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MoneeColors.DangerBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Delete",
                            modifier = Modifier.size(15.dp),
                            tint = MoneeColors.DangerRed,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun GroupChallengeDetailContent(
    challenge: GroupChallenge,
    inviteError: String? = null,
    onBack: () -> Unit,
    onInvite: () -> Unit,
    onContribute: () -> Unit,
    onEdit: () -> Unit,
    onRemoveMember: (GroupMemberProgress) -> Unit,
    onEditContribution: (GroupMemberProgress) -> Unit,
    onRemove: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onBack() },
            ) {
                Icon(
                    Icons.Default.ArrowBack,
                    contentDescription = "Back",
                    tint = MoneeColors.Slate500,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "Back to Group Challenges",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MoneeColors.Slate500,
                )
            }
        }

        item {
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MoneeColors.HeroStart,
                                    MoneeColors.HeroMiddle,
                                    MoneeColors.HeroEnd,
                                )
                            )
                        )
                        .padding(16.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                "GROUP SAVINGS CHALLENGE",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = MoneeColors.InkDark.copy(alpha = 0.75f),
                            )
                            Text(
                                challenge.name,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = MoneeColors.InkDark,
                            )
                        }
                        Surface(
                            color = MoneeColors.InkDark.copy(alpha = 0.1f),
                            shape = RoundedCornerShape(50),
                        ) {
                            Text(
                                String.format(Locale.US, "%.1f%%", challenge.progressPct),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MoneeColors.InkDark,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${formatRM(challenge.totalSaved)} / ${formatRM(challenge.target)}",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MoneeColors.InkDark,
                    )
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (challenge.progressPct / 100.0).toFloat() },
                        modifier =
                            Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)),
                        color = MoneeColors.InkDark,
                        trackColor = MoneeColors.InkDark.copy(alpha = 0.15f),
                    )
                    Text(
                        "Deadline: ${formatShortDate(challenge.deadline)} · Owner: ${challenge.owner}",
                        fontSize = 10.sp,
                        color = MoneeColors.InkDark.copy(alpha = 0.8f),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }

        challenge.successMessage?.let { message ->
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MoneeColors.BrandBadgeBg,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Default.EmojiEvents,
                            contentDescription = null,
                            tint = MoneeColors.BrandDarkGold,
                        )
                        Text(
                            message,
                            modifier = Modifier.weight(1f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MoneeColors.InkDark,
                        )
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onInvite,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                ) {
                    Icon(
                        Icons.Default.PersonAdd,
                        contentDescription = null,
                        tint = MoneeColors.BrandDeep,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        "Invite Friends",
                        fontSize = 11.sp,
                        color = MoneeColors.InkDark,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Button(
                    onClick = onContribute,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = MoneeColors.BrandYellow,
                            contentColor = Color(0xFF202020),
                        ),
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(3.dp))
                    Text("Contribute", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    modifier = Modifier.offset(y = 4.dp).size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFE8E1F7))
                        .clickable(onClick = onEdit),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "Edit group challenge",
                        tint = Color(0xFF202020),
                        modifier = Modifier.size(18.dp),
                    )
                }
                Box(
                    modifier = Modifier.offset(y = 4.dp).size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MoneeColors.DangerRed)
                        .clickable(onClick = onRemove),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        inviteError?.let { message ->
            item {
                Text(
                    text = message,
                    color = MoneeColors.DangerRed,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item {
            Text(
                "MEMBERS' PROGRESS (${challenge.members.size})",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MoneeColors.Slate500,
            )
        }
        items(challenge.members) { m ->
            Surface(
                color = MoneeColors.CardWhite,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MoneeColors.Slate100),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(
                                    m.name,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MoneeColors.InkDark,
                                )
                                Text("Goal: ${m.goal}", fontSize = 10.sp, color = MoneeColors.Slate400)
                            }
                            Column(
                                horizontalAlignment = Alignment.End,
                                modifier = Modifier.padding(end = 8.dp),
                            ) {
                                Text(
                                    formatRM(m.saved),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MoneeColors.BrandDarkGold,
                                )
                                Text(
                                    "${String.format(Locale.US, "%.1f%%", m.progressPct)} of ${formatRM(m.targetShare)}",
                                    fontSize = 10.sp,
                                    color = MoneeColors.Slate400,
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { (m.progressPct / 100.0).toFloat() },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                            color = MoneeColors.BrandYellow,
                            trackColor = MoneeColors.Slate100,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    if (m.isMe) {
                        Surface(
                            color = Color(0xFFE8E1F7),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.size(38.dp).clickable { onEditContribution(m) },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = "Edit contribution",
                                    tint = Color(0xFF202020),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    } else if (m.userId.isNotBlank()) {
                        Surface(
                            color = MoneeColors.DangerRed,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.size(38.dp).clickable { onRemoveMember(m) },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Remove member",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Full-page flow for creating a personal savings goal. */
@Composable
fun AddSavingsGoalScreen(
    vm: SavingsViewModel,
    onBack: () -> Unit,
    showMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var targetAmount by remember { mutableStateOf("") }
    var startDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var deadline by remember { mutableStateOf(LocalDate.now().plusMonths(6).toString()) }
    var isSaving by remember { mutableStateOf(false) }

    var nameError by remember { mutableStateOf<String?>(null) }
    var descriptionError by remember { mutableStateOf<String?>(null) }
    var amountError by remember { mutableStateOf<String?>(null) }
    var startDateError by remember { mutableStateOf<String?>(null) }
    var deadlineError by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "Set a target and deadline. You can add contributions after the goal is created.",
                color = MoneeColors.Slate500,
                fontSize = 13.sp,
            )

            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    nameError = null
                },
                label = { Text("Goal name") },
                placeholder = { Text("Example: Emergency fund") },
                isError = nameError != null,
                supportingText = nameError?.let { message -> { Text(message) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = description,
                onValueChange = {
                    description = it
                    descriptionError = null
                },
                label = { Text("Description (optional)") },
                placeholder = { Text("What are you saving for?") },
                isError = descriptionError != null,
                supportingText = {
                    Column {
                        descriptionError?.let { message ->
                            Text(message, color = MoneeColors.DangerRed)
                        }
                        Text(
                            "${description.length}/250",
                            color =
                                if (descriptionError != null) MoneeColors.DangerRed
                                else MoneeColors.Slate500,
                        )
                    }
                },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = targetAmount,
                onValueChange = {
                    targetAmount = it
                    amountError = null
                },
                label = { Text("Target amount (RM)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = amountError != null,
                supportingText = amountError?.let { message -> { Text(message) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            MoneeDateField(
                value = startDate,
                onDateSelected = {
                    startDate = it
                    startDateError = null
                    deadlineError = null
                },
                label = "Start date",
                isError = startDateError != null,
                supportingText = startDateError ?: "Tap to select",
                modifier = Modifier.fillMaxWidth(),
            )

            MoneeDateField(
                value = deadline,
                onDateSelected = {
                    deadline = it
                    deadlineError = null
                },
                label = "Deadline",
                isError = deadlineError != null,
                supportingText = deadlineError ?: "Tap to select",
                modifier = Modifier.fillMaxWidth(),
            )

            saveError?.let { Text(it, color = MoneeColors.DangerRed, fontSize = 13.sp) }
        }

        Box(
            modifier =
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, MoneeColors.CardWhite))
                    )
                    .navigationBarsPadding()
                    .padding(top = 24.dp, bottom = 16.dp)
        ) {
            MoneeGradientButton(
                enabled = !isSaving,
                onClick = {
                    val parsedAmount = targetAmount.toDoubleOrNull()
                    val parsedStart = runCatching { LocalDate.parse(startDate) }.getOrNull()
                    val parsedDeadline = runCatching { LocalDate.parse(deadline) }.getOrNull()

                    nameError = when {
                        name.isBlank() -> "Enter a goal name."
                        name.length > 30 -> "Goal name must be 30 characters or fewer."
                        else -> null
                    }
                    descriptionError =
                        if (description.length > 250) {
                            "Description cannot exceed 250 characters."
                        } else {
                            null
                        }
                    amountError =
                        if (parsedAmount == null || parsedAmount <= 0) {
                            "Enter a positive target amount."
                        } else {
                            null
                        }
                    startDateError =
                        if (parsedStart == null) "Enter a valid start date." else null
                    deadlineError =
                        when {
                            parsedDeadline == null -> "Enter a valid deadline."
                            parsedStart != null && parsedDeadline.isBefore(parsedStart) ->
                                "Deadline must be on or after the start date."
                            else -> null
                        }

                    if (
                        nameError == null && descriptionError == null && amountError == null && startDateError == null &&
                            deadlineError == null
                    ) {
                        isSaving = true
                        saveError = null
                        scope.launch {
                            vm.addSavingsGoal(
                                    name,
                                    description,
                                    parsedAmount!!,
                                    startDate,
                                    deadline,
                                )
                                .onSuccess {
                                    isSaving = false
                                    showMessage(it)
                                    onBack()
                                }
                                .onFailure {
                                    isSaving = false
                                    saveError = it.message ?: "Unable to save goal."
                                }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(56.dp),
            ) {
                Text(
                    if (isSaving) "Saving..." else "Add Goal",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
fun SavingsGoalFormDialog(
    title: String,
    confirmText: String,
    initial: SavingGoal?,
    onDismiss: () -> Unit,
    onSave: (String, String, Double, String, String) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.goalName ?: "") }
    var description by remember { mutableStateOf(initial?.description ?: "") }
    var targetStr by remember { mutableStateOf(initial?.targetAmount?.toString() ?: "") }
    var startDate by remember { mutableStateOf(initial?.startDate ?: LocalDate.now().toString()) }
    var deadline by remember {
        mutableStateOf(initial?.deadline ?: LocalDate.now().plusMonths(6).toString())
    }
    var nameError by remember { mutableStateOf<String?>(null) }
    var descriptionError by remember { mutableStateOf<String?>(null) }
    var amountError by remember { mutableStateOf<String?>(null) }
    var startDateError by remember { mutableStateOf<String?>(null) }
    var deadlineError by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MoneeColors.CardWhite) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MoneeColors.InkDark,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = null
                    },
                    label = { Text("Goal Name *") },
                    isError = nameError != null,
                    supportingText = nameError?.let { message -> { Text(message) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = {
                        description = it
                        descriptionError = null
                    },
                    label = { Text("Description") },
                    isError = descriptionError != null,
                    supportingText = {
                        Column {
                            descriptionError?.let { message ->
                                Text(message, color = MoneeColors.DangerRed)
                            }
                            Text(
                                "${description.length}/250",
                                color =
                                    if (descriptionError != null) MoneeColors.DangerRed
                                    else MoneeColors.Slate500,
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = targetStr,
                    onValueChange = {
                        targetStr = it
                        amountError = null
                    },
                    label = { Text("Target Amount (RM) *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = amountError != null,
                    supportingText = amountError?.let { message -> { Text(message) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (initial == null) {
                        MoneeDateField(
                            value = startDate,
                            onDateSelected = {
                                startDate = it
                                startDateError = null
                                deadlineError = null
                            },
                            label = "Start Date",
                            isError = startDateError != null,
                            supportingText = startDateError ?: "Tap to select",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    MoneeDateField(
                        value = deadline,
                        onDateSelected = {
                            deadline = it
                            deadlineError = null
                        },
                        label = "Deadline *",
                        isError = deadlineError != null,
                        supportingText = deadlineError ?: "Tap to select",
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(top = 6.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Cancel", color = MoneeColors.Slate700)
                    }
                    Button(
                        onClick = {
                            val amount = targetStr.toDoubleOrNull()
                            val start = runCatching { java.time.LocalDate.parse(startDate) }.getOrNull()
                            val end = runCatching { java.time.LocalDate.parse(deadline) }.getOrNull()
                            nameError = when {
                                name.isBlank() -> "Enter a goal name."
                                name.length > 30 -> "Goal name must be 30 characters or fewer."
                                else -> null
                            }
                            descriptionError =
                                if (description.length > 250) {
                                    "Description cannot exceed 250 characters."
                                } else {
                                    null
                                }
                            amountError = if (amount == null || amount <= 0.0) "Enter a positive target amount." else null
                            startDateError = if (start == null) "Enter a valid start date." else null
                            deadlineError = when {
                                end == null -> "Enter a valid deadline."
                                start != null && end.isBefore(start) -> "Deadline must be on or after the start date."
                                else -> null
                            }
                            if (nameError == null && descriptionError == null && amountError == null && startDateError == null && deadlineError == null) {
                                onSave(name, description, amount!!, startDate, deadline)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = MoneeColors.BrandYellow,
                                contentColor = Color(0xFF202020),
                            ),
                    ) {
                        Text(
                            text = confirmText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SavingsGoalDetailsDialog(
    goal: SavingGoal,
    isOffline: Boolean = false,
    onDismiss: () -> Unit,
    onAddContribution: (Double, String) -> Unit,
    onDeleteContribution: (String) -> Unit,
) {
    var amt by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    var amountError by remember { mutableStateOf<String?>(null) }
    var dateError by remember { mutableStateOf<String?>(null) }
    var contributionToDelete by remember { mutableStateOf<SavingsContribution?>(null) }
    var deleteMessage by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MoneeColors.CardWhite,
            modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.82f),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            goal.goalName,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MoneeColors.InkDark,
                        )
                        if (goal.description.isNotBlank()) {
                            Text(goal.description, fontSize = 11.sp, color = MoneeColors.Slate500)
                        }
                        Text(
                            "Deadline: ${formatShortDate(goal.deadline)}",
                            fontSize = 11.sp,
                            color = MoneeColors.Slate400,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
                HorizontalDivider(
                    color = MoneeColors.Slate100,
                    modifier = Modifier.padding(vertical = 8.dp),
                )

                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(color = MoneeColors.SurfaceBg, shape = RoundedCornerShape(16.dp)) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    goal.status,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MoneeColors.BrandDarkGold,
                                )
                                Text(
                                    "${String.format(Locale.US, "%.1f", goal.progressPercentage)}%",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { (goal.progressPercentage / 100.0).toFloat() },
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(50)),
                                color = MoneeColors.BrandGold,
                                trackColor = MoneeColors.Slate200,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "Saved: ${formatRM(goal.currentAmount)}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MoneeColors.BrandDarkGold,
                                )
                                Text("Target: ${formatRM(goal.targetAmount)}", fontSize = 11.sp)
                            }
                        }
                    }

                    Surface(
                        color = MoneeColors.BrandLight,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MoneeColors.BrandSoft),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "Record Savings Contribution",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MoneeColors.BrandDarkGold,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = amt,
                                    onValueChange = {
                                        amt = it
                                        amountError = null
                                    },
                                    label = { Text("Amount (RM)") },
                                    isError = amountError != null,
                                    supportingText = amountError?.let { message ->
                                        { Text(message, color = MoneeColors.DangerRed) }
                                    },
                                    keyboardOptions =
                                        KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                MoneeDateField(
                                    value = date,
                                    onDateSelected = {
                                        date = it
                                        dateError = null
                                    },
                                    label = "Date",
                                    isError = dateError != null,
                                    supportingText = dateError,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Button(
                                onClick = {
                                    val amount = amt.toDoubleOrNull()
                                    amountError =
                                        if (amount == null || !amount.isFinite() || amount <= 0.0) {
                                            "Enter a positive amount."
                                        } else {
                                            null
                                        }
                                    val selectedDate = runCatching { LocalDate.parse(date) }.getOrNull()
                                    val goalStart = runCatching { LocalDate.parse(goal.startDate) }.getOrNull()
                                    val goalDeadline = runCatching { LocalDate.parse(goal.deadline) }.getOrNull()
                                    dateError = when {
                                        selectedDate == null -> "Select a valid date."
                                        goalStart != null && selectedDate.isBefore(goalStart) ->
                                            "Contribution date cannot be before the start date."
                                        goalDeadline != null && selectedDate.isAfter(goalDeadline) ->
                                            "Contribution date cannot be after the deadline."
                                        else -> null
                                    }
                                    if (amountError == null && dateError == null) {
                                            onAddContribution(amount!!, date)
                                            amt = ""
                                            onDismiss()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                colors =
                                    ButtonDefaults.buttonColors(
                                        containerColor = MoneeColors.BrandYellow,
                                        contentColor = Color(0xFF202020),
                                    ),
                            ) {
                                Text("Add Contribution", fontWeight = FontWeight.Bold)
                            }
                            if (isOffline) {
                                Text(
                                    "No internet. This data will be saved on your phone. It will sync when you're online.",
                                    color = Color(0xFFE53935),
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                )
                            }
                        }
                    }

                    Text(
                        "CONTRIBUTION HISTORY (${goal.contributions.size})",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MoneeColors.Slate400,
                    )
                    goal.contributions.forEach { c ->
                        Surface(color = MoneeColors.SurfaceBg, shape = RoundedCornerShape(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text(
                                        formatShortDate(c.date),
                                        fontSize = 12.sp,
                                        color = MoneeColors.Slate700,
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        "+${formatRM(c.amount)}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MoneeColors.BrandDarkGold,
                                    )
                                    Surface(
                                        color = Color(0xFFE53935),
                                        shape = RoundedCornerShape(7.dp),
                                        modifier = Modifier.size(30.dp).clickable {
                                            contributionToDelete = c
                                        },
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Delete contribution",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    deleteMessage?.let { message ->
                        Surface(
                            color = Color(0xFFE8F5E9),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                message,
                                color = Color(0xFF1B5E20),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    contributionToDelete?.let { contribution ->
        AlertDialog(
            onDismissRequest = { contributionToDelete = null },
            title = { Text("Delete Contribution") },
            text = {
                Text(
                    "Remove ${formatRM(contribution.amount)} from your contribution history?"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        contributionToDelete = null
                        deleteMessage = "Contribution deleted successfully."
                        onDeleteContribution(contribution.id)
                    },
                    shape = RoundedCornerShape(50),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = MoneeColors.DangerRed,
                            contentColor = Color.White,
                        ),
                ) {
                    Text("Confirm", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { contributionToDelete = null }) {
                    Text("Cancel", color = MoneeColors.Slate700, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }
}

@Composable
fun CreateGroupChallengeScreen(
    initial: GroupChallenge? = null,
    title: String = "Create Group Challenge",
    confirmText: String = "Create",
    onBack: () -> Unit,
    onCreate: (String, Double, String, String) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var target by remember { mutableStateOf(initial?.target?.toString() ?: "") }
    var start by remember { mutableStateOf(initial?.startDate ?: LocalDate.now().toString()) }
    var deadline by remember {
        mutableStateOf(initial?.deadline ?: LocalDate.now().plusMonths(6).toString())
    }
    var nameError by remember { mutableStateOf<String?>(null) }
    var targetError by remember { mutableStateOf<String?>(null) }
    var startDateError by remember { mutableStateOf<String?>(null) }
    var deadlineError by remember { mutableStateOf<String?>(null) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(0.dp),
        color = MoneeColors.CardWhite,
    ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        title,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = null
                    },
                    label = { Text("Challenge Name *") },
                    isError = nameError != null,
                    supportingText = nameError?.let { message -> { Text(message) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = target,
                    onValueChange = {
                        target = it
                        targetError = null
                    },
                    label = { Text("Shared Target (RM) *") },
                    isError = targetError != null,
                    supportingText = targetError?.let { message ->
                        { Text(message, color = Color(0xFFE53935)) }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MoneeDateField(
                        value = start,
                        onDateSelected = {
                            start = it
                            startDateError = null
                            deadlineError = null
                        },
                        label = "Start Date",
                        isError = startDateError != null,
                        supportingText = startDateError,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    MoneeDateField(
                        value = deadline,
                        onDateSelected = {
                            deadline = it
                            deadlineError = null
                        },
                        label = "Deadline",
                        isError = deadlineError != null,
                        supportingText = deadlineError,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(top = 6.dp),
                ) {
                    OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) {
                        Text("Cancel", color = MoneeColors.Slate700)
                    }
                    Button(
                        onClick = {
                            nameError = when {
                                name.isBlank() -> "Enter a challenge name."
                                name.length > 30 -> "Challenge name must be 30 characters or fewer."
                                else -> null
                            }
                            val parsedTarget = target.toDoubleOrNull()
                            targetError = when {
                                parsedTarget == null || !parsedTarget.isFinite() || parsedTarget <= 0.0 ->
                                    "Enter a positive shared target."
                                else -> null
                            }
                            val parsedStart = runCatching { LocalDate.parse(start) }.getOrNull()
                            val parsedDeadline = runCatching { LocalDate.parse(deadline) }.getOrNull()
                            startDateError = if (parsedStart == null) "Enter a valid start date." else null
                            deadlineError = when {
                                parsedDeadline == null -> "Enter a valid deadline."
                                parsedStart != null && parsedDeadline.isBefore(parsedStart) ->
                                    "Deadline must be on or after the start date."
                                else -> null
                            }
                            if (
                                nameError == null &&
                                    targetError == null &&
                                    startDateError == null &&
                                    deadlineError == null
                            ) {
                                onCreate(name, parsedTarget!!, start, deadline)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = MoneeColors.BrandYellow,
                                contentColor = Color(0xFF202020),
                            ),
                    ) {
                        Text(
                            confirmText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
    }
}

@Composable
fun InviteFriendsDialog(
    challenge: GroupChallenge,
    users: List<RegisteredUser>,
    onDismiss: () -> Unit,
    onInvite: suspend (RegisteredUser) -> Result<String>,
) {
    var query by remember { mutableStateOf("") }
    var inviteMessage by remember { mutableStateOf<String?>(null) }
    var inviteError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val filtered =
        users.filter {
            it.name.contains(query, ignoreCase = true) ||
                it.email.contains(query, ignoreCase = true)
        }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MoneeColors.CardWhite) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Invite Friends", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search registered users...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(
                    modifier =
                        Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    filtered.forEach { u ->
                        val isMember = challenge.members.any { it.name.contains(u.name) }
                        val inv = challenge.invitations.find { it.userId == u.id }
                        Surface(color = MoneeColors.SurfaceBg, shape = RoundedCornerShape(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier =
                                            Modifier.size(34.dp)
                                                .clip(CircleShape)
                                                .background(u.avatarColor),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            u.initials,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                        )
                                        u.avatarUrl?.takeIf { it.isNotBlank() }?.let { url ->
                                            ProfileAvatarImage(
                                                imageUrl = url,
                                                modifier = Modifier.fillMaxSize().clip(CircleShape),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(u.name, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            u.email,
                                            fontSize = 10.sp,
                                            color = MoneeColors.Slate400,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                when {
                                    isMember ->
                                        Text(
                                            "Accepted",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MoneeColors.BrandDarkGold,
                                        )
                                    inv != null ->
                                        Text(
                                            inv.status,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color =
                                                if (inv.status == "Pending")
                                                    MoneeColors.WarningOrange
                                                else MoneeColors.DangerRed,
                                        )
                                    else ->
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    onInvite(u)
                                                        .onSuccess {
                                                            inviteError = false
                                                            inviteMessage = it
                                                        }
                                                        .onFailure {
                                                            inviteError = true
                                                            inviteMessage = it.message ?: "Unable to send invitation."
                                                        }
                                                }
                                            },
                                            contentPadding =
                                                PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(30.dp),
                                            colors =
                                                ButtonDefaults.buttonColors(
                                                    containerColor = MoneeColors.BrandYellow,
                                                    contentColor = Color(0xFF202020),
                                                ),
                                        ) {
                                            Text(
                                                "Invite",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                }
                            }
                        }
                    }
                }
                inviteMessage?.let { message ->
                    Surface(
                        color = if (inviteError) Color(0xFFFFEBEE) else Color(0xFFE8F5E9),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            message,
                            color = if (inviteError) MoneeColors.DangerRed else Color(0xFF1B5E20),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun GroupContributionDialog(
    challengeName: String,
    isOffline: Boolean = false,
    initialAmount: Double? = null,
    editMode: Boolean = false,
    onDismiss: () -> Unit,
    onSubmit: (Double) -> Unit,
) {
    var amt by remember { mutableStateOf(initialAmount?.toString() ?: "") }
    var amountError by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MoneeColors.CardWhite) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    if (editMode) "Edit contribution to $challengeName" else "Contribute to $challengeName",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                OutlinedTextField(
                    value = amt,
                    onValueChange = {
                        amt = it
                        amountError = null
                    },
                    label = { Text("Contribution Amount (RM) *") },
                    isError = amountError != null,
                    supportingText = amountError?.let { message ->
                        { Text(message, color = MoneeColors.DangerRed) }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text("Cancel", color = MoneeColors.Slate700)
                    }
                    Button(
                        onClick = {
                            val amount = amt.toDoubleOrNull()
                            amountError = when {
                                amount == null || !amount.isFinite() || amount < 0.0 ->
                                    "Enter zero or a positive amount."
                                else -> null
                            }
                            if (amountError == null) {
                                onSubmit(amount!!)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = MoneeColors.BrandYellow,
                                contentColor = Color(0xFF202020),
                            ),
                    ) {
                        Text(
                            if (editMode) "Save Changes" else "Contribute",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (isOffline) {
                    Text(
                        "No internet. This data is saved on your phone. It will sync when you're online.",
                        color = Color(0xFFE53935),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
