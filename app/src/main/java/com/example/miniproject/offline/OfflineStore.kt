package com.example.miniproject.offline

import android.util.Log
import com.example.miniproject.data.Category
import com.example.miniproject.data.Budget
import com.example.miniproject.data.Expense
import com.example.miniproject.data.FinancialReport
import com.example.miniproject.data.Income
import com.example.miniproject.data.IncomeCategory
import com.example.miniproject.data.RecurringIncome
import com.example.miniproject.data.GroupMember
import com.example.miniproject.data.ParticipantGroup
import com.example.miniproject.data.Profile
import com.example.miniproject.data.SplitAllocation
import com.example.miniproject.data.SplitBill
import com.example.miniproject.data.SplitItem
import com.example.miniproject.data.SplitMember
import com.example.miniproject.data.SavingGoal
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

internal val offlineJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = true
}

/** A change made without internet that still has to be sent to the server. */
@Serializable
data class PendingOp(
    val opId: String = UUID.randomUUID().toString(),
    val type: String,                    // ADD, UPDATE or DELETE
    val expense: Expense? = null,        // ADD / UPDATE: what to send
    val income: Income? = null,          // ADD / UPDATE: what to send
    val incomeCategory: IncomeCategory? = null,
    val recurringIncome: RecurringIncome? = null,
    val localId: String? = null,         // ADD: the temporary id shown in the app
    val expenseId: String? = null,       // DELETE: which expense
    val incomeId: String? = null,         // DELETE: which income
    val splitBillId: String? = null,     // DELETE of an expense that came from a split bill
    val ownerUserId: String? = null,
    val attempts: Int = 0
)

@Serializable
data class CachedBillBundle(
    val bill: SplitBill,
    val members: List<SplitMember> = emptyList(),
    val items: List<SplitItem> = emptyList(),
    val allocations: List<SplitAllocation> = emptyList()
)

@Serializable
data class CachedGroupBundle(
    val group: ParticipantGroup,
    val members: List<GroupMember> = emptyList()
)

@Serializable
data class CachedSavingGroup(
    val id: String,
    val name: String,
    val ownerId: String,
    val target: Double,
    val startDate: String,
    val deadline: String,
    val saved: Double = 0.0,
)

@Serializable
data class SplitBillPendingOp(
    val opId: String = UUID.randomUUID().toString(),
    val type: String, // CREATE_BILL, UPDATE_BILL, DELETE_BILL, SETTLE_MEMBER, SETTLE_BILL, CREATE_GROUP, UPDATE_GROUP, DELETE_GROUP
    val billId: String? = null,
    val localBillId: String? = null,
    val memberId: String? = null,
    val paidAt: String? = null,
    val userId: String? = null,
    val bill: SplitBill? = null,
    val members: List<SplitMember> = emptyList(),
    val items: List<SplitItem> = emptyList(),
    val allocations: List<SplitAllocation> = emptyList(),
    val group: ParticipantGroup? = null,
    val groupMembers: List<GroupMember> = emptyList(),
    val attempts: Int = 0
)

/** Everything kept on the phone for one user. */
@Serializable
data class OfflineData(
    val profile: Profile? = null,
    val expenses: List<Expense> = emptyList(),          // a copy of what the server had (server truth)
    val incomes: List<Income> = emptyList(),            // a copy of what the server had (server truth)
    val incomeCategories: List<IncomeCategory> = emptyList(),
    val recurringIncomes: List<RecurringIncome> = emptyList(),
    val cachedMonths: Set<String> = emptySet(),         // months (yyyy-MM) that are complete in the copy
    val cachedAll: Boolean = false,                     // true once every expense has been downloaded
    val cachedIncomeAll: Boolean = false,
    val categories: List<Category> = emptyList(),
    val budgets: List<Budget> = emptyList(),
    val cachedBudgets: Boolean = false,
    val pendingBudgets: List<Budget> = emptyList(),
    val savingGoals: List<SavingGoal> = emptyList(),
    val cachedSavingGoals: Boolean = false,
    val pendingSavingGoals: List<SavingGoal> = emptyList(),
    val financialReports: List<FinancialReport> = emptyList(),
    val cachedFinancialReports: Boolean = false,
    val pendingFinancialReports: List<FinancialReport> = emptyList(),
    val pending: List<PendingOp> = emptyList(),          // changes waiting to be sent
    val splitBills: List<SplitBill> = emptyList(),      // server copy of split bills
    val cachedSplitBillsAll: Boolean = false,
    val billBundles: Map<String, CachedBillBundle> = emptyMap(),
    val groupBundles: Map<String, CachedGroupBundle> = emptyMap(),
    val localSavingGroups: List<CachedSavingGroup> = emptyList(),
    val pendingSplitOps: List<SplitBillPendingOp> = emptyList()
)

/** The server copy with the waiting expense changes applied on top (what the user should see). */
internal fun applyPending(list: List<Expense>, pending: List<PendingOp>): List<Expense> {
    var out = list
    for (op in pending) {
        when (op.type) {
            OfflineSync.OP_ADD -> op.expense?.let { e ->
                out = out + e.copy(expenseId = op.localId ?: e.expenseId)
            }
            OfflineSync.OP_UPDATE -> op.expense?.let { e ->
                out = out.map { if (it.expenseId == e.expenseId) e else it }
            }
            OfflineSync.OP_DELETE -> out = out.filterNot { it.expenseId == op.expenseId }
        }
    }
    return out
}

internal fun applyPendingIncome(list: List<Income>, pending: List<PendingOp>): List<Income> {
    var out = list
    for (op in pending) {
        when (op.type) {
            OfflineSync.OP_ADD -> op.income?.let { income ->
                out = out + income.copy(incomeId = op.localId ?: income.incomeId)
            }
            OfflineSync.OP_UPDATE -> op.income?.let { income ->
                out = out.map { if (it.incomeId == income.incomeId) income else it }
            }
            OfflineSync.OP_DELETE -> out = out.filterNot { it.incomeId == op.incomeId }
        }
    }
    return out
}

/** Applies pending split-bill mutations onto cached bills so the UI reflects offline actions immediately. */
internal fun applyPendingSplitBills(
    bills: List<SplitBill>,
    bundles: Map<String, CachedBillBundle>,
    ops: List<SplitBillPendingOp>
): Pair<List<SplitBill>, Map<String, CachedBillBundle>> {
    var outBills = bills
    val outBundles = bundles.toMutableMap()

    for (op in ops) {
        when (op.type) {
            OfflineSync.OP_CREATE_BILL -> {
                val b = op.bill ?: continue
                val id = op.localBillId ?: b.splitBillId
                val billCopy = b.copy(splitBillId = id)
                outBills = outBills.filterNot { it.splitBillId == id } + billCopy
                outBundles[id] = CachedBillBundle(
                    bill = billCopy,
                    members = op.members.map { it.copy(splitBillId = id) },
                    items = op.items.map { it.copy(splitBillId = id) },
                    allocations = op.allocations
                )
            }
            OfflineSync.OP_UPDATE_BILL -> {
                val b = op.bill ?: continue
                val id = op.billId ?: b.splitBillId
                val billCopy = b.copy(splitBillId = id)
                outBills = outBills.map { if (it.splitBillId == id) billCopy else it }
                val existing = outBundles[id]
                outBundles[id] = CachedBillBundle(
                    bill = billCopy,
                    members = op.members.ifEmpty { existing?.members.orEmpty() }.map { it.copy(splitBillId = id) },
                    items = op.items.ifEmpty { existing?.items.orEmpty() }.map { it.copy(splitBillId = id) },
                    allocations = op.allocations.ifEmpty { existing?.allocations.orEmpty() }
                )
            }
            OfflineSync.OP_DELETE_BILL -> {
                val id = op.billId ?: continue
                outBills = outBills.filterNot { it.splitBillId == id }
                outBundles.remove(id)
            }
            OfflineSync.OP_SETTLE_MEMBER -> {
                val id = op.billId ?: continue
                val memberId = op.memberId ?: continue
                val paidAt = op.paidAt
                outBundles[id]?.let { bundle ->
                    val updatedAllocs = bundle.allocations.map { alloc ->
                        if (alloc.splitMemberId == memberId && !alloc.isPaid) {
                            alloc.copy(isPaid = true, paidAt = paidAt)
                        } else alloc
                    }
                    val allPaid = updatedAllocs.isNotEmpty() && updatedAllocs.all { it.isPaid }
                    val updatedBill = if (allPaid) bundle.bill.copy(status = "SETTLED") else bundle.bill
                    outBundles[id] = bundle.copy(bill = updatedBill, allocations = updatedAllocs)
                    if (allPaid) {
                        outBills = outBills.map { if (it.splitBillId == id) updatedBill else it }
                    }
                }
            }
            OfflineSync.OP_SETTLE_BILL -> {
                val id = op.billId ?: continue
                val paidAt = op.paidAt ?: System.currentTimeMillis()
                outBills = outBills.map { if (it.splitBillId == id) it.copy(status = "SETTLED") else it }
                outBundles[id]?.let { bundle ->
                    outBundles[id] = bundle.copy(
                        bill = bundle.bill.copy(status = "SETTLED"),
                        allocations = bundle.allocations.map { if (!it.isPaid) it.copy(isPaid = true, paidAt = paidAt.toString()) else it }
                    )
                }
            }
        }
    }
    return outBills to outBundles
}

internal fun applyPendingGroups(
    bundles: Map<String, CachedGroupBundle>,
    ops: List<SplitBillPendingOp>
): Map<String, CachedGroupBundle> {
    val out = bundles.toMutableMap()
    for (op in ops) {
        when (op.type) {
            OfflineSync.OP_CREATE_GROUP, OfflineSync.OP_UPDATE_GROUP -> {
                val g = op.group ?: continue
                out[g.groupId] = CachedGroupBundle(group = g, members = op.groupMembers)
            }
            OfflineSync.OP_DELETE_GROUP -> {
                op.billId?.let { out.remove(it) } // billId field stores groupId for DELETE_GROUP
            }
        }
    }
    return out
}

/** A small JSON file in the app's private folder, one per user. */
class OfflineStore(private val dir: File, userId: String) {
    private val safe = userId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "user" }
    private val file = File(dir, "offline_$safe.json")
    private var data: OfflineData = read()

    private fun read(): OfflineData = try {
        if (file.exists()) offlineJson.decodeFromString(OfflineData.serializer(), file.readText())
        else OfflineData()
    } catch (e: Exception) {
        Log.w("OfflineStore", "could not read the saved data", e)
        OfflineData()
    }

    @Synchronized
    fun snapshot(): OfflineData = data

    @Synchronized
    fun update(block: (OfflineData) -> OfflineData) {
        data = block(data)
        write()
    }

    private fun write() {
        try {
            val tmp = File(dir, "offline_$safe.tmp")
            tmp.writeText(offlineJson.encodeToString(OfflineData.serializer(), data))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        } catch (e: Exception) {
            Log.w("OfflineStore", "could not save the data", e)
        }
    }
}
