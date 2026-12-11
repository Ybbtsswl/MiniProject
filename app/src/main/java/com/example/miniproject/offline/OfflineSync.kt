package com.example.miniproject.offline

import android.content.Context
import android.util.Log
import com.example.miniproject.data.Category
import com.example.miniproject.data.Expense
import com.example.miniproject.data.GroupMember
import com.example.miniproject.data.ParticipantGroup
import com.example.miniproject.data.SplitAllocation
import com.example.miniproject.data.SplitBill
import com.example.miniproject.data.SplitItem
import com.example.miniproject.data.SplitMember
import com.example.miniproject.repository.ExpenseRepository
import com.example.miniproject.repository.SplitBillRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class OfflineUnavailableException(message: String) : Exception(message)

// Same shared rows as the Supabase "categories" table (user_id = NULL).
// Used only when nothing has been saved on the phone yet (first launch while offline).
object DefaultCategories {
    val list = listOf(
        Category("CAT001", "", "Food", "🍜"),
        Category("CAT002", "", "Transport", "🚌"),
        Category("CAT003", "", "Shopping", "🛍️"),
        Category("CAT004", "", "Groceries", "🛒"),
        Category("CAT005", "", "Bills", "📄"),
        Category("CAT006", "", "Entertainment", "🎬"),
        Category("CAT999", "", "Others", "📁")
    )
}

object OfflineSync {
    private const val TAG = "OfflineSync"
    const val LOCAL_PREFIX = "local-"
    const val OP_ADD = "ADD"
    const val OP_UPDATE = "UPDATE"
    const val OP_DELETE = "DELETE"

    const val OP_CREATE_BILL = "CREATE_BILL"
    const val OP_UPDATE_BILL = "UPDATE_BILL"
    const val OP_DELETE_BILL = "DELETE_BILL"
    const val OP_SETTLE_MEMBER = "SETTLE_MEMBER"
    const val OP_SETTLE_BILL = "SETTLE_BILL"
    const val OP_CREATE_GROUP = "CREATE_GROUP"
    const val OP_UPDATE_GROUP = "UPDATE_GROUP"
    const val OP_DELETE_GROUP = "DELETE_GROUP"

    @Volatile private var appContext: Context? = null
    val ready: Boolean get() = appContext != null

    private val stores = ConcurrentHashMap<String, OfflineStore>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncLock = Mutex()

    val isOnline: StateFlow<Boolean> = NetworkMonitor.isOnline

    private val _pendingCount = MutableStateFlow(0)
    val pendingCount: StateFlow<Int> = _pendingCount.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _synced = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val synced: SharedFlow<Unit> = _synced.asSharedFlow()

    private fun totalPending(d: OfflineData): Int = d.pending.size + d.pendingSplitOps.size

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        NetworkMonitor.start(context.applicationContext) { syncNow() }
        lastUserId()?.let { _pendingCount.value = totalPending(store(it).snapshot()) }
        syncNow()
    }

    fun clearMessage() {
        _message.value = null
    }

    fun isOnlineNow(): Boolean = NetworkMonitor.isOnlineNow()

    fun markReachable(ok: Boolean) = NetworkMonitor.reportReachable(ok)

    fun isNetworkError(t: Throwable?): Boolean {
        var cause = t
        var depth = 0
        while (cause != null && depth < 8) {
            if (cause is IOException) return true
            val name = cause.javaClass.simpleName
            if (name.contains("Timeout") || name.contains("HttpRequestException") ||
                name.contains("UnresolvedAddress") || name.contains("ConnectException")
            ) return true
            val msg = cause.message.orEmpty()
            if (msg.contains("Unable to resolve host") || msg.contains("Failed to connect")) return true
            cause = cause.cause
            depth++
        }
        return false
    }

    fun rememberUser(userId: String) {
        appContext?.getSharedPreferences("offline_sync", Context.MODE_PRIVATE)
            ?.edit()?.putString("last_user", userId)?.apply()
    }

    private fun lastUserId(): String? =
        appContext?.getSharedPreferences("offline_sync", Context.MODE_PRIVATE)?.getString("last_user", null)

    private fun store(userId: String): OfflineStore {
        val dir = appContext!!.filesDir
        return stores.getOrPut(userId) { OfflineStore(dir, userId) }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    // ---------- copy of server expense data ----------

    suspend fun cacheMonth(userId: String, month: String, list: List<Expense>) = io {
        val ids = list.map { it.expenseId }.toSet()
        store(userId).update { d ->
            d.copy(
                expenses = d.expenses.filterNot { it.date.startsWith(month) || it.expenseId in ids } + list,
                cachedMonths = d.cachedMonths + month
            )
        }
    }

    suspend fun cacheAll(userId: String, list: List<Expense>) = io {
        store(userId).update { d -> d.copy(expenses = list, cachedAll = true) }
    }

    suspend fun cacheFiltered(userId: String, list: List<Expense>) = io {
        val ids = list.map { it.expenseId }.toSet()
        store(userId).update { d -> d.copy(expenses = d.expenses.filterNot { it.expenseId in ids } + list) }
    }

    suspend fun cacheCategories(userId: String?, list: List<Category>) = io {
        store(userId ?: "guest").update { d -> d.copy(categories = list) }
    }

    suspend fun readCategories(userId: String?): List<Category>? = io {
        store(userId ?: "guest").snapshot().categories.takeIf { it.isNotEmpty() }
            ?: DefaultCategories.list
    }

    suspend fun withPending(userId: String, serverList: List<Expense>, month: String?): List<Expense> = io {
        val pending = store(userId).snapshot().pending
        if (pending.isEmpty()) {
            serverList
        } else {
            applyPending(serverList, pending)
                .filter { month == null || it.date.startsWith(month) }
                .sortedByDescending { it.date }
        }
    }

    suspend fun readMonth(userId: String, month: String): List<Expense>? = io {
        val d = store(userId).snapshot()
        if (!d.cachedAll && month !in d.cachedMonths) null
        else applyPending(d.expenses, d.pending)
            .filter { it.date.startsWith(month) }
            .sortedByDescending { it.date }
    }

    suspend fun readAll(userId: String): List<Expense>? = io {
        val d = store(userId).snapshot()
        if (!d.cachedAll) null
        else applyPending(d.expenses, d.pending).sortedByDescending { it.date }
    }

    suspend fun readFiltered(
        userId: String,
        start: String?,
        end: String?,
        categoryId: String?
    ): List<Expense>? = io {
        val d = store(userId).snapshot()
        if (!d.cachedAll) null
        else applyPending(d.expenses, d.pending)
            .filter { e ->
                (start == null || e.date >= start) &&
                        (end == null || e.date <= end) &&
                        (categoryId == null || e.categoryId == categoryId)
            }
            .sortedByDescending { it.date }
    }

    // ---------- copy of server split bill & group data ----------

    suspend fun cacheSplitBills(userId: String, bills: List<SplitBill>) = io {
        store(userId).update { d ->
            d.copy(splitBills = bills, cachedSplitBillsAll = true)
        }
    }

    suspend fun readSplitBills(userId: String): List<SplitBill>? = io {
        val d = store(userId).snapshot()
        if (!d.cachedSplitBillsAll && d.pendingSplitOps.none {
                it.type == OP_CREATE_BILL || it.type == OP_UPDATE_BILL || it.type == OP_DELETE_BILL || it.type == OP_SETTLE_BILL
            }
        ) {
            null
        } else {
            applyPendingSplitBills(d.splitBills, d.billBundles, d.pendingSplitOps).first
        }
    }

    suspend fun cacheBillBundle(
        userId: String,
        bill: SplitBill,
        members: List<SplitMember>,
        items: List<SplitItem>,
        allocations: List<SplitAllocation>
    ) = io {
        store(userId).update { d ->
            val updatedBills = d.splitBills.filterNot { it.splitBillId == bill.splitBillId } + bill
            val updatedBundles = d.billBundles + (bill.splitBillId to CachedBillBundle(bill, members, items, allocations))
            d.copy(splitBills = updatedBills, billBundles = updatedBundles)
        }
    }

    suspend fun readBillBundle(userId: String, billId: String): CachedBillBundle? = io {
        val d = store(userId).snapshot()
        val (_, mergedBundles) = applyPendingSplitBills(d.splitBills, d.billBundles, d.pendingSplitOps)
        mergedBundles[billId]
    }

    suspend fun cacheGroups(
        userId: String,
        groupsWithMembers: List<Pair<ParticipantGroup, List<GroupMember>>>,
        replaceAll: Boolean = false
    ) = io {
        store(userId).update { d ->
            // replaceAll = true throws away the old saved copy first (groups deleted elsewhere, temporary offline ones)
            val existing = if (replaceAll) mutableMapOf<String, CachedGroupBundle>() else d.groupBundles.toMutableMap()
            groupsWithMembers.forEach { (g, m) ->
                existing[g.groupId] = CachedGroupBundle(g, m)
            }
            d.copy(groupBundles = existing)
        }
    }

    suspend fun removeCachedGroup(userId: String, groupId: String) = io {
        store(userId).update { d -> d.copy(groupBundles = d.groupBundles - groupId) }
    }

    suspend fun cacheGroupMembers(userId: String, groupId: String, members: List<GroupMember>) = io {
        store(userId).update { d ->
            val current = d.groupBundles[groupId] ?: return@update d
            d.copy(groupBundles = d.groupBundles + (groupId to current.copy(members = members)))
        }
    }

    suspend fun readGroups(userId: String): List<ParticipantGroup>? = io {
        val d = store(userId).snapshot()
        val merged = applyPendingGroups(d.groupBundles, d.pendingSplitOps)
        merged.values.map { it.group }.takeIf { it.isNotEmpty() }
    }

    suspend fun readGroupMembers(userId: String, groupId: String): List<GroupMember>? = io {
        val d = store(userId).snapshot()
        val merged = applyPendingGroups(d.groupBundles, d.pendingSplitOps)
        merged[groupId]?.members
    }

    // ---------- expense changes made without internet ----------

    suspend fun queueAdd(expense: Expense) = io {
        val st = store(expense.userId.toString())
        st.update { d ->
            d.copy(
                pending = d.pending + PendingOp(
                    type = OP_ADD,
                    expense = expense,
                    localId = LOCAL_PREFIX + UUID.randomUUID().toString()
                )
            )
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    suspend fun queueUpdate(expense: Expense) = io {
        val st = store(expense.userId.toString())
        st.update { d ->
            if (expense.expenseId.startsWith(LOCAL_PREFIX)) {
                d.copy(pending = d.pending.map { op ->
                    if (op.type == OP_ADD && op.localId == expense.expenseId) {
                        op.copy(expense = expense.copy(expenseId = op.expense?.expenseId ?: ""))
                    } else op
                })
            } else {
                d.copy(
                    pending = d.pending.filterNot { it.type == OP_UPDATE && it.expense?.expenseId == expense.expenseId } +
                            PendingOp(type = OP_UPDATE, expense = expense)
                )
            }
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    suspend fun queueDelete(expense: Expense, splitBillId: String?) = io {
        val st = store(expense.userId.toString())
        val id = expense.expenseId
        st.update { d ->
            if (id.startsWith(LOCAL_PREFIX)) {
                d.copy(pending = d.pending.filterNot { it.type == OP_ADD && it.localId == id })
            } else {
                d.copy(
                    pending = d.pending.filterNot { it.type == OP_UPDATE && it.expense?.expenseId == id } +
                            PendingOp(
                                type = OP_DELETE,
                                expenseId = id,
                                splitBillId = splitBillId,
                                ownerUserId = expense.userId.toString()
                            )
                )
            }
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    // ---------- split bill & group changes made without internet ----------

    suspend fun queueCreateSplitBill(
        userId: String,
        bill: SplitBill,
        members: List<SplitMember>,
        items: List<SplitItem>,
        allocations: List<SplitAllocation>
    ): String = io {
        val localId = LOCAL_PREFIX + UUID.randomUUID().toString()
        val st = store(userId)
        st.update { d ->
            d.copy(
                pendingSplitOps = d.pendingSplitOps + SplitBillPendingOp(
                    type = OP_CREATE_BILL,
                    billId = localId,
                    localBillId = localId,
                    userId = userId,
                    bill = bill.copy(splitBillId = localId),
                    members = members.map { it.copy(splitBillId = localId) },
                    items = items.map { it.copy(splitBillId = localId) },
                    allocations = allocations
                )
            )
        }
        _pendingCount.value = totalPending(st.snapshot())
        localId
    }

    suspend fun queueUpdateSplitBill(
        userId: String,
        billId: String,
        bill: SplitBill,
        members: List<SplitMember>,
        items: List<SplitItem>,
        allocations: List<SplitAllocation>
    ) = io {
        val st = store(userId)
        st.update { d ->
            if (billId.startsWith(LOCAL_PREFIX)) {
                d.copy(
                    pendingSplitOps = d.pendingSplitOps.map { op ->
                        if (op.type == OP_CREATE_BILL && op.localBillId == billId) {
                            op.copy(
                                bill = bill.copy(splitBillId = billId),
                                members = members.map { it.copy(splitBillId = billId) },
                                items = items.map { it.copy(splitBillId = billId) },
                                allocations = allocations
                            )
                        } else op
                    }
                )
            } else {
                d.copy(
                    pendingSplitOps = d.pendingSplitOps.filterNot {
                        it.type == OP_UPDATE_BILL && it.billId == billId
                    } + SplitBillPendingOp(
                        type = OP_UPDATE_BILL,
                        billId = billId,
                        userId = userId,
                        bill = bill.copy(splitBillId = billId),
                        members = members.map { it.copy(splitBillId = billId) },
                        items = items.map { it.copy(splitBillId = billId) },
                        allocations = allocations
                    )
                )
            }
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    suspend fun queueDeleteSplitBill(userId: String, billId: String) = io {
        val st = store(userId)
        st.update { d ->
            if (billId.startsWith(LOCAL_PREFIX)) {
                d.copy(
                    pendingSplitOps = d.pendingSplitOps.filterNot {
                        (it.type == OP_CREATE_BILL && it.localBillId == billId) ||
                                (it.type == OP_UPDATE_BILL && it.billId == billId) ||
                                ((it.type == OP_SETTLE_MEMBER || it.type == OP_SETTLE_BILL) && it.billId == billId)
                    }
                )
            } else {
                d.copy(
                    pendingSplitOps = d.pendingSplitOps.filterNot {
                        it.type == OP_UPDATE_BILL && it.billId == billId
                    } + SplitBillPendingOp(
                        type = OP_DELETE_BILL,
                        billId = billId,
                        userId = userId
                    )
                )
            }
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    suspend fun queueSettleMember(userId: String, billId: String, memberId: String, paidAt: Long) = io {
        val st = store(userId)
        st.update { d ->
            d.copy(
                pendingSplitOps = d.pendingSplitOps + SplitBillPendingOp(
                    type = OP_SETTLE_MEMBER,
                    billId = billId,
                    memberId = memberId,
                    paidAt = paidAt.toString(),
                    userId = userId
                )
            )
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    suspend fun queueSettleBill(userId: String, billId: String, paidAt: Long = System.currentTimeMillis()) = io {
        val st = store(userId)
        st.update { d ->
            d.copy(
                pendingSplitOps = d.pendingSplitOps + SplitBillPendingOp(
                    type = OP_SETTLE_BILL,
                    billId = billId,
                    paidAt = paidAt.toString(),
                    userId = userId
                )
            )
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    suspend fun queueCreateGroup(userId: String, group: ParticipantGroup, members: List<GroupMember>) = io {
        val st = store(userId)
        st.update { d ->
            d.copy(
                pendingSplitOps = d.pendingSplitOps + SplitBillPendingOp(
                    type = OP_CREATE_GROUP,
                    billId = group.groupId,
                    userId = userId,
                    group = group,
                    groupMembers = members
                )
            )
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    suspend fun queueUpdateGroup(userId: String, group: ParticipantGroup, members: List<GroupMember>) = io {
        val st = store(userId)
        st.update { d ->
            d.copy(
                pendingSplitOps = d.pendingSplitOps.filterNot {
                    it.type == OP_UPDATE_GROUP && it.group?.groupId == group.groupId
                } + SplitBillPendingOp(
                    type = OP_UPDATE_GROUP,
                    billId = group.groupId,
                    userId = userId,
                    group = group,
                    groupMembers = members
                )
            )
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    suspend fun queueDeleteGroup(userId: String, groupId: String) = io {
        val st = store(userId)
        st.update { d ->
            d.copy(
                pendingSplitOps = d.pendingSplitOps.filterNot {
                    (it.type == OP_CREATE_GROUP || it.type == OP_UPDATE_GROUP) && it.group?.groupId == groupId
                } + SplitBillPendingOp(
                    type = OP_DELETE_GROUP,
                    billId = groupId,
                    userId = userId
                )
            )
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    // ---------- sending waiting changes ----------

    fun syncNow() {
        scope.launch {
            lastUserId()?.let { syncPending(it, notify = true) }
        }
    }

    suspend fun syncPending(userId: String, notify: Boolean = true) {
        if (!ready) return
        withContext(Dispatchers.IO) { doSync(userId, notify) }
    }

    private suspend fun doSync(userId: String, notify: Boolean) {
        syncLock.withLock {
            val st = store(userId)
            val snap = st.snapshot()
            if ((snap.pending.isEmpty() && snap.pendingSplitOps.isEmpty()) || !isOnlineNow()) return

            val expenseRepo = ExpenseRepository()
            val splitRepo = SplitBillRepository()
            var done = 0
            var dropped = 0
            val months = mutableSetOf<String>()
            var splitChanged = false
            // Maps temporary offline bill ids ("local-...") to real server bill ids once created
            val billIdRemap = mutableMapOf<String, String>()

            for (op in st.snapshot().pending) {
                val result = runExpenseOp(expenseRepo, op, st, months)
                if (result.isSuccess) {
                    st.update { d -> d.copy(pending = d.pending.filterNot { it.opId == op.opId }) }
                    done++
                } else if (isNetworkError(result.exceptionOrNull())) {
                    markReachable(false)
                    break
                } else if (op.attempts >= 2) {
                    Log.w(TAG, "giving up on ${op.type}", result.exceptionOrNull())
                    st.update { d -> d.copy(pending = d.pending.filterNot { it.opId == op.opId }) }
                    dropped++
                } else {
                    st.update { d ->
                        d.copy(pending = d.pending.map { if (it.opId == op.opId) it.copy(attempts = it.attempts + 1) else it })
                    }
                }
            }

            if (isOnlineNow()) {
                for (op in st.snapshot().pendingSplitOps) {
                    val result = runSplitOp(splitRepo, expenseRepo, userId, op, billIdRemap)
                    if (result.isSuccess) {
                        st.update { d ->
                            d.copy(pendingSplitOps = d.pendingSplitOps.filterNot { it.opId == op.opId })
                        }
                        done++
                        splitChanged = true
                    } else if (isNetworkError(result.exceptionOrNull())) {
                        markReachable(false)
                        break
                    } else if (op.attempts >= 2) {
                        Log.w(TAG, "giving up on split op ${op.type}", result.exceptionOrNull())
                        st.update { d ->
                            d.copy(pendingSplitOps = d.pendingSplitOps.filterNot { it.opId == op.opId })
                        }
                        dropped++
                    } else {
                        st.update { d ->
                            d.copy(pendingSplitOps = d.pendingSplitOps.map {
                                if (it.opId == op.opId) it.copy(attempts = it.attempts + 1) else it
                            })
                        }
                    }
                }
            }

            if (done > 0) markReachable(true)

            if (done > 0 && months.isNotEmpty()) {
                for (m in months) {
                    expenseRepo.getExpensesByMonth(userId, m).onSuccess { list ->
                        val ids = list.map { it.expenseId }.toSet()
                        st.update { d ->
                            d.copy(
                                expenses = d.expenses.filterNot { it.date.startsWith(m) || it.expenseId in ids } + list,
                                cachedMonths = d.cachedMonths + m
                            )
                        }
                    }
                }
            }

            if (splitChanged) {
                splitRepo.getSplitBillsForUser(userId).onSuccess { bills ->
                    st.update { d -> d.copy(splitBills = bills, cachedSplitBillsAll = true) }
                }
            }

            _pendingCount.value = totalPending(st.snapshot())
            if (done > 0 || dropped > 0) {
                _message.value = buildString {
                    if (done > 0) append("Synced $done change(s) from when you were offline.")
                    if (dropped > 0) append(" $dropped change(s) could not be saved.")
                }.trim()
                if (notify) _synced.tryEmit(Unit)
            }
        }
    }

    private suspend fun runExpenseOp(
        repo: ExpenseRepository,
        op: PendingOp,
        st: OfflineStore,
        months: MutableSet<String>
    ): Result<Unit> {
        return when (op.type) {
            OP_ADD -> {
                val e = op.expense ?: return Result.success(Unit)
                val r = repo.addExpense(e).map { }
                if (r.isSuccess) months += e.date.take(7)
                r
            }
            OP_UPDATE -> {
                val e = op.expense ?: return Result.success(Unit)
                val old = st.snapshot().expenses.firstOrNull { it.expenseId == e.expenseId }
                val r = repo.updateExpense(e).map { }
                if (r.isSuccess) {
                    months += e.date.take(7)
                    old?.let { months += it.date.take(7) }
                }
                r
            }
            OP_DELETE -> {
                val id = op.expenseId ?: return Result.success(Unit)
                val splitId = op.splitBillId
                if (splitId != null) {
                    val cleared = repo.clearSplitBillReference(splitId)
                    if (cleared.isFailure) {
                        return Result.failure(cleared.exceptionOrNull() ?: Exception("Could not clear split bill reference"))
                    }
                }
                val r = repo.deleteExpense(id, op.ownerUserId).map { }
                if (r.isSuccess) {
                    st.update { d -> d.copy(expenses = d.expenses.filterNot { it.expenseId == id }) }
                }
                r
            }
            else -> Result.success(Unit)
        }
    }

    private suspend fun runSplitOp(
        splitRepo: SplitBillRepository,
        expenseRepo: ExpenseRepository,
        userId: String,
        op: SplitBillPendingOp,
        billIdRemap: MutableMap<String, String>
    ): Result<Unit> {
        fun resolveId(rawId: String?): String? = rawId?.let { billIdRemap[it] ?: it }

        return when (op.type) {
            OP_CREATE_BILL -> {
                val bill = op.bill ?: return Result.success(Unit)
                val localId = op.localBillId ?: bill.splitBillId
                val freshBill = bill.copy(splitBillId = UUID.randomUUID().toString())
                val data = SplitBillRepository.SplitBillData(
                    bill = freshBill,
                    members = op.members.map { it.copy(splitBillId = freshBill.splitBillId) },
                    items = op.items.map { it.copy(splitBillId = freshBill.splitBillId) },
                    allocations = op.allocations
                )
                splitRepo.createCompleteSplitBill(data).map { serverId ->
                    billIdRemap[localId] = serverId
                    val myMemberId = data.members.firstOrNull { it.isMe }?.splitMemberId
                    val myShare = data.allocations
                        .filter { it.splitMemberId == myMemberId }
                        .sumOf { it.shareAmount }
                    if (myMemberId != null && myShare > 0) {
                        expenseRepo.addSplitBillExpense(
                            userId = freshBill.userId,
                            billId = serverId,
                            title = freshBill.title,
                            date = freshBill.billDate,
                            amount = myShare
                        )
                    }
                }
            }
            OP_UPDATE_BILL -> {
                val bill = op.bill ?: return Result.success(Unit)
                val targetId = resolveId(op.billId ?: bill.splitBillId) ?: return Result.success(Unit)
                val updatedBill = bill.copy(splitBillId = targetId)
                val data = SplitBillRepository.SplitBillData(
                    bill = updatedBill,
                    members = op.members.map { it.copy(splitBillId = targetId) },
                    items = op.items.map { it.copy(splitBillId = targetId) },
                    allocations = op.allocations
                )
                splitRepo.updateCompleteSplitBill(targetId, data).map {
                    val myMemberId = data.members.firstOrNull { it.isMe }?.splitMemberId
                    val myShare = data.allocations
                        .filter { it.splitMemberId == myMemberId }
                        .sumOf { it.shareAmount }
                    if (myMemberId != null) {
                        expenseRepo.updateSplitBillExpense(
                            billId = targetId,
                            userId = updatedBill.userId,
                            title = updatedBill.title,
                            amount = myShare
                        )
                    }
                }
            }
            OP_DELETE_BILL -> {
                val targetId = resolveId(op.billId) ?: return Result.success(Unit)
                expenseRepo.clearSplitBillReference(targetId)
                splitRepo.deleteSplitBill(targetId).map { }
            }
            OP_SETTLE_MEMBER -> {
                val targetId = resolveId(op.billId) ?: return Result.success(Unit)
                val memberId = op.memberId ?: return Result.success(Unit)
                val paidAt = op.paidAt?.toLongOrNull() ?: System.currentTimeMillis()
                runCatching {
                    val unpaid = splitRepo.getAllocations(targetId).getOrThrow()
                        .filter { it.splitMemberId == memberId && !it.isPaid }
                    unpaid.forEach { splitRepo.markAsPaid(it.splitAllocationId, paidAt).getOrThrow() }
                    val bill = splitRepo.getSplitBill(targetId).getOrNull()
                    val member = splitRepo.getMembers(targetId).getOrNull()?.find { it.splitMemberId == memberId }
                    val share = unpaid.sumOf { it.shareAmount }
                    if (bill != null && member?.userId == userId && bill.userId != userId && share > 0) {
                        expenseRepo.addSplitBillExpense(
                            userId = userId,
                            billId = targetId,
                            title = bill.title,
                            date = java.time.LocalDate.now().toString(),
                            amount = share
                        )
                    }
                }
            }
            OP_SETTLE_BILL -> {
                val targetId = resolveId(op.billId) ?: return Result.success(Unit)
                val paidAt = op.paidAt?.toLongOrNull() ?: System.currentTimeMillis()
                runCatching {
                    splitRepo.getAllocations(targetId).getOrThrow()
                        .filter { !it.isPaid }
                        .forEach { splitRepo.markAsPaid(it.splitAllocationId, paidAt).getOrThrow() }
                    splitRepo.updateStatus(targetId, "SETTLED").getOrThrow()
                }
            }
            OP_CREATE_GROUP -> {
                val g = op.group ?: return Result.success(Unit)
                splitRepo.createGroupWithMembers(g, op.groupMembers).map { }
            }
            OP_UPDATE_GROUP -> {
                val g = op.group ?: return Result.success(Unit)
                splitRepo.updateGroupWithMembers(g, op.groupMembers).map { }
            }
            OP_DELETE_GROUP -> {
                val groupId = op.billId ?: return Result.success(Unit)
                splitRepo.deleteGroup(groupId).map { }
            }
            else -> Result.success(Unit)
        }
    }
}