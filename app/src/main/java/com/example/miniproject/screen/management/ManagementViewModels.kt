package com.example.miniproject.screen.management

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import com.example.miniproject.SupabaseClient
import com.example.miniproject.data.Budget as BudgetRecord
import com.example.miniproject.data.Profile
import com.example.miniproject.data.SavingGoal as GoalRecord
import com.example.miniproject.repository.*
import com.example.miniproject.offline.OfflineSync
import com.example.miniproject.offline.CachedSavingGroup
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONArray
import org.json.JSONObject

private fun userId(): String =
    SupabaseClient.instance.auth.currentUserOrNull()?.id
        ?: OfflineSync.offlineUserId()
        ?: error("Please sign in.")

private fun metadata(value: String): JSONObject =
    runCatching { JSONObject(value) }.getOrDefault(JSONObject())

private fun categoryName(value: String): String =
    when {
        value.equals("Bills & Utilities", true) -> "Housing & Utilities"
        else -> com.example.miniproject.data.Categories.findByName(value)?.name ?: value
    }

class BudgetViewModel : ViewModel() {
    var budgets by mutableStateOf<List<Budget>>(emptyList())
    var dismissedAlertIds by mutableStateOf(setOf<String>())
    private val lock = Mutex()
    private val repository = BudgetRepository()
    private var records = emptyList<BudgetRecord>()

    private fun offlineNow(): Boolean = OfflineSync.ready && !OfflineSync.isOnlineNow()

    private suspend fun rebuildBudgets(uid: String) {
        val expenses = ExpenseRepository().getExpensesOfflineAware(uid).getOrDefault(emptyList())
        budgets =
            records
                .filterNot { metadata(it.budgetName).optBoolean("archived") }
                .mapNotNull { row ->
                    // A partially synced/legacy row must not crash the whole management page.
                    // Invalid dates are ignored until the row can be repaired or synced again.
                    val start = runCatching { LocalDate.parse(row.startDate) }.getOrNull()
                    val end = runCatching { LocalDate.parse(row.endDate) }.getOrNull()
                    if (start == null || end == null || end.isBefore(start)) return@mapNotNull null
                    val meta = metadata(row.budgetName)
                    val name = meta.optString("name", row.budgetName)
                    val category = meta.optString("category", name)
                    val matches =
                        expenses.filter { e ->
                            e.date.take(10) in row.startDate..row.endDate &&
                                categoryName(e.category).equals(categoryName(category), true)
                        }
                    val spent = matches.sumOf { it.amount }
                    Budget(
                        row.budgetId,
                        uid,
                        name,
                        row.amountLimit,
                        spent,
                        start,
                        end,
                        computeBudgetStatus(spent, row.amountLimit),
                        category = category,
                        expenses = matches.map { BudgetExpense(it.expenseId, it.description, it.amount, it.date) },
                    )
                }
    }

    suspend fun load() {
        val uid = userId()
        if (!offlineNow()) syncPendingBudgets(uid)
        val cached = OfflineSync.readBudgets(uid)
        if (offlineNow()) {
            records = cached.orEmpty()
            rebuildBudgets(uid)
            return
        }
        try {
            records =
                SupabaseClient.instance
                    .from("budgets")
                    .select { filter { eq("user_id", uid) } }
                    .decodeList<BudgetRecord>()
            OfflineSync.cacheBudgets(uid, records)
            rebuildBudgets(uid)
        } catch (error: Exception) {
            if (OfflineSync.isNetworkError(error)) {
                OfflineSync.markReachable(false)
                // A first offline launch has no cached budgets yet; show an empty
                // management screen instead of displaying a fatal retry snackbar.
                records = cached.orEmpty()
                rebuildBudgets(uid)
            } else {
                // Keep the page usable if a remote row is malformed or a schema migration
                // returned an unexpected value. The next successful sync will restore it.
                records = cached.orEmpty()
                rebuildBudgets(uid)
            }
        }
    }

    private suspend fun syncPendingBudgets(uid: String) {
        for (pending in OfflineSync.readPendingBudgets(uid)) {
            val result = if (pending.budgetId.startsWith("local-")) {
                repository.createBudget(pending.copy(budgetId = ""))
            } else {
                repository.updateBudget(pending)
            }
            if (result.isSuccess) OfflineSync.clearPendingBudget(uid, pending.budgetId) else return
        }
    }

    fun getActiveBudgetAlerts() =
        budgets.mapNotNull { b ->
            if (b.usagePct < 80) null
            else
                BudgetAlert(
                    b.budgetId,
                    b.budgetId,
                    b.usagePct >= 100,
                    "${b.budgetName}: ${b.usagePct.toInt()}% used",
                )
        }

    fun dismissAlert(id: String) {
        dismissedAlertIds = dismissedAlertIds + id
    }

    fun restoreAlerts() {
        dismissedAlertIds = emptySet()
    }

    private suspend fun save(
        id: String?,
        name: String,
        amount: Double,
        category: String,
        start: String,
        end: String,
    ): Result<String> =
        lock.withLock {
            runCatching {
                require(name.isNotBlank() && amount.isFinite() && amount > 0) {
                    "Enter a name and a positive amount."
                }
                require(!LocalDate.parse(start).isAfter(LocalDate.parse(end))) {
                    "End date must follow start date."
                }
                val old = records.find { it.budgetId == id }
                val record =
                    BudgetRecord(
                        budgetId = id.orEmpty(),
                        userId = userId(),
                        budgetName =
                            JSONObject()
                                .put("name", name.trim())
                                .put("category", category)
                                .toString(),
                        amountLimit = amount,
                        totalSpent = old?.totalSpent ?: 0.0,
                        startDate = start,
                        endDate = end,
                    )
                if (offlineNow()) {
                    val local = if (old == null) record.copy(budgetId = "local-${UUID.randomUUID()}") else record
                    OfflineSync.saveLocalBudget(userId(), local)
                    load()
                    return@runCatching "Budget saved offline. It will sync when you are online."
                }
                val saved = if (old == null) repository.createBudget(record) else repository.updateBudget(record)
                if (saved.isFailure && OfflineSync.isNetworkError(saved.exceptionOrNull())) {
                    OfflineSync.markReachable(false)
                    val local = if (old == null) record.copy(budgetId = "local-${UUID.randomUUID()}") else record
                    OfflineSync.saveLocalBudget(userId(), local)
                    load()
                    return@runCatching "Budget saved offline. It will sync when you are online."
                }
                saved.getOrThrow()
                OfflineSync.cacheBudgets(userId(), records.filterNot { it.budgetId == record.budgetId } + record)
                load()
                "Budget saved."
            }
        }

    suspend fun addBudget(
        name: String,
        allocated: Double,
        category: String,
        startDateStr: String,
        endDateStr: String,
    ) = save(null, name, allocated, category, startDateStr, endDateStr)

    suspend fun updateBudget(
        budgetId: String,
        name: String,
        allocated: Double,
        category: String,
        startDateStr: String,
        endDateStr: String,
    ) = save(budgetId, name, allocated, category, startDateStr, endDateStr)

    suspend fun deleteBudget(id: String) {
        lock.withLock {
            val old = records.first { it.budgetId == id }
            val meta =
                metadata(old.budgetName)
                    .put("name", budgets.first { it.budgetId == id }.budgetName)
                    .put("archived", true)
            val archived = old.copy(budgetName = meta.toString())
            if (offlineNow()) {
                OfflineSync.saveLocalBudget(userId(), archived)
            } else {
                val result = repository.updateBudget(archived)
                if (result.isFailure && OfflineSync.isNetworkError(result.exceptionOrNull())) {
                    OfflineSync.markReachable(false)
                    OfflineSync.saveLocalBudget(userId(), archived)
                } else result.getOrThrow()
            }
            load()
        }
    }

    suspend fun addExpenseToBudget(
        budgetId: String,
        amount: Double,
        date: String,
        description: String,
    ): Result<String> =
        lock.withLock {
            runCatching {
                require(amount.isFinite() && amount > 0 && description.isNotBlank()) {
                    "Enter a positive amount and description."
                }
                val budget = budgets.first { it.budgetId == budgetId }
                val parsed = LocalDate.parse(date)
                require(parsed in budget.startDate..budget.endDate) {
                    "Expense must be within the budget dates."
                }
                val categories = ExpenseRepository().getCategories(userId()).getOrDefault(emptyList())
                val category =
                    categories.find {
                        categoryName(it.name).equals(categoryName(budget.category), true)
                    }
                val uid = userId()
                if (offlineNow()) {
                    ExpenseRepository().addExpenseOfflineAware(
                        com.example.miniproject.data.Expense(
                            userId = uid,
                            categoryId = category?.categoryId.orEmpty(),
                            amount = amount,
                            category = category?.name ?: budget.category,
                            date = date,
                            description = description,
                        )
                    ).getOrThrow()
                    load()
                    return@runCatching "Expense saved offline. It will sync when you are online."
                }
                SupabaseClient.instance.from("expenses").insert(
                    buildJsonObject {
                        put("user_id", uid)
                        put("amount", amount)
                        put("date", date)
                        put("description", description)
                        put("category", category?.name ?: budget.category)
                        category?.let { put("category_id", it.categoryId) }
                    }
                )
                load()
                val updated = budgets.firstOrNull { it.budgetId == budgetId }
                val record = records.firstOrNull { it.budgetId == budgetId }
                if (updated != null && record != null) {
                    // Expense insertion already succeeded; failure to refresh the optional
                    // summary column must not turn the Budget screen into a crash path.
                    repository.updateTotalSpent(record, updated.totalSpent)
                }
                "Expense recorded."
            }
        }
}

class SavingsViewModel : ViewModel() {
    val currentUserId
        get() = userId()

    var currentUserName by mutableStateOf("")
    var savingsSubTab by mutableStateOf(SavingsSubTab.PERSONAL)
    var selectedChallengeId by mutableStateOf<String?>(null)
    var registeredUsers by mutableStateOf<List<RegisteredUser>>(emptyList())
    var savingsGoals by mutableStateOf<List<SavingGoal>>(emptyList())
    var pendingInvitations by mutableStateOf<List<PendingGroupInvite>>(emptyList())
    var groupChallenges by mutableStateOf<List<GroupChallenge>>(emptyList())
    private val repository = SavingGoalRepository()
    private val groupRepository = SavingGroupRepository()
    private var records = emptyList<GoalRecord>()
    private val lock = Mutex()

    private fun offlineNow(): Boolean = OfflineSync.ready && !OfflineSync.isOnlineNow()

    private fun mapSavingGoals(rows: List<GoalRecord>): List<SavingGoal> = rows
        .filterNot { metadata(it.description).optBoolean("archived") }
        .map { row ->
            val meta = metadata(row.description)
            val entries = meta.optJSONArray("contributions") ?: JSONArray()
            SavingGoal(
                row.goalId,
                row.userId,
                row.goalName,
                meta.optString("text", row.description),
                row.targetAmount,
                row.currentAmount,
                row.remainingAmount,
                row.deadline,
                row.progressPercentage,
                computeSavingGoalStatus(row.currentAmount, row.targetAmount, row.deadline),
                meta.optString("start", row.createdAt.take(10).ifBlank { LocalDate.now().toString() }),
                List(entries.length()) { i ->
                    entries.getJSONObject(i).let {
                        SavingsContribution(it.getString("id"), it.getDouble("amount"), it.getString("date"))
                    }
                },
            )
        }

    suspend fun load() {
        val uid = userId()
        if (!offlineNow()) syncPendingSavingGoals(uid)
        val cached = OfflineSync.readSavingGoals(uid)
        if (offlineNow()) {
            records = cached.orEmpty()
            savingsGoals = mapSavingGoals(records)
            registeredUsers = emptyList()
            val localGroups = OfflineSync.readLocalSavingGroups(uid)
            groupChallenges = localGroups.map { group ->
                GroupChallenge(
                    id = group.id,
                    name = group.name,
                    owner = currentUserName.ifBlank { "You" },
                    ownerId = uid,
                    target = group.target,
                    startDate = group.startDate,
                    deadline = group.deadline,
                    members = listOf(
                        GroupMemberProgress(
                            name = currentUserName.ifBlank { "You" },
                            goal = "Shared goal",
                            saved = group.saved,
                            targetShare = group.target,
                            isMe = true,
                        )
                    ),
                )
            }
            pendingInvitations = emptyList()
            return
        }
        val profiles = try {
            SupabaseClient.instance
                .from("profiles")
                .select { filter { eq("User_id", uid) } }
                .decodeList<Profile>()
        } catch (error: Exception) {
            if (OfflineSync.isNetworkError(error)) {
                OfflineSync.markReachable(false)
                records = cached.orEmpty()
                savingsGoals = mapSavingGoals(records)
                registeredUsers = emptyList()
                groupChallenges = emptyList()
                pendingInvitations = emptyList()
                return
            }
            throw error
        }
        currentUserName = profiles.firstOrNull()?.fullName.orEmpty()
        try {
            records = repository.getGoals(uid).getOrThrow()
            OfflineSync.cacheSavingGoals(uid, records)
            savingsGoals = mapSavingGoals(records)
        } catch (error: Exception) {
            if (OfflineSync.isNetworkError(error) && cached != null) {
                OfflineSync.markReachable(false)
                records = cached
                savingsGoals = mapSavingGoals(records)
                return
            }
            throw error
        }

        syncLocalSavingGroups(uid)
        loadSharedSavings()
    }

    private suspend fun syncPendingSavingGoals(uid: String) {
        for (pending in OfflineSync.readPendingSavingGoals(uid)) {
            val result = if (pending.goalId.startsWith("local-")) {
                repository.createGoal(pending.copy(goalId = UUID.randomUUID().toString()))
            } else {
                repository.forceUpdateGoal(pending)
            }
            if (result.isSuccess) OfflineSync.clearPendingSavingGoal(uid, pending.goalId) else return
        }
    }

    private suspend fun syncLocalSavingGroups(uid: String) {
        val localGroups = OfflineSync.readLocalSavingGroups(uid)
        for (local in localGroups) {
            val created = groupRepository
                .createGroup(local.name, local.target, local.startDate, local.deadline)
                .getOrNull() ?: return
            if (local.saved > 0.0) {
                groupRepository.contribute(created.groupId, uid, local.saved)
                    .getOrElse { return }
            }
            OfflineSync.removeLocalSavingGroup(uid, local.id)
        }
    }

    private suspend fun loadSharedSavings() {
        val uid = userId()
        val data = groupRepository.load().getOrThrow()
        val usersById = data.users.associateBy { it.id }
        val displayName: (String) -> String = { id ->
            usersById[id]?.fullName?.ifBlank { usersById[id]?.email.orEmpty() }
                ?.ifBlank { "Monee user" } ?: "Monee user"
        }
        val avatarColors =
            listOf(
                Color(0xFF3B82F6),
                Color(0xFF8B5CF6),
                Color(0xFFEC4899),
                Color(0xFF14B8A6),
                Color(0xFFF97316),
            )

        currentUserName = displayName(uid)
        registeredUsers =
            data.users.filter { it.id != uid }.map { profile ->
                val name = profile.fullName.ifBlank { profile.email.substringBefore('@') }
                RegisteredUser(
                    id = profile.id,
                    name = name,
                    email = profile.email,
                    initials =
                        name.split(' ').filter { it.isNotBlank() }.take(2)
                            .joinToString("") { it.take(1).uppercase() }.ifBlank { "U" },
                    avatarColor = avatarColors[(profile.id.hashCode() and Int.MAX_VALUE) % avatarColors.size],
                    avatarUrl = profile.avatarUrl,
                )
            }

        fun membersFor(group: com.example.miniproject.data.SavingGroupRecord): List<GroupMemberProgress> {
            val rows = data.members.filter { it.groupId == group.groupId }
            val equalShare = if (rows.isEmpty()) group.targetAmount else group.targetAmount / rows.size
            return rows.map { member ->
                GroupMemberProgress(
                    name = displayName(member.userId),
                    goal = member.goalLabel,
                    saved =
                        data.contributions.filter {
                            it.groupId == group.groupId && it.userId == member.userId
                        }.sumOf { it.amount },
                    targetShare = member.targetShare.takeIf { it > 0 } ?: equalShare,
                    isMe = member.userId == uid,
                    userId = member.userId,
                )
            }
        }

        val joinedGroupIds = data.members.filter { it.userId == uid }.map { it.groupId }.toSet()
        groupChallenges =
            data.groups.filter { it.ownerId == uid || it.groupId in joinedGroupIds }.map { group ->
                GroupChallenge(
                    id = group.groupId,
                    name = group.groupName,
                    owner = displayName(group.ownerId),
                    ownerId = group.ownerId,
                    target = group.targetAmount,
                    startDate = group.startDate,
                    deadline = group.deadline,
                    members = membersFor(group),
                    invitations =
                        data.invitations.filter { it.groupId == group.groupId }.map { invitation ->
                            GroupInvitation(
                                userId = invitation.inviteeId,
                                name = displayName(invitation.inviteeId),
                                status = invitation.status.lowercase().replaceFirstChar { it.uppercase() },
                            )
                        },
                )
            }

        pendingInvitations =
            data.invitations.filter { it.inviteeId == uid && it.status == "PENDING" }.mapNotNull { invitation ->
                data.groups.find { it.groupId == invitation.groupId }?.let { group ->
                    PendingGroupInvite(
                        id = invitation.invitationId,
                        challengeName = group.groupName,
                        invitedBy = displayName(invitation.inviterId),
                        target = group.targetAmount,
                        startDate = group.startDate,
                        deadline = group.deadline,
                        members = membersFor(group),
                    )
                }
            }
    }

    private suspend fun save(
        id: String?,
        name: String,
        description: String,
        target: Double,
        start: String,
        deadline: String,
    ): Result<String> =
        lock.withLock {
            runCatching {
                require(name.isNotBlank() && target.isFinite() && target > 0) {
                    "Enter a name and a positive target."
                }
                require(!LocalDate.parse(start).isAfter(LocalDate.parse(deadline))) {
                    "Check the goal dates."
                }
                val old = records.find { it.goalId == id }
                val meta =
                    metadata(old?.description.orEmpty())
                        .put("text", description)
                        .put("start", start)
                val uid = userId()
                val goal = GoalRecord(
                    id ?: UUID.randomUUID().toString(), uid, name, meta.toString(), target,
                    old?.currentAmount ?: 0.0, deadline = deadline,
                )
                if (offlineNow()) {
                    val local = if (old == null) goal.copy(goalId = "local-${UUID.randomUUID()}") else goal
                    OfflineSync.saveLocalSavingGoal(uid, local)
                    load()
                    return@runCatching "Goal saved offline. It will sync when you are online."
                }
                val result = repository.saveGoal(goal, old)
                if (result.isFailure && OfflineSync.isNetworkError(result.exceptionOrNull())) {
                    OfflineSync.markReachable(false)
                    val local = if (old == null) goal.copy(goalId = "local-${UUID.randomUUID()}") else goal
                    OfflineSync.saveLocalSavingGoal(uid, local)
                    load()
                    return@runCatching "Goal saved offline. It will sync when you are online."
                }
                result.getOrThrow()
                OfflineSync.cacheSavingGoals(uid, records.filterNot { it.goalId == goal.goalId } + goal)
                load()
                "Goal saved."
            }
        }

    suspend fun addSavingsGoal(
        name: String,
        description: String,
        target: Double,
        startDate: String,
        deadline: String,
    ) = save(null, name, description, target, startDate, deadline)

    suspend fun updateSavingsGoal(
        goalId: String,
        name: String,
        description: String,
        target: Double,
        deadline: String,
    ) =
        save(
            goalId,
            name,
            description,
            target,
            savingsGoals.first { it.goalId == goalId }.startDate,
            deadline,
        )

    suspend fun deleteSavingsGoal(id: String) =
        lock.withLock {
            val old = records.first { it.goalId == id }
            val archived = old.copy(description = metadata(old.description).put("archived", true).toString())
            if (offlineNow()) {
                OfflineSync.saveLocalSavingGoal(userId(), archived)
            } else {
                val result = repository.saveGoal(archived, old)
                if (result.isFailure && OfflineSync.isNetworkError(result.exceptionOrNull())) {
                    OfflineSync.markReachable(false)
                    OfflineSync.saveLocalSavingGoal(userId(), archived)
                } else result.getOrThrow()
            }
            load()
        }

    suspend fun addSavingsContribution(
        goalId: String,
        amount: Double,
        date: String,
    ): Result<String> =
        lock.withLock {
            runCatching {
                require(amount.isFinite() && amount >= 0) { "Enter a zero or positive amount." }
                val old = records.first { it.goalId == goalId }
                val contributionDate = LocalDate.parse(date)
                val goalStart =
                    LocalDate.parse(
                        metadata(old.description)
                            .optString("start", old.createdAt.take(10).ifBlank { LocalDate.now().toString() })
                    )
                val goalDeadline = LocalDate.parse(old.deadline)
                require(!contributionDate.isBefore(goalStart)) {
                    "Contribution date cannot be before the start date."
                }
                require(!contributionDate.isAfter(goalDeadline)) {
                    "Contribution date cannot be after the deadline."
                }
                val meta = metadata(old.description)
                val entries = meta.optJSONArray("contributions") ?: JSONArray()
                entries.put(
                    JSONObject()
                        .put("id", UUID.randomUUID().toString())
                        .put("amount", amount)
                        .put("date", date)
                )
                meta.put("contributions", entries)
                val updated = old.copy(currentAmount = old.currentAmount + amount, description = meta.toString())
                if (offlineNow()) {
                    OfflineSync.saveLocalSavingGoal(userId(), updated)
                    load()
                    return@runCatching "Contribution saved offline. It will sync when you are online."
                }
                val result = repository.saveGoal(updated, old)
                if (result.isFailure && OfflineSync.isNetworkError(result.exceptionOrNull())) {
                    OfflineSync.markReachable(false)
                    OfflineSync.saveLocalSavingGoal(userId(), updated)
                    load()
                    return@runCatching "Contribution saved offline. It will sync when you are online."
                }
                result.getOrThrow()
                load()
                "Contribution saved."
            }
        }

    suspend fun deleteSavingsContribution(
        goalId: String,
        contributionId: String,
    ): Result<String> =
        lock.withLock {
            runCatching {
                val old = records.first { it.goalId == goalId }
                val meta = metadata(old.description)
                val entries = meta.optJSONArray("contributions") ?: JSONArray()
                var removedAmount = 0.0
                var removed = false
                for (index in entries.length() - 1 downTo 0) {
                    val entry = entries.getJSONObject(index)
                    if (entry.optString("id") == contributionId) {
                        removedAmount = entry.optDouble("amount", 0.0)
                        entries.remove(index)
                        removed = true
                        break
                    }
                }
                require(removed) { "Contribution not found." }
                meta.put("contributions", entries)
                val updated =
                    old.copy(
                        currentAmount = (old.currentAmount - removedAmount).coerceAtLeast(0.0),
                        description = meta.toString(),
                    )
                if (offlineNow()) {
                    OfflineSync.saveLocalSavingGoal(userId(), updated)
                    load()
                    return@runCatching "Contribution deleted offline. It will sync when you are online."
                }
                val result = repository.saveGoal(updated, old)
                if (result.isFailure && OfflineSync.isNetworkError(result.exceptionOrNull())) {
                    OfflineSync.markReachable(false)
                    OfflineSync.saveLocalSavingGoal(userId(), updated)
                    load()
                    return@runCatching "Contribution deleted offline. It will sync when you are online."
                }
                result.getOrThrow()
                load()
                "Contribution deleted successfully."
            }
        }

    suspend fun respondToInvitation(id: String, accept: Boolean): Result<String> =
        lock.withLock {
            runCatching {
                groupRepository.respond(id, if (accept) "ACCEPTED" else "DECLINED").getOrThrow()
                load()
                if (accept) "Invitation accepted." else "Invitation declined."
            }
        }

    suspend fun createGroupChallenge(
        name: String,
        target: Double,
        start: String,
        end: String,
    ): Result<String> = lock.withLock {
        runCatching {
            require(name.isNotBlank() && target.isFinite() && target > 0) {
                "Enter a name and positive target."
            }
            require(!LocalDate.parse(start).isAfter(LocalDate.parse(end))) {
                "The deadline must be on or after the start date."
            }
            if (offlineNow()) {
                val localId = "local-${UUID.randomUUID()}"
                groupChallenges =
                    groupChallenges +
                        GroupChallenge(
                            id = localId,
                            name = name.trim(),
                            owner = currentUserName.ifBlank { "You" },
                            ownerId = userId(),
                            target = target,
                            startDate = start,
                            deadline = end,
                            members =
                                listOf(
                                    GroupMemberProgress(
                                        name = currentUserName.ifBlank { "You" },
                                        goal = "Shared goal",
                                        saved = 0.0,
                                        targetShare = target,
                                        isMe = true,
                                    )
                                ),
                        )
                OfflineSync.cacheLocalSavingGroup(
                    userId(),
                    CachedSavingGroup(localId, name.trim(), userId(), target, start, end, 0.0),
                )
                return@runCatching "Group challenge saved locally. It will sync when you are online."
            }
            groupRepository.createGroup(name.trim(), target, start, end).getOrThrow()
            load()
            "Group challenge created."
        }
    }

    suspend fun inviteFriendToChallenge(id: String, user: RegisteredUser): Result<String> =
        lock.withLock {
            runCatching {
                require(!offlineNow()) {
                    "No internet. You cannot invite other users until you are online."
                }
                require(groupChallenges.any { it.id == id && it.ownerId == userId() }) {
                    "Only the group owner can invite members."
                }
                require(user.id != userId()) { "You are already in this challenge." }
                groupRepository.invite(id, userId(), user.id).getOrThrow()
                load()
                "Invitation sent to ${user.name}."
            }
        }

    suspend fun updateGroupChallenge(
        id: String,
        name: String,
        target: Double,
        start: String,
        end: String,
    ): Result<String> = lock.withLock {
        runCatching {
            require(name.isNotBlank() && target.isFinite() && target > 0) {
                "Enter a name and positive target."
            }
            require(!LocalDate.parse(start).isAfter(LocalDate.parse(end))) {
                "The deadline must be on or after the start date."
            }
            val uid = userId()
            require(groupChallenges.any { it.id == id && it.ownerId == uid }) {
                "Only the group owner can edit this challenge."
            }
            if (id.startsWith("local-")) {
                val local = OfflineSync.readLocalSavingGroups(uid).first { it.id == id }
                OfflineSync.cacheLocalSavingGroup(
                    uid,
                    local.copy(name = name.trim(), target = target, startDate = start, deadline = end),
                )
                groupChallenges = groupChallenges.map { group ->
                    if (group.id == id) group.copy(name = name.trim(), target = target, startDate = start, deadline = end)
                    else group
                }
                return@runCatching "Group challenge updated on your phone. It will sync when you are online."
            }
            groupRepository.updateGroup(id, uid, name.trim(), target, start, end).getOrThrow()
            load()
            "Group challenge updated."
        }
    }

    suspend fun removeGroupMember(groupId: String, memberId: String): Result<String> =
        lock.withLock {
            runCatching {
                val uid = userId()
                require(groupChallenges.any { it.id == groupId && it.ownerId == uid }) {
                    "Only the group owner can remove members."
                }
                require(memberId != uid) { "The group owner cannot be removed." }
                require(!offlineNow()) { "No internet. Member removal requires an online connection." }
                groupRepository.deleteMember(groupId, memberId, uid).getOrThrow()
                load()
                "Member removed successfully."
            }
        }

    suspend fun contributeToGroupChallenge(id: String, amount: Double): Result<String> =
        lock.withLock {
            runCatching {
                require(amount.isFinite() && amount >= 0) { "Enter a zero or positive amount." }
                if (offlineNow()) {
                    val uid = userId()
                    val localGroup = OfflineSync.readLocalSavingGroups(uid).firstOrNull { it.id == id }
                    if (localGroup != null) {
                        OfflineSync.cacheLocalSavingGroup(
                            uid,
                            localGroup.copy(saved = localGroup.saved + amount),
                        )
                        groupChallenges = groupChallenges.map { group ->
                            if (group.id != id) group
                            else group.copy(
                                members = group.members.map { member ->
                                    if (member.isMe) member.copy(saved = member.saved + amount) else member
                                }
                            )
                        }
                        return@runCatching "Contribution saved on your phone. It will sync when you are online."
                    }
                }
                groupRepository.contribute(id, userId(), amount).getOrThrow()
                load()
                groupChallenges.firstOrNull { it.id == id }?.successMessage
                    ?: "Contribution saved."
            }
        }

    suspend fun updateOwnGroupContribution(id: String, amount: Double): Result<String> =
        lock.withLock {
            runCatching {
                require(amount.isFinite() && amount >= 0) { "Enter a zero or positive amount." }
                val uid = userId()
                require(groupChallenges.any { it.id == id && it.members.any { member -> member.isMe } }) {
                    "You are not a member of this group."
                }
                if (offlineNow()) {
                    val localGroup = OfflineSync.readLocalSavingGroups(uid).firstOrNull { it.id == id }
                    require(localGroup != null) { "No internet. This contribution requires an online connection." }
                    OfflineSync.cacheLocalSavingGroup(uid, localGroup.copy(saved = amount))
                    groupChallenges = groupChallenges.map { group ->
                        if (group.id != id) group else group.copy(
                            members = group.members.map { member ->
                                if (member.isMe) member.copy(saved = amount) else member
                            }
                        )
                    }
                    return@runCatching "Contribution updated on your phone. It will sync when you are online."
                }
                groupRepository.replaceOwnContribution(id, uid, amount).getOrThrow()
                load()
                "Contribution updated."
            }
        }

    suspend fun deleteGroupChallenge(id: String): Result<String> =
        lock.withLock {
            runCatching {
                val uid = userId()
                if (id.startsWith("local-")) {
                    OfflineSync.removeLocalSavingGroup(uid, id)
                    groupChallenges = groupChallenges.filterNot { it.id == id }
                    return@runCatching "Group challenge removed from your phone."
                }
                require(!offlineNow()) {
                    "No internet. This group can only be removed when you are online."
                }
                require(groupChallenges.any { it.id == id && it.ownerId == uid }) {
                    "Only the group owner can remove this challenge."
                }
                groupRepository.deleteGroup(id, uid).getOrThrow()
                groupChallenges = groupChallenges.filterNot { it.id == id }
                "Group challenge removed."
            }
        }
}
