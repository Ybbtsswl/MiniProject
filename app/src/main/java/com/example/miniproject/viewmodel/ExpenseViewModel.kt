package com.example.miniproject.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.miniproject.data.Category
import com.example.miniproject.data.Expense
import com.example.miniproject.offline.OfflineSync
import com.example.miniproject.offline.OfflineUnavailableException
import com.example.miniproject.repository.ExpenseRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.YearMonth

data class ExpenseUiState(
    val expenses: List<Expense> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val totalExpense: Double = 0.0,
    val selectedExpense: Expense? = null,
    val previousMonthTotal: Double? = null   // last month's total (null until loaded)
)

class ExpenseViewModel : ViewModel() {
    private val repository = ExpenseRepository()

    private val _uiState = MutableStateFlow(ExpenseUiState())
    val uiState: StateFlow<ExpenseUiState> = _uiState.asStateFlow()

    private var currentUserId: String? = null
    private var currentMonth: String? = null

    // ✅ Categories State
    private val _categories = MutableStateFlow<List<Category>>(emptyList())
    val categories: StateFlow<List<Category>> = _categories

    private val _isLoadingCategories = MutableStateFlow(false)
    val isLoadingCategories: StateFlow<Boolean> = _isLoadingCategories.asStateFlow()

    init {
        // when changes made offline have been sent to the server, show the fresh data
        viewModelScope.launch {
            OfflineSync.synced.collect { refresh() }
        }
    }

    // ---------- offline helpers ----------

    private companion object {
        const val MSG_NO_MONTH =
            "No internet. This month isn't saved on your phone, so it can't be shown. " +
                    "Connect to the internet to see it."
        const val MSG_NO_ALL =
            "No internet. Your older records aren't saved on your phone yet, so they can't be shown. " +
                    "Connect to the internet to see them."
    }

    /** True when the phone has no connection at all (we don't even try the server). */
    private fun offlineNow(): Boolean = OfflineSync.ready && !OfflineSync.isOnlineNow()

    /** True when a failed request failed because of the network. */
    private fun networkFailure(t: Throwable?): Boolean = OfflineSync.ready && OfflineSync.isNetworkError(t)

    private suspend fun localMonth(userId: String, month: String): Result<List<Expense>> {
        val list = OfflineSync.readMonth(userId, month)
        return if (list != null) Result.success(list)
        else Result.failure(OfflineUnavailableException(MSG_NO_MONTH))
    }

    private suspend fun localAll(userId: String): Result<List<Expense>> {
        val list = OfflineSync.readAll(userId)
        return if (list != null) Result.success(list)
        else Result.failure(OfflineUnavailableException(MSG_NO_ALL))
    }

    private suspend fun localFiltered(
        userId: String, start: String?, end: String?, categoryId: String?
    ): Result<List<Expense>> {
        val list = OfflineSync.readFiltered(userId, start, end, categoryId)
        return if (list != null) Result.success(list)
        else Result.failure(OfflineUnavailableException(MSG_NO_ALL))
    }

    private suspend fun fetchMonth(userId: String, month: String): Result<List<Expense>> {
        if (offlineNow()) return localMonth(userId, month)
        val result = repository.getExpensesByMonth(userId, month)
        return when {
            result.isSuccess -> {
                if (OfflineSync.ready) {
                    val list = result.getOrThrow()
                    OfflineSync.markReachable(true)
                    OfflineSync.cacheMonth(userId, month, list)
                    Result.success(OfflineSync.withPending(userId, list, month))
                } else result
            }
            networkFailure(result.exceptionOrNull()) -> {
                OfflineSync.markReachable(false)
                localMonth(userId, month)
            }
            else -> result
        }
    }

    private suspend fun fetchAll(userId: String): Result<List<Expense>> {
        if (offlineNow()) return localAll(userId)
        val result = repository.getExpenses(userId)
        return when {
            result.isSuccess -> {
                if (OfflineSync.ready) {
                    val list = result.getOrThrow()
                    OfflineSync.markReachable(true)
                    OfflineSync.cacheAll(userId, list)
                    Result.success(OfflineSync.withPending(userId, list, null))
                } else result
            }
            networkFailure(result.exceptionOrNull()) -> {
                OfflineSync.markReachable(false)
                localAll(userId)
            }
            else -> result
        }
    }

    private suspend fun fetchFiltered(
        userId: String, start: String?, end: String?, categoryId: String?
    ): Result<List<Expense>> {
        if (offlineNow()) return localFiltered(userId, start, end, categoryId)
        val result = repository.filterExpenses(userId, start, end, categoryId)
        return when {
            result.isSuccess -> {
                if (OfflineSync.ready) {
                    OfflineSync.markReachable(true)
                    OfflineSync.cacheFiltered(userId, result.getOrThrow())
                }
                result
            }
            networkFailure(result.exceptionOrNull()) -> {
                OfflineSync.markReachable(false)
                localFiltered(userId, start, end, categoryId)
            }
            else -> result
        }
    }

    private fun updateTotal() {
        val total = _uiState.value.expenses.sumOf { it.amount }
        _uiState.value = _uiState.value.copy(totalExpense = total)
    }

    // ✅ Load ALL expenses (every month) - used by the "All Expenses" screen
    fun loadExpenses(userId: String) {
        currentUserId = userId
        currentMonth = null
        OfflineSync.rememberUser(userId)
        _uiState.value = _uiState.value.copy(isLoading = true, error = null)
        viewModelScope.launch {
            OfflineSync.syncPending(userId, notify = false)   // send waiting changes first
            fetchAll(userId)
                .onSuccess { list ->
                    _uiState.value = _uiState.value.copy(
                        expenses = list,
                        isLoading = false,
                        selectedExpense = null
                    )
                    updateTotal()
                }
                .onFailure { err ->
                    _uiState.value = _uiState.value.copy(
                        expenses = if (err is OfflineUnavailableException) emptyList() else _uiState.value.expenses,
                        error = err.message ?: "Failed to load expenses",
                        isLoading = false
                    )
                    updateTotal()
                }
        }
    }

    // ✅ Load expenses BY MONTH
    fun loadExpensesByMonth(userId: String, month: String) {
        currentUserId = userId
        currentMonth = month
        OfflineSync.rememberUser(userId)
        _uiState.value = _uiState.value.copy(isLoading = true, error = null, previousMonthTotal = null)

        viewModelScope.launch {
            OfflineSync.syncPending(userId, notify = false)   // send waiting changes first

            // Last month's total, for the "x% less / more than last month" line
            launch {
                val previous = try {
                    YearMonth.parse(month).minusMonths(1).toString()   // "2026-11" -> "2026-10"
                } catch (e: Exception) {
                    null
                }
                if (previous != null) {
                    fetchMonth(userId, previous).onSuccess { list ->
                        if (currentMonth == month) {
                            _uiState.value = _uiState.value.copy(previousMonthTotal = list.sumOf { it.amount })
                        }
                    }
                }
            }

            fetchMonth(userId, month)
                .onSuccess { list ->
                    if (currentMonth != month) return@onSuccess   // the user already moved to another month
                    android.util.Log.d("ExpenseVM", "month=$month userId=$userId loaded=${list.size} -> ${list.map { it.date }}")
                    _uiState.value = _uiState.value.copy(
                        expenses = list,
                        isLoading = false,
                        selectedExpense = null
                    )
                    updateTotal()
                }
                .onFailure { err ->
                    if (currentMonth != month) return@onFailure
                    android.util.Log.e("ExpenseVM", "month load failed", err)
                    _uiState.value = _uiState.value.copy(
                        // a month that is not on the phone must not show the previous month's list
                        expenses = if (err is OfflineUnavailableException) emptyList() else _uiState.value.expenses,
                        error = err.message ?: "Failed to load expenses",
                        isLoading = false
                    )
                    updateTotal()
                }
        }
    }

    // ✅ FILTER expenses
    fun filterExpenses(
        userId: String,
        startDate: String? = null,
        endDate: String? = null,
        categoryId: String? = null
    ) {
        currentUserId = userId
        currentMonth = null
        OfflineSync.rememberUser(userId)
        _uiState.value = _uiState.value.copy(isLoading = true, error = null)
        viewModelScope.launch {
            OfflineSync.syncPending(userId, notify = false)
            fetchFiltered(userId, startDate, endDate, categoryId)
                .onSuccess { list ->
                    _uiState.value = _uiState.value.copy(
                        expenses = list,
                        isLoading = false,
                        selectedExpense = null
                    )
                    updateTotal()
                }
                .onFailure { err ->
                    _uiState.value = _uiState.value.copy(
                        expenses = if (err is OfflineUnavailableException) emptyList() else _uiState.value.expenses,
                        error = err.message ?: "Filter failed",
                        isLoading = false
                    )
                    updateTotal()
                }
        }
    }

    // ✅ ADD expense (works without internet: it is kept on the phone and sent later)
    fun addExpense(expense: Expense, onComplete: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            if (offlineNow()) {
                saveAddOffline(expense, onComplete)
                return@launch
            }
            val result = repository.addExpense(expense)
            if (result.isSuccess) {
                if (OfflineSync.ready) OfflineSync.markReachable(true)
                onComplete(true, "Expense added successfully!")
                refresh()
            } else if (networkFailure(result.exceptionOrNull())) {
                OfflineSync.markReachable(false)
                saveAddOffline(expense, onComplete)
            } else {
                onComplete(false, result.exceptionOrNull()?.message ?: "Failed to add expense")
            }
        }
    }

    private suspend fun saveAddOffline(expense: Expense, onComplete: (Boolean, String) -> Unit) {
        OfflineSync.queueAdd(expense)
        onComplete(true, "Saved offline. It will upload when you're back online.")
        refresh()
    }

    // ✅ UPDATE expense
    fun updateExpense(expense: Expense, onComplete: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            // an expense that only exists on the phone can't be updated on the server yet
            if (offlineNow() || expense.expenseId.startsWith(OfflineSync.LOCAL_PREFIX)) {
                saveUpdateOffline(expense, onComplete)
                return@launch
            }
            val result = repository.updateExpense(expense)
            if (result.isSuccess) {
                if (OfflineSync.ready) OfflineSync.markReachable(true)
                onComplete(true, "Expense updated successfully!")
                _uiState.value = _uiState.value.copy(selectedExpense = null)
                refresh()
            } else if (networkFailure(result.exceptionOrNull())) {
                OfflineSync.markReachable(false)
                saveUpdateOffline(expense, onComplete)
            } else {
                onComplete(false, result.exceptionOrNull()?.message ?: "Failed to update expense")
            }
        }
    }

    private suspend fun saveUpdateOffline(expense: Expense, onComplete: (Boolean, String) -> Unit) {
        OfflineSync.queueUpdate(expense)
        onComplete(true, "Changed offline. It will sync when you're back online.")
        _uiState.value = _uiState.value.copy(selectedExpense = null)
        refresh()
    }

    fun deleteExpense(expenseId: String, onComplete: (Boolean, String, Boolean) -> Unit) {
        viewModelScope.launch {
            val expense = _uiState.value.expenses.find { it.expenseId == expenseId }
            val wasFromSplit = expense?.isFromSplit == true && !expense.splitBillId.isNullOrEmpty()
            val splitBillId = expense?.splitBillId

            // no internet (or only on the phone): remember the delete and send it later
            if (expense != null && (offlineNow() || expenseId.startsWith(OfflineSync.LOCAL_PREFIX))) {
                deleteOffline(expense, wasFromSplit, splitBillId, onComplete)
                return@launch
            }

            if (wasFromSplit && splitBillId != null) {
                val cleared = repository.clearSplitBillReference(splitBillId)
                if (cleared.isFailure) {
                    if (expense != null && networkFailure(cleared.exceptionOrNull())) {
                        OfflineSync.markReachable(false)
                        deleteOffline(expense, wasFromSplit, splitBillId, onComplete)
                    } else {
                        onComplete(false, "Failed to clear split bill reference", false)
                    }
                    return@launch
                }
            }

            val result = repository.deleteExpense(expenseId, expense?.userId ?: currentUserId)
            if (result.isSuccess) {
                if (OfflineSync.ready) OfflineSync.markReachable(true)
                onComplete(true, "Expense deleted successfully!", wasFromSplit)
                _uiState.value = _uiState.value.copy(selectedExpense = null)
                refresh()
            } else if (expense != null && networkFailure(result.exceptionOrNull())) {
                OfflineSync.markReachable(false)
                deleteOffline(expense, wasFromSplit, splitBillId, onComplete)
            } else {
                onComplete(false, result.exceptionOrNull()?.message ?: "Failed to delete expense", false)
            }
        }
    }

    private suspend fun deleteOffline(
        expense: Expense,
        wasFromSplit: Boolean,
        splitBillId: String?,
        onComplete: (Boolean, String, Boolean) -> Unit
    ) {
        OfflineSync.queueDelete(expense, if (wasFromSplit) splitBillId else null)
        onComplete(true, "Deleted offline. It will sync when you're back online.", wasFromSplit)
        _uiState.value = _uiState.value.copy(selectedExpense = null)
        refresh()
    }

    // ✅ Refresh
    fun refresh() {
        currentUserId?.let { id ->
            if (currentMonth != null) {
                loadExpensesByMonth(id, currentMonth!!)
            } else {
                loadExpenses(id)
            }
        }
    }

    // ✅ Load Categories — kept on the phone so they are there without internet
    fun loadCategories(userId: String?) {
        viewModelScope.launch {
            _isLoadingCategories.value = true
            if (offlineNow()) {
                OfflineSync.readCategories(userId)?.let { _categories.value = it }
                _isLoadingCategories.value = false
                return@launch
            }
            val result = repository.getCategories(userId)
            _isLoadingCategories.value = false

            if (result.isSuccess) {
                val list = result.getOrNull() ?: emptyList()
                _categories.value = list
                if (OfflineSync.ready && list.isNotEmpty()) OfflineSync.cacheCategories(userId, list)
            } else if (networkFailure(result.exceptionOrNull())) {
                OfflineSync.markReachable(false)
                OfflineSync.readCategories(userId)?.let { _categories.value = it }
            }
        }
    }

    fun addCategory(
        userId: String,
        name: String,
        icon: String,
        onComplete: (Result<Category>) -> Unit,
    ) {
        viewModelScope.launch {
            if (offlineNow()) {
                onComplete(Result.failure(IllegalStateException("No internet. You can add a category when you're online.")))
                return@launch
            }
            if (_categories.value.any { it.name.trim().equals(name.trim(), ignoreCase = true) }) {
                onComplete(Result.failure(IllegalArgumentException("This category already exists.")))
                return@launch
            }
            val category = runCatching { Category.userCreated(userId, name, icon) }
            if (category.isFailure) {
                onComplete(Result.failure(category.exceptionOrNull()!!))
                return@launch
            }

            repository.addCategory(category.getOrThrow())
                .onSuccess { saved ->
                    _categories.value =
                        (_categories.value + saved).distinctBy { it.categoryId.ifBlank { it.name } }
                    if (OfflineSync.ready) OfflineSync.cacheCategories(userId, _categories.value)
                    onComplete(Result.success(saved))
                }
                .onFailure {
                    onComplete(
                        Result.failure(
                            if (networkFailure(it)) IllegalStateException("No internet. You can add a category when you're online.") else it
                        )
                    )
                }
        }
    }

}
