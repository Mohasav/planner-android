package com.mohasav.planner

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

object TaskReminderScheduler {
    private const val CHANNEL_ID = "task_deadlines"

    fun schedule(context: Context, taskId: Long, title: String, dueDate: Long, time: String) {
        val localDate = java.time.Instant.ofEpochMilli(dueDate).atZone(ZoneId.systemDefault()).toLocalDate()
        val parsedTime = runCatching { LocalTime.parse(time) }.getOrDefault(LocalTime.of(9, 0))
        val deadline = localDate.atTime(parsedTime).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (deadline <= System.currentTimeMillis()) return
        val reminderAt = (deadline - 15 * 60 * 1000L).coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val intent = Intent(context, TaskReminderReceiver::class.java).apply {
            putExtra("task_id", taskId)
            putExtra("task_title", title)
        }
        val pending = PendingIntent.getBroadcast(context, taskId.toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminderAt, pending)
    }

    fun cancel(context: Context, taskId: Long) {
        val intent = Intent(context, TaskReminderReceiver::class.java)
        val pending = PendingIntent.getBroadcast(context, taskId.toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending)
        pending.cancel()
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Task deadlines", NotificationManager.IMPORTANCE_HIGH)
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    fun show(context: Context, taskId: Int, title: String) {
        ensureChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Task deadline approaching")
            .setContentText(title)
            .setStyle(NotificationCompat.BigTextStyle().bigText("Your task is due soon: $title"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(context).notify(taskId, notification) } catch (_: SecurityException) { }
    }
}

class TaskReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        TaskReminderScheduler.show(context,
            intent.getLongExtra("task_id", 0L).toInt(),
            intent.getStringExtra("task_title") ?: "Your task")
    }
}
