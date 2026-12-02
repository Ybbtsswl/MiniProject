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
import androidx.work.*
import com.example.miniproject.MainActivity
import com.example.miniproject.R
import com.example.miniproject.SupabaseClient
import com.example.miniproject.repository.SavingGroupRepository
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

object SavingsInvitationNotifier {
    private const val CHANNEL = "savings_invitations"
    private const val WORK = "savings_invitation_checks"
    private val checkLock = Mutex()

    suspend fun check(context: Context, userId: String) {
        checkLock.withLock { checkInvitations(context, userId) }
    }

    private suspend fun checkInvitations(context: Context, userId: String) {
        if (SupabaseClient.instance.auth.currentUserOrNull()?.id != userId) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, "Savings group invitations", NotificationManager.IMPORTANCE_DEFAULT,
        ))
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return

        val invitations = SavingGroupRepository().pendingInvitations(userId).getOrThrow()
        val preferences = context.getSharedPreferences("savings_invitation_alerts", Context.MODE_PRIVATE)
        for (invitation in invitations) {
            if (SupabaseClient.instance.auth.currentUserOrNull()?.id != userId) return
            val key = "${userId}_${invitation.invitationId}"
            if (preferences.getBoolean(key, false)) continue
            val text = "${invitation.inviterName} invited you to ${invitation.groupName}. Open Savings → Group Goals to respond."
            val openApp = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Savings group invitation")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .build()
            NotificationManagerCompat.from(context).notify(key, 8300, notification)
            preferences.edit().putBoolean(key, true).apply()
        }
    }

    fun schedule(context: Context, userId: String) {
        val request = PeriodicWorkRequestBuilder<SavingsInvitationWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("user_id" to userId))
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.notification.channelId == CHANNEL }
            .forEach { manager.cancel(it.tag, it.id) }
    }
}

class SavingsInvitationWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val userId = inputData.getString("user_id") ?: return Result.success()
        return try {
            SavingsInvitationNotifier.check(applicationContext, userId)
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
