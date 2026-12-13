package com.example.miniproject.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.miniproject.MainActivity
import com.example.miniproject.R
import com.example.miniproject.SupabaseClient
import com.example.miniproject.data.Budget
import com.example.miniproject.repository.ExpenseRepository
import io.github.jan.supabase.postgrest.from
import java.time.LocalDate
import org.json.JSONObject

private const val CHANNEL_ID = "budget_warning"
private const val NOTIFICATION_ID = 8200
private const val MORNING_WORK_NAME = "morning_budget_warning"
private const val EVENING_WORK_NAME = "evening_budget_warning"
private const val THRESHOLD_WORK_NAME = "budget_threshold_check"
private const val USER_ID_KEY = "user_id"
private const val NOTIFICATION_PREFS = "budget_notification_state"
private const val THRESHOLD_KEY_PREFIX = "notified_threshold"

data class BudgetWarning(
    val budgetKey: String,
    val name: String,
    val percentage: Int,
    val threshold: Int,
)

/** Sends once at 80%, 90%, 100%, and every additional 10% threshold. */
class BudgetAlertWorker(
    appContext: Context,
    workerParameters: WorkerParameters,
) : CoroutineWorker(appContext, workerParameters) {

    override suspend fun doWork(): Result {
        val userId = inputData.getString(USER_ID_KEY) ?: return Result.success()

        return runCatching {
                val today = LocalDate.now()
                val budgets =
                    SupabaseClient.instance
                        .from("budgets")
                        .select { filter { eq("user_id", userId) } }
                        .decodeList<Budget>()
                val expenses = ExpenseRepository().getExpenses(userId).getOrThrow()

                val preferences =
                    applicationContext.getSharedPreferences(
                        NOTIFICATION_PREFS,
                        Context.MODE_PRIVATE,
                    )
                val warnings =
                    budgets.mapNotNull { budget ->
                        val metadata =
                            runCatching { JSONObject(budget.budgetName) }
                                .getOrDefault(JSONObject())
                        if (metadata.optBoolean("archived")) return@mapNotNull null
                        val start = runCatching { LocalDate.parse(budget.startDate) }.getOrNull()
                        val end = runCatching { LocalDate.parse(budget.endDate) }.getOrNull()
                        if (start == null || end == null || today !in start..end) {
                            return@mapNotNull null
                        }

                        val name = metadata.optString("name", budget.budgetName)
                        val category = metadata.optString("category", name)
                        val spent =
                            expenses
                                .filter { expense ->
                                    expense.date.take(10) in budget.startDate..budget.endDate &&
                                        normalizeCategory(expense.category)
                                            .equals(normalizeCategory(category), ignoreCase = true)
                                }
                                .sumOf { it.amount }
                        val percentage =
                            if (budget.amountLimit > 0.0) {
                                ((spent / budget.amountLimit) * 100.0).toInt()
                            } else {
                                0
                            }
                        val threshold = (percentage / 10) * 10
                        val budgetKey =
                            "${THRESHOLD_KEY_PREFIX}_${userId}_${budget.budgetId}_${budget.startDate}_${budget.endDate}"
                        val lastThreshold = preferences.getInt(budgetKey, 70)
                        if (threshold < 80 || threshold <= lastThreshold) null
                        else BudgetWarning(budgetKey, name, percentage, threshold)
                    }
                        .sortedByDescending { it.percentage }

                if (warnings.isNotEmpty() && canPostNotifications()) {
                    showNotification(warnings)
                    preferences.edit().apply {
                        warnings.forEach { putInt(it.budgetKey, it.threshold) }
                    }.apply()
                }
            }
            .fold(
                onSuccess = { Result.success() },
                onFailure = {
                    if (runAttemptCount < 3) Result.retry() else Result.failure()
                },
            )
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    private fun showNotification(warnings: List<BudgetWarning>) {
        val highest = warnings.first()
        val title =
            when {
                warnings.size > 1 -> "${warnings.size} budgets need attention"
                highest.threshold >= 100 -> "Budget exceeded: ${highest.name}"
                else -> "Budget warning: ${highest.name}"
            }
        val message =
            if (highest.threshold >= 100) {
                "Your ${highest.name} budget reached ${highest.threshold}% usage. Review your spending."
            } else {
                "Your ${highest.name} budget reached ${highest.threshold}% usage and is close to the limit."
            }

        val openAppIntent = Intent(applicationContext, MainActivity::class.java)
        val pendingIntent =
            PendingIntent.getActivity(
                applicationContext,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()

        NotificationManagerCompat.from(applicationContext).notify(NOTIFICATION_ID, notification)
    }

    private fun normalizeCategory(category: String): String =
        when {
            category.equals("Bills & Utilities", true) -> "Housing & Utilities"
            else -> category.trim()
        }
}

object BudgetNotificationScheduler {
    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel =
                NotificationChannel(
                    CHANNEL_ID,
                    "Budget warnings",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "Alerts at 80%, 90%, 100%, and each additional 10% usage"
                }
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    fun checkNow(context: Context, userId: String) {
        val workManager = WorkManager.getInstance(context)
        // Remove the old morning/night schedules from previous app versions.
        workManager.cancelUniqueWork(MORNING_WORK_NAME)
        workManager.cancelUniqueWork(EVENING_WORK_NAME)
        val request =
            OneTimeWorkRequestBuilder<BudgetAlertWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .setInputData(workDataOf(USER_ID_KEY to userId))
                .build()

        workManager.enqueueUniqueWork(
            THRESHOLD_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /**
     * Posts the threshold alert immediately from the freshly recalculated local budget.
     * The background worker remains enabled as a backup for alerts while the app is closed.
     */
    fun notifyThreshold(
        context: Context,
        userId: String,
        budgetId: String,
        budgetName: String,
        startDate: String,
        endDate: String,
        percentage: Double,
    ) {
        val safePercentage = percentage.takeIf { it.isFinite() } ?: return
        val threshold = (safePercentage.toInt() / 10) * 10
        if (threshold < 80) return

        val preferences =
            context.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_PRIVATE)
        val key = "${THRESHOLD_KEY_PREFIX}_${userId}_${budgetId}_${startDate}_${endDate}"
        val lastThreshold = preferences.getInt(key, 70)
        if (threshold <= lastThreshold) return

        runCatching {
            createNotificationChannel(context)
            val title =
                if (threshold >= 100) "Budget exceeded: $budgetName"
                else "Budget warning: $budgetName"
            val message =
                if (threshold >= 100) {
                    "Your $budgetName budget reached $threshold% usage. Review your spending."
                } else {
                    "Your $budgetName budget reached $threshold% usage and is close to the limit."
                }
            val pendingIntent =
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            val notification =
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle(title)
                    .setContentText(message)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setContentIntent(pendingIntent)
                    .setAutoCancel(true)
                    .build()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
                preferences.edit().putInt(key, threshold).apply()
            }
        }
    }
}
