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
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.miniproject.MainActivity
import com.example.miniproject.R
import com.example.miniproject.SupabaseClient
import com.example.miniproject.data.Budget
import com.example.miniproject.repository.ExpenseRepository
import io.github.jan.supabase.postgrest.from
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import org.json.JSONObject

private const val CHANNEL_ID = "budget_warning"
private const val NOTIFICATION_ID = 8200
private const val MORNING_WORK_NAME = "morning_budget_warning"
private const val EVENING_WORK_NAME = "evening_budget_warning"
private const val USER_ID_KEY = "user_id"
private const val ALERT_SLOT_KEY = "alert_slot"
private const val NOTIFICATION_PREFS = "budget_notification_state"
private const val LAST_NOTIFICATION_DATE = "last_notification_date"

data class BudgetWarning(val name: String, val percentage: Int, val exceeded: Boolean)

/** Checks Supabase once each morning and notifies when an active budget is at least 80% used. */
class BudgetAlertWorker(
    appContext: Context,
    workerParameters: WorkerParameters,
) : CoroutineWorker(appContext, workerParameters) {

    override suspend fun doWork(): Result {
        val userId = inputData.getString(USER_ID_KEY) ?: return Result.success()
        val alertSlot = inputData.getString(ALERT_SLOT_KEY) ?: "daily"

        return runCatching {
                val today = LocalDate.now()
                val budgets =
                    SupabaseClient.instance
                        .from("budgets")
                        .select { filter { eq("user_id", userId) } }
                        .decodeList<Budget>()
                val expenses = ExpenseRepository().getExpenses(userId).getOrThrow()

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
                        if (percentage < 80) null
                        else BudgetWarning(name, percentage, percentage >= 100)
                    }
                        .sortedByDescending { it.percentage }

                if (warnings.isNotEmpty() && canPostNotifications()) {
                    val preferences =
                        applicationContext.getSharedPreferences(
                            NOTIFICATION_PREFS,
                            Context.MODE_PRIVATE,
                        )
                    val preferenceKey = "${LAST_NOTIFICATION_DATE}_$alertSlot"
                    val dateKey = "$userId:${today}:$alertSlot"
                    if (preferences.getString(preferenceKey, null) != dateKey) {
                        showNotification(warnings)
                        preferences.edit().putString(preferenceKey, dateKey).apply()
                    }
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
                highest.exceeded -> "Budget exceeded: ${highest.name}"
                else -> "Budget warning: ${highest.name}"
            }
        val message =
            if (highest.exceeded) {
                "You have used ${highest.percentage}% of this budget. Review your spending."
            } else {
                "You have used ${highest.percentage}% of this budget and are close to the limit."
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
                    description = "Daily alerts when a budget is close to or over its limit"
                }
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    fun scheduleDailyCheck(context: Context, userId: String) {
        scheduleCheck(context, userId, 8, 0, "morning", MORNING_WORK_NAME)
        scheduleCheck(context, userId, 22, 30, "evening", EVENING_WORK_NAME)
    }

    private fun scheduleCheck(
        context: Context,
        userId: String,
        hour: Int,
        minute: Int,
        alertSlot: String,
        workName: String,
    ) {
        val now = ZonedDateTime.now()
        var nextRun = now.toLocalDate().atTime(hour, minute).atZone(now.zone)
        if (!nextRun.isAfter(now)) nextRun = nextRun.plusDays(1)
        val initialDelayMillis = Duration.between(now, nextRun).toMillis()

        val request =
            PeriodicWorkRequestBuilder<BudgetAlertWorker>(24, TimeUnit.HOURS, 1, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .setInputData(
                    workDataOf(USER_ID_KEY to userId, ALERT_SLOT_KEY to alertSlot)
                )
                .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            workName,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }
}
