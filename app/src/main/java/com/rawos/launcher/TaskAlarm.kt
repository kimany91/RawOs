package com.rawos.launcher

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.max

/**
 * Warns when a flame is about to go out: on its last day, in the evening and once more two hours
 * before midnight. Woken by its own alarm, and by the system when alarms are lost or time changes.
 */
class TaskAlarm : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) = check(c, LocalDateTime.now())

    companion object {
        const val OPEN = "com.rawos.launcher.TASK"
        const val ID = "id"
        private const val CHANNEL = "flames"
        private val HOURS = intArrayOf(19, 22)

        /** Sends the warnings that are due, takes back those that are not, and plans the next. */
        fun check(c: Context, now: LocalDateTime = LocalDateTime.now()) {
            val torches = Torches(c)
            val wanted = Prefs(c).remind
            val manager = c.getSystemService(NotificationManager::class.java)
            val today = now.toLocalDate()
            val round = HOURS.count { now.hour >= it }
            for (t in torches.all) {
                val fire = t.fire(now)
                if (!wanted || !fire.alive || fire.deadline != today || !fire.canSwear) { manager.cancel(t.id); continue }
                if (round == 0 || torches.warned(t.id) >= "$today/$round") continue
                torches.warned(t.id, "$today/$round")
                warn(c, manager, t, fire, max(1, Math.round((1440 - now.hour * 60 - now.minute) / 60f)))
            }

            val alarm = c.getSystemService(AlarmManager::class.java)
            val wake = PendingIntent.getBroadcast(c, 0, Intent(c, TaskAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val next = if (wanted) next(torches.all, now) else null
            if (next == null) alarm.cancel(wake)
            else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), wake)
        }

        /** The next time one of them will have to be warned about. */
        fun next(all: List<Task>, now: LocalDateTime): LocalDateTime? = all.mapNotNull { t ->
            val fire = t.fire(now)
            if (!fire.alive) null else HOURS.map { fire.deadline.atTime(it, 0) }.firstOrNull { it > now }
        }.minOrNull()

        private fun warn(c: Context, manager: NotificationManager, t: Task, fire: Fire, hours: Int) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.tk_channel), NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(c, t.id, Intent(c, MainActivity::class.java).setAction(OPEN).putExtra(ID, t.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val text = if (fire.streak > 0) c.getString(R.string.tk_warn_streak, hours, fire.streak) else c.getString(R.string.tk_warn, hours)
            manager.notify(t.id, Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_flame).setColor(Prefs(c).accent)
                .setContentTitle(c.getString(R.string.tk_warn_title, t.title)).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER).build())
        }
    }
}
