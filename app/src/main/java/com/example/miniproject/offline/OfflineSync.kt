package com.example.miniproject.offline

import android.content.Context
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
import com.example.miniproject.data.SavingGoal
import com.example.miniproject.data.SplitAllocation
import com.example.miniproject.data.SplitBill
import com.example.miniproject.data.SplitItem
import com.example.miniproject.data.SplitMember
import com.example.miniproject.repository.ExpenseRepository
import com.example.miniproject.repository.IncomeRepository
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
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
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
    const val OP_ADD_INCOME_CATEGORY = "ADD_INCOME_CATEGORY"
    const val OP_ADD_RECURRING_INCOME = "ADD_RECURRING_INCOME"
    const val OP_STOP_RECURRING_INCOME = "STOP_RECURRING_INCOME"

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

    private fun totalPending(d: OfflineData): Int =
        d.pending.size +
            d.pendingSplitOps.size +
            d.pendingBudgets.size +
            d.pendingSavingGoals.size +
            d.pendingFinancialReports.size +
            d.localSavingGroups.size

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

    private const val OFFLINE_AUTH_KEY = "monee_offline_auth_key"

    fun saveOfflineLogin(userId: String, email: String, password: String) {
        val encrypted = encryptOfflineAuth(listOf(userId, email.trim().lowercase(), password).joinToString("\u0000"))
        appContext?.getSharedPreferences("offline_sync", Context.MODE_PRIVATE)
            ?.edit()?.putString("offline_auth_blob", encrypted)?.apply()
    }

    fun verifyOfflineLogin(email: String, password: String): Boolean {
        val blob = appContext?.getSharedPreferences("offline_sync", Context.MODE_PRIVATE)
            ?.getString("offline_auth_blob", null) ?: return false
        val fields = decryptOfflineAuth(blob)?.split("\u0000", limit = 3) ?: return false
        return fields.size == 3 && fields[1] == email.trim().lowercase() && fields[2] == password
    }

    fun offlineUserId(): String? {
        val blob = appContext?.getSharedPreferences("offline_sync", Context.MODE_PRIVATE)
            ?.getString("offline_auth_blob", null) ?: return null
        return decryptOfflineAuth(blob)?.substringBefore('\u0000')
    }

    fun hasOfflineLogin(): Boolean = offlineUserId() != null

    fun clearOfflineLogin() {
        appContext?.getSharedPreferences("offline_sync", Context.MODE_PRIVATE)
            ?.edit()?.remove("offline_auth_blob")?.apply()
    }

    private fun offlineAuthKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(OFFLINE_AUTH_KEY, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(OFFLINE_AUTH_KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return generator.generateKey()
    }

    private fun encryptOfflineAuth(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, offlineAuthKey())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }

    private fun decryptOfflineAuth(value: String): String? = runCatching {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, offlineAuthKey(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
    }.getOrNull()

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

    suspend fun cacheAllIncome(userId: String, list: List<Income>) = io {
        store(userId).update { d -> d.copy(incomes = list, cachedIncomeAll = true) }
    }

    // ---------- budget, savings and report copies ----------

    suspend fun cacheBudgets(userId: String, list: List<Budget>) = io {
        store(userId).update { d -> d.copy(budgets = list, cachedBudgets = true) }
    }

    suspend fun readBudgets(userId: String): List<Budget>? = io {
        store(userId).snapshot().takeIf { it.cachedBudgets }?.budgets
    }

    suspend fun saveLocalBudget(userId: String, budget: Budget) = io {
        store(userId).update { d ->
            d.copy(
                budgets = d.budgets.filterNot { it.budgetId == budget.budgetId } + budget,
                cachedBudgets = true,
                pendingBudgets = d.pendingBudgets.filterNot { it.budgetId == budget.budgetId } + budget,
            )
        }
    }

    suspend fun readPendingBudgets(userId: String): List<Budget> = io {
        store(userId).snapshot().pendingBudgets
    }

    suspend fun clearPendingBudget(userId: String, budgetId: String) = io {
        store(userId).update { d -> d.copy(pendingBudgets = d.pendingBudgets.filterNot { it.budgetId == budgetId }) }
    }

    suspend fun removeLocalBudget(userId: String, budgetId: String) = io {
        store(userId).update { d ->
            d.copy(budgets = d.budgets.filterNot { it.budgetId == budgetId }, cachedBudgets = true)
        }
    }

    suspend fun cacheSavingGoals(userId: String, list: List<SavingGoal>) = io {
        store(userId).update { d -> d.copy(savingGoals = list, cachedSavingGoals = true) }
    }

    suspend fun readSavingGoals(userId: String): List<SavingGoal>? = io {
        store(userId).snapshot().takeIf { it.cachedSavingGoals }?.savingGoals
    }

    suspend fun saveLocalSavingGoal(userId: String, goal: SavingGoal) = io {
        store(userId).update { d ->
            d.copy(
                savingGoals = d.savingGoals.filterNot { it.goalId == goal.goalId } + goal,
                cachedSavingGoals = true,
                pendingSavingGoals = d.pendingSavingGoals.filterNot { it.goalId == goal.goalId } + goal,
            )
        }
    }

    suspend fun readPendingSavingGoals(userId: String): List<SavingGoal> = io {
        store(userId).snapshot().pendingSavingGoals
    }

    suspend fun clearPendingSavingGoal(userId: String, goalId: String) = io {
        store(userId).update { d -> d.copy(pendingSavingGoals = d.pendingSavingGoals.filterNot { it.goalId == goalId }) }
    }

    suspend fun removeLocalSavingGoal(userId: String, goalId: String) = io {
        store(userId).update { d ->
            d.copy(savingGoals = d.savingGoals.filterNot { it.goalId == goalId }, cachedSavingGoals = true)
        }
    }

    suspend fun cacheFinancialReports(userId: String, list: List<FinancialReport>) = io {
        store(userId).update { d -> d.copy(financialReports = list, cachedFinancialReports = true) }
    }

    suspend fun readFinancialReports(userId: String): List<FinancialReport>? = io {
        store(userId).snapshot().takeIf { it.cachedFinancialReports }?.financialReports
    }

    suspend fun saveLocalFinancialReport(userId: String, report: FinancialReport) = io {
        store(userId).update { d ->
            d.copy(
                financialReports = d.financialReports.filterNot { it.reportId == report.reportId } + report,
                cachedFinancialReports = true,
                pendingFinancialReports = d.pendingFinancialReports.filterNot { it.reportId == report.reportId } + report,
            )
        }
    }

    suspend fun readPendingFinancialReports(userId: String): List<FinancialReport> = io {
        store(userId).snapshot().pendingFinancialReports
    }

    suspend fun clearPendingFinancialReport(userId: String, reportId: String) = io {
        store(userId).update { d -> d.copy(pendingFinancialReports = d.pendingFinancialReports.filterNot { it.reportId == reportId }) }
    }

    suspend fun cacheIncomeCategories(userId: String, list: List<IncomeCategory>) = io {
        store(userId).update { d -> d.copy(incomeCategories = list) }
    }

    suspend fun readIncomeCategories(userId: String): List<IncomeCategory>? = io {
        store(userId).snapshot().incomeCategories.takeIf { it.isNotEmpty() }
    }

    suspend fun cacheRecurringIncomes(userId: String, list: List<RecurringIncome>) = io {
        store(userId).update { d -> d.copy(recurringIncomes = list) }
    }

    suspend fun readRecurringIncomes(userId: String): List<RecurringIncome> = io {
        val d = store(userId).snapshot()
        d.recurringIncomes.filter { it.isActive } + d.pending.filter { it.type == OP_ADD_RECURRING_INCOME }
            .mapNotNull { it.recurringIncome }
            .filterNot { local -> d.recurringIncomes.any { it.recurringIncomeId == local.recurringIncomeId } }
            .filter { it.isActive }
    }

    suspend fun queueIncomeCategory(category: IncomeCategory): IncomeCategory = io {
        val local = category.copy(incomeCategoryId = LOCAL_PREFIX + UUID.randomUUID().toString())
        val st = store(category.userId ?: "guest")
        st.update { d ->
            d.copy(
                incomeCategories = d.incomeCategories + local,
                pending = d.pending + PendingOp(type = OP_ADD_INCOME_CATEGORY, incomeCategory = local, localId = local.incomeCategoryId)
            )
        }
        _pendingCount.value = totalPending(st.snapshot())
        local
    }

    suspend fun queueRecurringIncome(recurring: RecurringIncome): RecurringIncome = io {
        val local = recurring.copy(recurringIncomeId = LOCAL_PREFIX + UUID.randomUUID().toString())
        val st = store(recurring.userId)
        st.update { d ->
            d.copy(
                recurringIncomes = d.recurringIncomes + local,
                pending = d.pending + PendingOp(type = OP_ADD_RECURRING_INCOME, recurringIncome = local, localId = local.recurringIncomeId)
            )
        }
        _pendingCount.value = totalPending(st.snapshot())
        local
    }

    suspend fun queueStopRecurringIncome(recurring: RecurringIncome) = io {
        val st = store(recurring.userId)
        st.update { d ->
            d.copy(
                recurringIncomes = d.recurringIncomes.map { if (it.recurringIncomeId == recurring.recurringIncomeId) it.copy(isActive = false) else it },
                pending = d.pending + PendingOp(type = OP_STOP_RECURRING_INCOME, recurringIncome = recurring.copy(isActive = false), localId = recurring.recurringIncomeId)
            )
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    suspend fun cacheProfile(profile: Profile) = io {
        if (!ready) return@io
        rememberUser(profile.id)
        store(profile.id).update { d -> d.copy(profile = profile) }
    }

    suspend fun readProfile(userId: String): Profile? = io {
        store(userId).snapshot().profile
    }

    /** Saves an avatar in the app-private folder so it remains available offline. */
    suspend fun cacheAvatar(userId: String, bytes: ByteArray, extension: String): String = io {
        val safeExtension = extension.lowercase().replace("[^a-z0-9]".toRegex(), "").ifBlank { "jpg" }
        val avatarDir = java.io.File(appContext!!.filesDir, "offline_avatars").apply { mkdirs() }
        val file = java.io.File(avatarDir, "${userId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }}.$safeExtension")
        file.writeBytes(bytes)
        file.absolutePath
    }

    suspend fun readAvatarPath(userId: String): String? = io {
        val dir = java.io.File(appContext!!.filesDir, "offline_avatars")
        dir.listFiles()?.firstOrNull { it.nameWithoutExtension == userId.filter { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' } && it.length() > 0 }?.absolutePath
    }

    suspend fun readIncome(userId: String): List<Income>? = io {
        val d = store(userId).snapshot()
        if (!d.cachedIncomeAll && d.pending.none { it.income != null || it.incomeId != null }) null
        else applyPendingIncome(d.incomes, d.pending)
            .sortedWith(compareByDescending<Income> { it.incomeDate }.thenByDescending { it.createdAt })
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

    suspend fun cacheLocalSavingGroup(userId: String, group: CachedSavingGroup) = io {
        store(userId).update { d ->
            d.copy(localSavingGroups = d.localSavingGroups.filterNot { it.id == group.id } + group)
        }
    }

    suspend fun readLocalSavingGroups(userId: String): List<CachedSavingGroup> = io {
        store(userId).snapshot().localSavingGroups
    }

    suspend fun removeLocalSavingGroup(userId: String, groupId: String) = io {
        store(userId).update { d ->
            d.copy(localSavingGroups = d.localSavingGroups.filterNot { it.id == groupId })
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

    // ---------- income changes made without internet ----------

    suspend fun queueIncomeAdd(income: Income): Income = io {
        val st = store(income.userId)
        val localId = LOCAL_PREFIX + UUID.randomUUID().toString()
        st.update { d ->
            d.copy(
                pending = d.pending + PendingOp(
                    type = OP_ADD,
                    income = income,
                    localId = localId
                )
            )
        }
        _pendingCount.value = totalPending(st.snapshot())
        income.copy(incomeId = localId)
    }

    suspend fun queueIncomeUpdate(income: Income) = io {
        val st = store(income.userId)
        st.update { d ->
            if (income.incomeId.startsWith(LOCAL_PREFIX)) {
                d.copy(pending = d.pending.map { op ->
                    if (op.type == OP_ADD && op.localId == income.incomeId) {
                        op.copy(income = income.copy(incomeId = op.income?.incomeId ?: ""))
                    } else op
                })
            } else {
                d.copy(
                    pending = d.pending.filterNot { it.type == OP_UPDATE && it.income?.incomeId == income.incomeId } +
                            PendingOp(type = OP_UPDATE, income = income)
                )
            }
        }
        _pendingCount.value = totalPending(st.snapshot())
    }

    suspend fun queueIncomeDelete(income: Income) = io {
        val st = store(income.userId)
        val id = income.incomeId
        st.update { d ->
            if (id.startsWith(LOCAL_PREFIX)) {
                d.copy(pending = d.pending.filterNot { it.type == OP_ADD && it.localId == id })
            } else {
                d.copy(
                    pending = d.pending.filterNot { it.type == OP_UPDATE && it.income?.incomeId == id } +
                            PendingOp(type = OP_DELETE, incomeId = id, ownerUserId = income.userId)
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
            val incomeRepo = IncomeRepository()
            val splitRepo = SplitBillRepository()
            var done = 0
            var dropped = 0
            val months = mutableSetOf<String>()
            var splitChanged = false
            var incomeChanged = false
            // Maps temporary offline bill ids ("local-...") to real server bill ids once created
            val billIdRemap = mutableMapOf<String, String>()

            for (op in st.snapshot().pending) {
                val result = if (op.type == OP_ADD_INCOME_CATEGORY || op.type == OP_ADD_RECURRING_INCOME || op.type == OP_STOP_RECURRING_INCOME) {
                    incomeChanged = true
                    runIncomeCatalogOp(incomeRepo, op, st, userId)
                } else if (op.income != null || op.incomeId != null) {
                    incomeChanged = true
                    runIncomeOp(incomeRepo, op, st)
                } else runExpenseOp(expenseRepo, op, st, months)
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

            if (incomeChanged && isOnlineNow()) {
                incomeRepo.getIncome(userId).onSuccess { list ->
                    st.update { d -> d.copy(incomes = list, cachedIncomeAll = true) }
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

    private suspend fun runIncomeOp(
        repo: IncomeRepository,
        op: PendingOp,
        st: OfflineStore
    ): Result<Unit> {
        return when (op.type) {
            OP_ADD -> {
                val income = op.income ?: return Result.success(Unit)
                repo.addIncome(income).map { }
            }
            OP_UPDATE -> {
                val income = op.income ?: return Result.success(Unit)
                repo.updateIncome(income).map { }
            }
            OP_DELETE -> {
                val id = op.incomeId ?: return Result.success(Unit)
                val result = repo.deleteIncome(id, op.ownerUserId.orEmpty())
                if (result.isSuccess) {
                    st.update { d -> d.copy(incomes = d.incomes.filterNot { it.incomeId == id }) }
                }
                result
            }
            else -> Result.success(Unit)
        }
    }

    private suspend fun runIncomeCatalogOp(
        repo: IncomeRepository,
        op: PendingOp,
        st: OfflineStore,
        userId: String
    ): Result<Unit> {
        return when (op.type) {
            OP_ADD_INCOME_CATEGORY -> {
                val local = op.incomeCategory ?: return Result.success(Unit)
                repo.addIncomeCategory(userId, local.name, local.icon.orEmpty()).map { saved ->
                    st.update { d ->
                        val categories = d.incomeCategories.map { if (it.incomeCategoryId == local.incomeCategoryId) saved else it }
                        val pending = d.pending.map { pendingOp ->
                            pendingOp.copy(
                                income = pendingOp.income?.let { income ->
                                    if (income.categoryId == local.incomeCategoryId) income.copy(categoryId = saved.incomeCategoryId) else income
                                },
                                recurringIncome = pendingOp.recurringIncome?.let { recurring ->
                                    if (recurring.categoryId == local.incomeCategoryId) recurring.copy(categoryId = saved.incomeCategoryId) else recurring
                                }
                            )
                        }
                        d.copy(incomeCategories = categories, pending = pending)
                    }
                }
            }
            OP_ADD_RECURRING_INCOME -> {
                val local = op.recurringIncome ?: return Result.success(Unit)
                repo.addRecurringIncome(userId, local.categoryId, local.amount, local.startDate, local.frequency).map { saved ->
                    st.update { d ->
                        val recurring = d.recurringIncomes.map { if (it.recurringIncomeId == local.recurringIncomeId) saved else it }
                        val pending = d.pending.map { pendingOp ->
                            pendingOp.copy(
                                income = pendingOp.income?.let { income ->
                                    if (income.recurringIncomeId == local.recurringIncomeId) income.copy(recurringIncomeId = saved.recurringIncomeId) else income
                                }
                            )
                        }
                        d.copy(recurringIncomes = recurring, pending = pending)
                    }
                }
            }
            OP_STOP_RECURRING_INCOME -> {
                val recurring = op.recurringIncome ?: return Result.success(Unit)
                if (recurring.recurringIncomeId.startsWith(LOCAL_PREFIX)) {
                    st.update { d -> d.copy(recurringIncomes = d.recurringIncomes.filterNot { it.recurringIncomeId == recurring.recurringIncomeId }) }
                    Result.success(Unit)
                } else {
                    repo.stopRecurringIncome(recurring.recurringIncomeId, userId)
                }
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
