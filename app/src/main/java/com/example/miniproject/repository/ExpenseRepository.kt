package com.example.miniproject.repository

import com.example.miniproject.SupabaseClient
import com.example.miniproject.data.Category
import com.example.miniproject.data.Expense
import com.example.miniproject.offline.OfflineSync
import com.example.miniproject.offline.OfflineUnavailableException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

class ExpenseRepository {
    private val supabase = SupabaseClient.instance
    private val expenseTable = "expenses"
    private val categoryTable = "categories"

    suspend fun getExpensesOfflineAware(userId: String): Result<List<Expense>> {
        if (OfflineSync.ready && !OfflineSync.isOnlineNow()) {
            return OfflineSync.readAll(userId)?.let { Result.success(OfflineSync.withPending(userId, it, null)) }
                ?: Result.failure(OfflineUnavailableException("No expense records are available offline yet."))
        }
        val result = getExpenses(userId)
        return when {
            result.isSuccess -> {
                val list = result.getOrThrow()
                if (OfflineSync.ready) {
                    OfflineSync.markReachable(true)
                    OfflineSync.cacheAll(userId, list)
                    Result.success(OfflineSync.withPending(userId, list, null))
                } else result
            }
            OfflineSync.ready && OfflineSync.isNetworkError(result.exceptionOrNull()) -> {
                OfflineSync.markReachable(false)
                OfflineSync.readAll(userId)?.let { Result.success(OfflineSync.withPending(userId, it, null)) }
                    ?: Result.failure(OfflineUnavailableException("No expense records are available offline yet."))
            }
            else -> result
        }
    }

    suspend fun addExpenseOfflineAware(expense: Expense): Result<Expense> {
        if (OfflineSync.ready && !OfflineSync.isOnlineNow()) {
            val local = expense.copy(expenseId = OfflineSync.LOCAL_PREFIX + java.util.UUID.randomUUID())
            OfflineSync.queueAdd(local)
            return Result.success(local)
        }
        val result = addExpense(expense)
        return if (result.isSuccess) {
            OfflineSync.markReachable(true)
            result
        } else if (OfflineSync.ready && OfflineSync.isNetworkError(result.exceptionOrNull())) {
            OfflineSync.markReachable(false)
            val local = expense.copy(expenseId = OfflineSync.LOCAL_PREFIX + java.util.UUID.randomUUID())
            OfflineSync.queueAdd(local)
            Result.success(local)
        } else result
    }

    suspend fun getCategories(userId: String? = null): Result<List<Category>> =
        withContext(Dispatchers.IO) {
            try {
                val result = supabase.from(categoryTable)
                    .select()
                    .decodeList<Category>()
                val visible = result.filter { it.userId == null || it.userId == userId }
                Result.success(visible)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun addCategory(category: Category): Result<Category> =
        withContext(Dispatchers.IO) {
            try {
                val payload = buildJsonObject {
                    put("name", category.name)
                    put("icon", category.icon ?: "•")
                    category.description?.let { put("description", it) }
                    category.userId?.let { put("user_id", it) }
                }
                val saved = supabase.from(categoryTable)
                    .insert(payload) { select() }
                    .decodeSingle<Category>()
                Result.success(saved)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private suspend fun getSplitCategory(): Pair<String, String>? =
        withContext(Dispatchers.IO) {
            try {
                fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

                val all = supabase.from(categoryTable)
                    .select()
                    .decodeList<JsonObject>()
                    .mapNotNull { row ->
                        val id = row.str("category_id") ?: row.str("id")
                        val name = row.str("name")
                        if (id != null && name != null) id to name else null
                    }

                all.firstOrNull { it.second.trim().equals("bills", ignoreCase = true) }
                    ?: all.firstOrNull { it.second.contains("other", ignoreCase = true) }
                    ?: all.firstOrNull()
            } catch (e: Exception) {
                android.util.Log.e("ExpenseRepo", "getSplitCategory failed", e)
                null
            }
        }

    suspend fun addExpense(expense: Expense): Result<Expense> =
        withContext(Dispatchers.IO) {
            try {
                val result = supabase.from(expenseTable)
                    .insert(expense) { select() }
                    .decodeSingle<Expense>()
                Result.success(result)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun addSplitBillExpense(
        userId: String,
        billId: String,
        title: String,
        date: String,
        amount: Double
    ): Result<Expense> {
        val category = getSplitCategory()
        return addExpense(
            Expense(
                userId = userId,
                categoryId = category?.first ?: "",
                amount = amount,
                category = category?.second ?: "Split Bill",
                date = date,
                description = title,
                isFromSplit = true,
                splitBillId = billId
            )
        )
    }

    suspend fun getExpenses(userId: String): Result<List<Expense>> =
        withContext(Dispatchers.IO) {
            try {
                val result = supabase.from(expenseTable)
                    .select {
                        order("date", Order.DESCENDING)
                        order("created_at", Order.DESCENDING)   // same date: most recently created first
                        filter { eq("user_id", userId) }
                    }
                    .decodeList<Expense>()
                Result.success(result)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun getExpensesByMonth(userId: String, month: String): Result<List<Expense>> =
        withContext(Dispatchers.IO) {
            try {
                val result = supabase.from(expenseTable)
                    .select {
                        order("date", Order.DESCENDING)
                        order("created_at", Order.DESCENDING)   // same date: most recently created first
                        filter {
                            eq("user_id", userId)
                            and { ilike("date", "$month%") }
                        }
                    }
                    .decodeList<Expense>()
                Result.success(result)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun filterExpenses(
        userId: String,
        startDate: String? = null,
        endDate: String? = null,
        categoryId: String? = null
    ): Result<List<Expense>> = withContext(Dispatchers.IO) {
        try {
            val result = supabase.from(expenseTable)
                .select {
                    order("date", Order.DESCENDING)
                    order("created_at", Order.DESCENDING)   // same date: most recently created first
                    filter {
                        eq("user_id", userId)
                        startDate?.let { gte("date", it) }
                        endDate?.let { lte("date", it) }
                        if (!categoryId.isNullOrEmpty() && categoryId != "All") {
                            eq("category_id", categoryId)
                        }
                    }
                }
                .decodeList<Expense>()
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateExpense(expense: Expense): Result<Expense> =
        withContext(Dispatchers.IO) {
            try {
                val result = supabase.from(expenseTable)
                    .update(expense) {
                        select()
                        filter {
                            eq("expense_id", expense.expenseId)
                            eq("user_id", expense.userId)
                        }
                    }
                    .decodeSingle<Expense>()
                Result.success(result)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun deleteExpense(expenseId: String, userId: String?): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                supabase.from(expenseTable)
                    .delete {
                        filter {
                            eq("expense_id", expenseId)
                            if (!userId.isNullOrEmpty()) eq("user_id", userId)
                        }
                    }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun updateSplitBillExpense(
        billId: String,
        userId: String,
        title: String,
        amount: Double
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                supabase.from(expenseTable)
                    .update(
                        buildJsonObject {
                            put("description", title)
                            put("amount", amount)
                        }
                    ) {
                        filter {
                            eq("split_bill_id", billId)
                            eq("user_id", userId)
                        }
                    }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun clearSplitBillReference(splitBillId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                supabase.from(expenseTable)
                    .update(
                        buildJsonObject {
                            put("split_bill_id", JsonNull)
                            put("is_from_split", false)
                        }
                    ) {
                        filter { eq("split_bill_id", splitBillId) }
                    }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

}
