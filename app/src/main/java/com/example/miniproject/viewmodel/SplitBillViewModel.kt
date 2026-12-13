package com.example.miniproject.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.miniproject.data.GroupMember
import com.example.miniproject.data.ParticipantGroup
import com.example.miniproject.data.SplitAllocation
import com.example.miniproject.data.SplitBill
import com.example.miniproject.data.SplitItem
import com.example.miniproject.data.SplitMember
import com.example.miniproject.offline.OfflineSync
import com.example.miniproject.offline.OfflineUnavailableException
import com.example.miniproject.repository.ExpenseRepository
import com.example.miniproject.repository.SplitBillRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class SplitBillUiState(
    val bills: List<SplitBill> = emptyList(),
    val filteredBills: List<SplitBill> = emptyList(),
    val youOwe: Double = 0.0,
    val owedToYou: Double = 0.0,
    val openSplits: Int = 0,
    val settledAmount: Double = 0.0,
    val isLoading: Boolean = false,
    val error: String? = null,
    val isCreating: Boolean = false,
    val groups: List<ParticipantGroup> = emptyList(),
    val isLoadingGroups: Boolean = false,
    val searchedUser: UserResult? = null,
    val isSearching: Boolean = false,
    val searchError: String? = null
)

data class UserResult(
    val id: String,
    val name: String
)

class SplitBillViewModel(
    private val repo: SplitBillRepository = SplitBillRepository(),
    private val expenseRepo: ExpenseRepository = ExpenseRepository()
) : ViewModel() {
    private val _uiState = MutableStateFlow(SplitBillUiState())
    val uiState: StateFlow<SplitBillUiState> = _uiState.asStateFlow()

    // Remembered so the lists can refresh by themselves after offline changes are synced
    private var lastUserId: String? = null
    private var lastMonth: LocalDate = LocalDate.now()

    init {
        viewModelScope.launch {
            OfflineSync.synced.collect {
                lastUserId?.let { loadBills(it, lastMonth) }
            }
        }
    }

    // Newest bill date first; on the same date the most recently created first.
    // A bill still waiting to sync (made offline) has no created_at yet, so it counts as newest.
    private fun newestFirst(list: List<SplitBill>): List<SplitBill> = list.sortedWith(
        compareByDescending<SplitBill> { it.billDate.take(10) }
            .thenByDescending { b ->
                b.createdAt?.let {
                    runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
                } ?: Long.MAX_VALUE
            }
    )

    private fun computeMonthSummary(
        userId: String,
        allBills: List<SplitBill>,
        selectedMonth: LocalDate,
        detailsByBillId: Map<String, BillDetailData>
    ): SplitBillUiState {
        val monthStr = selectedMonth.format(DateTimeFormatter.ofPattern("yyyy-MM"))
        val filtered = newestFirst(allBills.filter { bill ->
            bill.billDate.startsWith(monthStr, ignoreCase = true)
        })

        val openSplits = filtered.count {
            it.status.equals("ACTIVE", ignoreCase = true)
        }
        val settledAmount = filtered
            .filter { it.status.equals("SETTLED", ignoreCase = true) }
            .sumOf { it.totalAmount }

        var youOwe = 0.0
        var owedToYou = 0.0

        filtered.forEach { bill ->
            val detail = detailsByBillId[bill.splitBillId] ?: return@forEach
            detail.allocations.forEach { alloc ->
                val item = detail.items.find { it.splitItemId == alloc.splitItemId }
                val member = detail.members.find { it.splitMemberId == alloc.splitMemberId }

                if (member != null && item != null) {
                    val isPayer = item.payerId == member.splitMemberId
                    when {
                        member.userId == userId && !alloc.isPaid && !isPayer -> {
                            youOwe += alloc.shareAmount
                        }
                        item.payerId?.let { payerId ->
                            val payer = detail.members.find { it.splitMemberId == payerId }
                            payer?.userId == userId &&
                                    member.userId != userId &&
                                    !alloc.isPaid
                        } == true -> {
                            owedToYou += alloc.shareAmount
                        }
                    }
                }
            }
        }

        return _uiState.value.copy(
            bills = allBills,
            filteredBills = filtered,
            youOwe = youOwe,
            owedToYou = owedToYou,
            openSplits = openSplits,
            settledAmount = settledAmount,
            isLoading = false,
            error = null
        )
    }

    // Name of a registered user (used to show a shared group's owner). Null when offline or not found.
    private val nameCache = mutableMapOf<String, String>()

    suspend fun userDisplayName(userId: String): String? {
        nameCache[userId]?.let { return it }
        if (!OfflineSync.isOnlineNow()) return null
        return repo.searchUserById(userId).getOrNull()
            ?.let { it["name"] ?: it["full_name"] }
            ?.also { nameCache[userId] = it }
    }

    fun clearSearch() {
        _uiState.value = _uiState.value.copy(
            searchedUser = null,
            searchError = null,
            isSearching = false
        )
    }

    fun searchUserById(userId: String) {
        viewModelScope.launch {
            if (!OfflineSync.isOnlineNow()) {
                _uiState.value = _uiState.value.copy(
                    isSearching = false,
                    searchError = "User search requires an internet connection."
                )
                return@launch
            }

            _uiState.value = _uiState.value.copy(
                isSearching = true,
                searchError = null,
                searchedUser = null
            )

            repo.searchUserById(userId)
                .onSuccess { userData ->
                    OfflineSync.markReachable(true)
                    if (userData != null) {
                        val name = userData["name"]
                            ?: userData["full_name"]
                            ?: "User"
                        _uiState.value = _uiState.value.copy(
                            isSearching = false,
                            searchedUser = UserResult(id = userId, name = name)
                        )
                    } else {
                        _uiState.value = _uiState.value.copy(
                            isSearching = false,
                            searchError = "User not found"
                        )
                    }
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err)) OfflineSync.markReachable(false)
                    _uiState.value = _uiState.value.copy(
                        isSearching = false,
                        searchError = err.message ?: "Search failed"
                    )
                }
        }
    }

    fun loadBills(userId: String, selectedMonth: LocalDate = LocalDate.now()) {
        lastUserId = userId
        lastMonth = selectedMonth
        viewModelScope.launch {
            if (OfflineSync.ready) OfflineSync.rememberUser(userId)
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                error = null
            )

            val monthStr = selectedMonth.format(DateTimeFormatter.ofPattern("yyyy-MM"))

            if (!OfflineSync.isOnlineNow()) {
                val cachedBills = if (OfflineSync.ready) OfflineSync.readSplitBills(userId) else null
                if (cachedBills != null) {
                    val details = mutableMapOf<String, BillDetailData>()
                    cachedBills
                        .filter { it.billDate.startsWith(monthStr, ignoreCase = true) }
                        .forEach { b ->
                            OfflineSync.readBillBundle(userId, b.splitBillId)?.let { bundle ->
                                details[b.splitBillId] = BillDetailData(
                                    bill = bundle.bill,
                                    members = bundle.members,
                                    items = bundle.items,
                                    allocations = bundle.allocations
                                )
                            }
                        }
                    _uiState.value = computeMonthSummary(userId, cachedBills, selectedMonth, details)
                } else {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        error = "No saved split bills on this phone yet. Connect to internet to load."
                    )
                }
                return@launch
            }

            repo.getSplitBillsForUser(userId)
                .onSuccess { allBills ->
                    OfflineSync.markReachable(true)
                    if (OfflineSync.ready) OfflineSync.cacheSplitBills(userId, allBills)

                    val details = mutableMapOf<String, BillDetailData>()
                    allBills
                        .filter { it.billDate.startsWith(monthStr, ignoreCase = true) }
                        .forEach { bill ->
                            val members = repo.getMembers(bill.splitBillId).getOrNull()
                            val items = repo.getItems(bill.splitBillId).getOrNull()
                            val allocs = repo.getAllocations(bill.splitBillId).getOrNull()
                            if (members != null && items != null && allocs != null) {
                                if (OfflineSync.ready) {
                                    OfflineSync.cacheBillBundle(userId, bill, members, items, allocs)
                                }
                                details[bill.splitBillId] = BillDetailData(bill, members, items, allocs)
                            }
                        }

                    _uiState.value = computeMonthSummary(userId, allBills, selectedMonth, details)
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err)) {
                        OfflineSync.markReachable(false)
                        val cachedBills = if (OfflineSync.ready) OfflineSync.readSplitBills(userId) else null
                        if (cachedBills != null) {
                            val details = mutableMapOf<String, BillDetailData>()
                            cachedBills
                                .filter { it.billDate.startsWith(monthStr, ignoreCase = true) }
                                .forEach { b ->
                                    OfflineSync.readBillBundle(userId, b.splitBillId)?.let { bundle ->
                                        details[b.splitBillId] = BillDetailData(
                                            bill = bundle.bill,
                                            members = bundle.members,
                                            items = bundle.items,
                                            allocations = bundle.allocations
                                        )
                                    }
                                }
                            _uiState.value = computeMonthSummary(userId, cachedBills, selectedMonth, details)
                            return@onFailure
                        }
                    }
                    _uiState.value = _uiState.value.copy(
                        error = err.message ?: "Failed to load bills",
                        isLoading = false
                    )
                }
        }
    }

    fun loadAllBills(userId: String) {
        viewModelScope.launch {
            if (OfflineSync.ready) OfflineSync.rememberUser(userId)
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)

            if (!OfflineSync.isOnlineNow()) {
                val cached = if (OfflineSync.ready) OfflineSync.readSplitBills(userId) else null
                if (cached != null) {
                    _uiState.value = _uiState.value.copy(bills = newestFirst(cached), isLoading = false, error = null)
                } else {
                    _uiState.value = _uiState.value.copy(
                        error = "No saved split bills on this phone yet.",
                        isLoading = false
                    )
                }
                return@launch
            }

            repo.getSplitBillsForUser(userId)
                .onSuccess { allBills ->
                    OfflineSync.markReachable(true)
                    if (OfflineSync.ready) OfflineSync.cacheSplitBills(userId, allBills)
                    _uiState.value = _uiState.value.copy(
                        bills = allBills,
                        isLoading = false
                    )
                    // Save every bill's details too (all months), so any bill opens offline.
                    // Runs in the background; the list is already on screen.
                    if (OfflineSync.ready) {
                        viewModelScope.launch {
                            allBills.forEach { bill ->
                                val members = repo.getMembers(bill.splitBillId).getOrNull()
                                val items = repo.getItems(bill.splitBillId).getOrNull()
                                val allocs = repo.getAllocations(bill.splitBillId).getOrNull()
                                if (members != null && items != null && allocs != null) {
                                    OfflineSync.cacheBillBundle(userId, bill, members, items, allocs)
                                }
                            }
                        }
                    }
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err)) {
                        OfflineSync.markReachable(false)
                        val cached = if (OfflineSync.ready) OfflineSync.readSplitBills(userId) else null
                        if (cached != null) {
                            _uiState.value = _uiState.value.copy(bills = newestFirst(cached), isLoading = false, error = null)
                            return@onFailure
                        }
                    }
                    _uiState.value = _uiState.value.copy(
                        error = err.message ?: "Failed to load bills",
                        isLoading = false
                    )
                }
        }
    }

    // FIX: the return type was cut off ("Result>") and would not compile
    suspend fun calculateSettlements(billId: String): Result<Map<String, Double>> {
        return try {
            val items = repo.getItems(billId).getOrThrow()

            val balances = mutableMapOf<String, Double>()

            items.forEach { item ->
                val payerId = item.payerId ?: return@forEach
                val amount = item.amount
                balances[payerId] = balances.getOrDefault(payerId, 0.0) + amount

                repo.getAllocationsByItem(item.splitItemId).getOrNull()?.forEach { alloc ->
                    balances[alloc.splitMemberId] =
                        balances.getOrDefault(alloc.splitMemberId, 0.0) - alloc.shareAmount
                }
            }

            Result.success(balances.toMap())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ==========================================
    // GROUPS
    // ==========================================
    fun loadGroups(userId: String) {
        viewModelScope.launch {
            if (OfflineSync.ready) OfflineSync.rememberUser(userId)
            _uiState.value = _uiState.value.copy(
                isLoadingGroups = true,
                error = null
            )

            if (!OfflineSync.isOnlineNow()) {
                val cached = if (OfflineSync.ready) OfflineSync.readGroups(userId) else null
                _uiState.value = _uiState.value.copy(
                    groups = cached.orEmpty(),
                    isLoadingGroups = false
                )
                return@launch
            }

            repo.getGroupsForUser(userId)
                .onSuccess { groups ->
                    OfflineSync.markReachable(true)
                    if (OfflineSync.ready) {
                        val pairs = groups.map { g ->
                            val m = repo.getGroupMembers(g.groupId).getOrNull().orEmpty()
                            g to m
                        }
                        // replaceAll: drops groups deleted elsewhere and temporary offline copies
                        OfflineSync.cacheGroups(userId, pairs, replaceAll = true)
                    }
                    _uiState.value = _uiState.value.copy(
                        groups = groups,
                        isLoadingGroups = false
                    )
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err)) {
                        OfflineSync.markReachable(false)
                        val cached = if (OfflineSync.ready) OfflineSync.readGroups(userId) else null
                        if (cached != null) {
                            _uiState.value = _uiState.value.copy(groups = cached, isLoadingGroups = false)
                            return@onFailure
                        }
                    }
                    _uiState.value = _uiState.value.copy(
                        error = err.message ?: "Failed to load groups",
                        isLoadingGroups = false
                    )
                }
        }
    }

    fun createGroup(
        group: ParticipantGroup,
        members: List<GroupMember>,
        onSuccess: (String) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            if (!OfflineSync.isOnlineNow()) {
                // the waiting change is merged into what is shown, so nothing else is cached here
                if (OfflineSync.ready) OfflineSync.queueCreateGroup(group.userId, group, members)
                _uiState.value = _uiState.value.copy(
                    groups = _uiState.value.groups + group,
                    error = null
                )
                onSuccess(group.groupId)
                return@launch
            }

            repo.createGroupWithMembers(group, members)
                .onSuccess { groupId ->
                    OfflineSync.markReachable(true)
                    val savedGroup = group.copy(groupId = groupId)
                    if (OfflineSync.ready) {
                        OfflineSync.cacheGroups(group.userId, listOf(savedGroup to members))
                    }
                    _uiState.value = _uiState.value.copy(
                        groups = _uiState.value.groups + savedGroup,
                        error = null
                    )
                    onSuccess(groupId)
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err) && OfflineSync.ready) {
                        OfflineSync.markReachable(false)
                        OfflineSync.queueCreateGroup(group.userId, group, members)
                        _uiState.value = _uiState.value.copy(
                            groups = _uiState.value.groups + group,
                            error = null
                        )
                        onSuccess(group.groupId)
                        return@onFailure
                    }
                    val msg = err.message ?: "Failed to create group"
                    _uiState.value = _uiState.value.copy(error = msg)
                    onError(msg)
                }
        }
    }

    suspend fun loadGroupMembers(groupId: String, userId: String? = null): Result<List<GroupMember>> {
        if (!OfflineSync.isOnlineNow()) {
            val cached = userId?.let { OfflineSync.readGroupMembers(it, groupId) }
            return if (cached != null) Result.success(cached)
            else Result.failure(OfflineUnavailableException("Group members are not cached offline."))
        }

        return repo.getGroupMembers(groupId)
            .onSuccess { list ->
                OfflineSync.markReachable(true)
                userId?.let { if (OfflineSync.ready) OfflineSync.cacheGroupMembers(it, groupId, list) }
            }
            .onFailure { err ->
                if (OfflineSync.isNetworkError(err)) {
                    OfflineSync.markReachable(false)
                    userId?.let { OfflineSync.readGroupMembers(it, groupId) }?.let {
                        return Result.success(it)
                    }
                }
            }
    }

    fun deleteGroup(groupId: String, userId: String? = null) {
        viewModelScope.launch {
            if (!OfflineSync.isOnlineNow()) {
                userId?.let { if (OfflineSync.ready) OfflineSync.queueDeleteGroup(it, groupId) }
                _uiState.value = _uiState.value.copy(
                    groups = _uiState.value.groups.filter { it.groupId != groupId }
                )
                return@launch
            }

            repo.deleteGroup(groupId)
                .onSuccess {
                    OfflineSync.markReachable(true)
                    // otherwise the deleted group would come back from the saved copy while offline
                    userId?.let { if (OfflineSync.ready) OfflineSync.removeCachedGroup(it, groupId) }
                    _uiState.value = _uiState.value.copy(
                        groups = _uiState.value.groups.filter { it.groupId != groupId }
                    )
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err)) {
                        OfflineSync.markReachable(false)
                        userId?.let { if (OfflineSync.ready) OfflineSync.queueDeleteGroup(it, groupId) }
                        _uiState.value = _uiState.value.copy(
                            groups = _uiState.value.groups.filter { it.groupId != groupId }
                        )
                        return@onFailure
                    }
                    _uiState.value = _uiState.value.copy(
                        error = err.message ?: "Failed to delete group"
                    )
                }
        }
    }

    data class BillDetailData(
        val bill: SplitBill,
        val members: List<SplitMember>,
        val items: List<SplitItem>,
        val allocations: List<SplitAllocation>,
        val settlements: Map<String, Double> = emptyMap()
    )

    suspend fun loadBillDetail(billId: String, userId: String? = null): Result<BillDetailData> {
        if (!OfflineSync.isOnlineNow()) {
            val cached = userId?.let { OfflineSync.readBillBundle(it, billId) }
            return if (cached != null) {
                Result.success(
                    BillDetailData(
                        bill = cached.bill,
                        members = cached.members,
                        items = cached.items,
                        allocations = cached.allocations
                    )
                )
            } else {
                Result.failure(OfflineUnavailableException("Bill details are not saved offline."))
            }
        }

        return try {
            val bill = repo.getSplitBill(billId).getOrThrow()
            val members = repo.getMembers(billId).getOrThrow()
            val items = repo.getItems(billId).getOrThrow()
            val allocations = repo.getAllocations(billId).getOrThrow()
            val settlements = calculateSettlements(billId).getOrNull() ?: emptyMap()

            OfflineSync.markReachable(true)
            userId?.let {
                if (OfflineSync.ready) OfflineSync.cacheBillBundle(it, bill, members, items, allocations)
            }

            Result.success(BillDetailData(bill, members, items, allocations, settlements))
        } catch (e: Exception) {
            if (OfflineSync.isNetworkError(e)) {
                OfflineSync.markReachable(false)
                userId?.let { OfflineSync.readBillBundle(it, billId) }?.let { cached ->
                    return Result.success(
                        BillDetailData(
                            bill = cached.bill,
                            members = cached.members,
                            items = cached.items,
                            allocations = cached.allocations
                        )
                    )
                }
            }
            Result.failure(e)
        }
    }

    fun createSplitBill(
        bill: SplitBill,
        members: List<SplitMember>,
        items: List<SplitItem>,
        allocations: List<SplitAllocation>,
        onSuccess: (String) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isCreating = true,
                error = null
            )

            if (!OfflineSync.isOnlineNow()) {
                val localId = if (OfflineSync.ready) {
                    OfflineSync.queueCreateSplitBill(bill.userId, bill, members, items, allocations)
                } else {
                    bill.splitBillId
                }
                _uiState.value = _uiState.value.copy(isCreating = false)
                onSuccess(localId)
                return@launch
            }

            val billData = SplitBillRepository.SplitBillData(
                bill = bill,
                members = members,
                items = items,
                allocations = allocations
            )

            repo.createCompleteSplitBill(billData)
                .onSuccess { billId ->
                    OfflineSync.markReachable(true)
                    val myMemberId = members.firstOrNull { it.isMe }?.splitMemberId
                    val myShare = allocations
                        .filter { it.splitMemberId == myMemberId }
                        .sumOf { it.shareAmount }

                    if (myMemberId != null && myShare > 0) {
                        expenseRepo.addSplitBillExpense(
                            userId = bill.userId,
                            billId = billId,
                            title = bill.title,
                            date = bill.billDate,
                            amount = myShare
                        ).onFailure {
                            android.util.Log.e("SplitBillVM", "Could not add expense for bill", it)
                        }
                    }

                    _uiState.value = _uiState.value.copy(isCreating = false)
                    onSuccess(billId)
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err) && OfflineSync.ready) {
                        OfflineSync.markReachable(false)
                        val localId = OfflineSync.queueCreateSplitBill(bill.userId, bill, members, items, allocations)
                        _uiState.value = _uiState.value.copy(isCreating = false)
                        onSuccess(localId)
                        return@onFailure
                    }
                    _uiState.value = _uiState.value.copy(
                        isCreating = false,
                        error = err.message ?: "Failed to create bill"
                    )
                    onError(err.message ?: "Unknown error")
                }
        }
    }

    fun updateSplitBill(
        billId: String,
        bill: SplitBill,
        members: List<SplitMember>,
        items: List<SplitItem>,
        allocations: List<SplitAllocation>,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isCreating = true, error = null)

            if (!OfflineSync.isOnlineNow()) {
                if (OfflineSync.ready) {
                    OfflineSync.queueUpdateSplitBill(bill.userId, billId, bill, members, items, allocations)
                }
                _uiState.value = _uiState.value.copy(isCreating = false)
                onSuccess()
                return@launch
            }

            val data = SplitBillRepository.SplitBillData(bill, members, items, allocations)
            repo.updateCompleteSplitBill(billId, data)
                .onSuccess {
                    OfflineSync.markReachable(true)
                    val myMemberId = members.firstOrNull { it.isMe }?.splitMemberId
                    val myShare = allocations
                        .filter { it.splitMemberId == myMemberId }
                        .sumOf { it.shareAmount }
                    if (myMemberId != null) {
                        expenseRepo.updateSplitBillExpense(
                            billId = billId,
                            userId = bill.userId,
                            title = bill.title,
                            amount = myShare
                        ).onFailure {
                            android.util.Log.e("SplitBillVM", "Could not update expense for bill", it)
                        }
                    }
                    _uiState.value = _uiState.value.copy(isCreating = false)
                    onSuccess()
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err) && OfflineSync.ready) {
                        OfflineSync.markReachable(false)
                        OfflineSync.queueUpdateSplitBill(bill.userId, billId, bill, members, items, allocations)
                        _uiState.value = _uiState.value.copy(isCreating = false)
                        onSuccess()
                        return@onFailure
                    }
                    _uiState.value = _uiState.value.copy(
                        isCreating = false,
                        error = err.message ?: "Failed to update bill"
                    )
                    onError(err.message ?: "Unknown error")
                }
        }
    }

    fun deleteBill(
        billId: String,
        userId: String,
        selectedMonth: LocalDate,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val known = _uiState.value.bills.find { it.splitBillId == billId }
            if (known != null && known.userId != userId) {
                _uiState.value = _uiState.value.copy(error = "Only the creator can delete this bill")
                return@launch
            }

            if (!OfflineSync.isOnlineNow()) {
                if (OfflineSync.ready) OfflineSync.queueDeleteSplitBill(userId, billId)
                loadBills(userId, selectedMonth)
                onDone()
                return@launch
            }

            expenseRepo.clearSplitBillReference(billId)

            repo.deleteSplitBill(billId)
                .onSuccess {
                    OfflineSync.markReachable(true)
                    loadBills(userId, selectedMonth)
                    onDone()
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err) && OfflineSync.ready) {
                        OfflineSync.markReachable(false)
                        OfflineSync.queueDeleteSplitBill(userId, billId)
                        loadBills(userId, selectedMonth)
                        onDone()
                        return@onFailure
                    }
                    _uiState.value = _uiState.value.copy(
                        error = err.message ?: "Failed to delete bill"
                    )
                }
        }
    }

    fun settleAllocation(
        splitAllocationId: String,
        billId: String,
        userId: String,
        selectedMonth: LocalDate
    ) {
        viewModelScope.launch {
            repo.markAsPaid(splitAllocationId, System.currentTimeMillis())
                .onSuccess {
                    OfflineSync.markReachable(true)
                    loadBills(userId, selectedMonth)
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err)) OfflineSync.markReachable(false)
                    _uiState.value = _uiState.value.copy(
                        error = err.message ?: "Failed to settle"
                    )
                }
        }
    }

    fun settleBill(billId: String, userId: String, selectedMonth: LocalDate) {
        viewModelScope.launch {
            if (!OfflineSync.isOnlineNow()) {
                if (OfflineSync.ready) OfflineSync.queueSettleBill(userId, billId)
                loadBills(userId, selectedMonth)
                return@launch
            }

            repo.updateStatus(billId, "SETTLED")
                .onSuccess {
                    OfflineSync.markReachable(true)
                    loadBills(userId, selectedMonth)
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err) && OfflineSync.ready) {
                        OfflineSync.markReachable(false)
                        OfflineSync.queueSettleBill(userId, billId)
                        loadBills(userId, selectedMonth)
                        return@onFailure
                    }
                    _uiState.value = _uiState.value.copy(
                        error = err.message ?: "Failed to settle bill"
                    )
                }
        }
    }

    // After a settle: reload the list so the new status shows as soon as the user is back on it
    private fun finishSettle(onDone: () -> Unit) {
        lastUserId?.let { loadBills(it, lastMonth) }
        onDone()
    }

    fun settleMember(
        billId: String,
        memberId: String,
        currentUserId: String? = null,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            if (!OfflineSync.isOnlineNow()) {
                val actorId = currentUserId ?: _uiState.value.bills.firstOrNull { it.splitBillId == billId }?.userId
                if (actorId != null && OfflineSync.ready) {
                    OfflineSync.queueSettleMember(actorId, billId, memberId, now)
                }
                finishSettle(onDone)
                return@launch
            }

            try {
                val unpaid = repo.getAllocations(billId).getOrThrow()
                    .filter { it.splitMemberId == memberId && !it.isPaid }
                unpaid.forEach { repo.markAsPaid(it.splitAllocationId, now).getOrThrow() }

                if (currentUserId != null && unpaid.isNotEmpty()) {
                    val bill = repo.getSplitBill(billId).getOrNull()
                    val member = repo.getMembers(billId).getOrNull()
                        ?.find { it.splitMemberId == memberId }
                    val share = unpaid.sumOf { it.shareAmount }

                    if (bill != null && member?.userId == currentUserId &&
                        bill.userId != currentUserId && share > 0
                    ) {
                        expenseRepo.addSplitBillExpense(
                            userId = currentUserId,
                            billId = billId,
                            title = bill.title,
                            date = LocalDate.now().toString(),
                            amount = share
                        ).onFailure {
                            android.util.Log.e("SplitBillVM", "Could not add expense for paid share", it)
                        }
                    }
                }
                OfflineSync.markReachable(true)
                finishSettle(onDone)
            } catch (e: Exception) {
                if (OfflineSync.isNetworkError(e)) {
                    OfflineSync.markReachable(false)
                    val actorId = currentUserId ?: _uiState.value.bills.firstOrNull { it.splitBillId == billId }?.userId
                    if (actorId != null && OfflineSync.ready) {
                        OfflineSync.queueSettleMember(actorId, billId, memberId, now)
                        finishSettle(onDone)
                        return@launch
                    }
                }
                android.util.Log.e("SplitBillVM", "settleMember failed", e)
                _uiState.value = _uiState.value.copy(error = e.message ?: "Failed to settle")
            }
        }
    }

    fun settleWholeBill(billId: String, currentUserId: String? = null, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            if (!OfflineSync.isOnlineNow()) {
                val actorId = currentUserId ?: _uiState.value.bills.firstOrNull { it.splitBillId == billId }?.userId
                if (actorId != null && OfflineSync.ready) {
                    OfflineSync.queueSettleBill(actorId, billId, now)
                }
                finishSettle(onDone)
                return@launch
            }

            try {
                val unpaid = repo.getAllocations(billId).getOrThrow()
                    .filter { !it.isPaid }
                unpaid.forEach { repo.markAsPaid(it.splitAllocationId, now).getOrThrow() }
                repo.updateStatus(billId, "SETTLED").getOrThrow()
                OfflineSync.markReachable(true)
                finishSettle(onDone)
            } catch (e: Exception) {
                if (OfflineSync.isNetworkError(e)) {
                    OfflineSync.markReachable(false)
                    val actorId = currentUserId ?: _uiState.value.bills.firstOrNull { it.splitBillId == billId }?.userId
                    if (actorId != null && OfflineSync.ready) {
                        OfflineSync.queueSettleBill(actorId, billId, now)
                        finishSettle(onDone)
                        return@launch
                    }
                }
                android.util.Log.e("SplitBillVM", "settleWholeBill failed", e)
                _uiState.value = _uiState.value.copy(error = e.message ?: "Failed to settle bill")
            }
        }
    }

    fun filterBillsByStatus(status: String): List<SplitBill> {
        return when (status.uppercase()) {
            "ACTIVE" -> _uiState.value.filteredBills.filter {
                it.status.equals("ACTIVE", ignoreCase = true)
            }
            "SETTLED" -> _uiState.value.filteredBills.filter {
                it.status.equals("SETTLED", ignoreCase = true)
            }
            "CANCELLED" -> _uiState.value.filteredBills.filter {
                it.status.equals("CANCELLED", ignoreCase = true)
            }
            else -> _uiState.value.filteredBills
        }
    }

    fun updateGroup(
        group: ParticipantGroup,
        members: List<GroupMember>,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            if (!OfflineSync.isOnlineNow()) {
                if (OfflineSync.ready) OfflineSync.queueUpdateGroup(group.userId, group, members)
                _uiState.value = _uiState.value.copy(
                    groups = _uiState.value.groups.map { if (it.groupId == group.groupId) group else it },
                    error = null
                )
                onSuccess()
                return@launch
            }

            repo.updateGroupWithMembers(group, members)
                .onSuccess {
                    OfflineSync.markReachable(true)
                    if (OfflineSync.ready) {
                        OfflineSync.cacheGroups(group.userId, listOf(group to members))
                    }
                    _uiState.value = _uiState.value.copy(
                        groups = _uiState.value.groups.map { if (it.groupId == group.groupId) group else it },
                        error = null
                    )
                    onSuccess()
                }
                .onFailure { err ->
                    if (OfflineSync.isNetworkError(err) && OfflineSync.ready) {
                        OfflineSync.markReachable(false)
                        OfflineSync.queueUpdateGroup(group.userId, group, members)
                        _uiState.value = _uiState.value.copy(
                            groups = _uiState.value.groups.map { if (it.groupId == group.groupId) group else it },
                            error = null
                        )
                        onSuccess()
                        return@onFailure
                    }
                    val msg = err.message ?: "Failed to update group"
                    _uiState.value = _uiState.value.copy(error = msg)
                    onError(msg)
                }
        }
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null)
    }
}
