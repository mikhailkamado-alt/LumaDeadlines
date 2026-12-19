package ru.luma.deadlines

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.time.*
import java.util.concurrent.Executors

const val ADD = "ru.luma.deadlines.ADD"
const val EDIT = "ru.luma.deadlines.EDIT"
const val HOME = "ru.luma.deadlines.HOME"
private const val WAKE = "ru.luma.deadlines.REMINDER"
private const val REFRESH = "ru.luma.deadlines.REFRESH"
const val PI_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

fun openApp(c: Context, action: String = HOME, id: Long = 0): PendingIntent {
    val intent = Intent(c, MainActivity::class.java).setAction(action)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra("id", id)
    return PendingIntent.getActivity(c, id.toInt(), intent, PI_FLAGS)
}

private val executor by lazy { Executors.newSingleThreadExecutor() }
fun BroadcastReceiver.background(work: () -> Unit) {
    val result = goAsync()
    executor.execute {
        try { work() } catch (e: Exception) { Log.e("Deadlines", "Receiver failed", e) }
        finally { result.finish() }
    }
}

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        background {
            Planner.sync(context, rebase = intent.action == Intent.ACTION_TIME_CHANGED ||
                intent.action == Intent.ACTION_TIMEZONE_CHANGED,
                signal = intent.takeIf { it.action == WAKE })
        }
    }
}

fun canPost(c: Context): Boolean =
    (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED) && c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
fun canExact(c: Context) = Build.VERSION.SDK_INT < 31 ||
    c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

object Planner {
    fun cancelPosted(c: Context, ids: Collection<Long>) = runCatching {
        val n = c.getSystemService(NotificationManager::class.java)
        if (ids.size <= 10) ids.forEach { n.cancel("task$it", 1) }
        else n.activeNotifications.filter { it.tag?.removePrefix("task")?.toLongOrNull() in ids }
            .forEach { n.cancel(it.tag, it.id) }
    }
    fun clearPosted(c: Context) = runCatching { c.getSystemService(NotificationManager::class.java).cancelAll() }

    // One notification alarm plus an independent non-waking maintenance alarm for all widgets and trash.
    @Synchronized fun sync(c: Context, rebase: Boolean = false, signal: Intent? = null) {
        try {
            val db = TaskDatabase.get(c)
            val dao = db.tasks()
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val time = Instant.ofEpochMilli(now).atZone(zone)
            val day = time.toLocalDate().toEpochDay()
            val minute = time.hour * 60 + time.minute
            val deleted = dao.firstDeleted()
            if (deleted != null && deleted <= now - WEEK) db.write { purge(now - WEEK) }
            // The phone may have changed zones while the app was force-stopped.
            val metadata = c.getSharedPreferences("clock", Context.MODE_PRIVATE)
            val zoneChanged = metadata.getString("zone", null) != zone.id
            if (rebase || zoneChanged) db.write {
                for (t in reminders()) {
                    val at = t.notifyAt(zone)?.takeIf { it > now }
                    if (at != t.alarmAt) setAlarm(t.id, at)
                }
            }
            if (zoneChanged) metadata.edit().putString("zone", zone.id).apply()
            val p = dao.settings() ?: Prefs()
            val first = dao.firstAlarm()
            val enabled = (first != null || p.morning || p.evening) && canPost(c)
            if (first != null && first <= now) {
                val batch = db.write { dueAlarms(now).also { list -> list.forEach { setAlarm(it.id, null) } } }
                if (enabled) for (t in batch) {
                    if (now - t.alarmAt!! > 3600000L) continue
                    val remaining = expiresAt(t, zone).toEpochMilli() - now
                    val status = when {
                        remaining > 0 -> "Осталось " + durationText(remaining)
                        remaining > -60000 -> "Срок наступил"
                        else -> "Просрочено на " + durationText(-remaining)
                    }
                    val body = listOf(t.subject, exactDay(t), status).filter { it.isNotBlank() }.joinToString(" · ")
                    post(c, "task${t.id}", t.title, body, p.isQuiet(minute), openApp(c, EDIT, t.id))
                }
            }
            val am = localInstant(day, p.am, zone)
            val pm = localInstant(day, p.pm, zone)
            if (enabled && signal != null) {
                for (morning in listOf(true, false)) {
                    val scheduled = if (morning) am else pm
                    if (signal.getLongExtra(if (morning) "am" else "pm", 0) != scheduled ||
                        now - scheduled !in 0L..7200000L) continue
                    if (if (morning) !p.morning || p.lastAm == day else !p.evening || p.lastPm == day) continue
                    val body = summary(dao, day, now, zone, morning)
                    if (body != null) post(c, if (morning) "am" else "pm",
                        if (morning) "План на сегодня" else "Итоги дня", body, p.isQuiet(minute), openApp(c))
                    db.write {
                        val latest = settings() ?: p
                        put(if (morning) latest.copy(lastAm = day) else latest.copy(lastPm = day))
                    }
                }
            }
            val prefs = if (signal == null) p else dao.settings() ?: p
            fun next(on: Boolean, last: Long?, at: Int): Long {
                if (!on) return Long.MAX_VALUE
                val due = localInstant(day, at, zone)
                return if (last == day || due <= now) localInstant(day + 1, at, zone) else due
            }
            val a = next(prefs.morning, prefs.lastAm, prefs.am)
            val b = next(prefs.evening, prefs.lastPm, prefs.pm)
            val wake = Intent(c, ScheduleReceiver::class.java).setAction(WAKE).putExtra("am", a).putExtra("pm", b)
            val target = if (enabled) minOf(a, b, dao.firstAlarm() ?: Long.MAX_VALUE) else Long.MAX_VALUE
            alarm(c, wake, target, true)
            var maintenance = dao.firstDeleted()?.plus(WEEK) ?: Long.MAX_VALUE
            val widgets = DeadlinesWidget.ids(c)
            if (widgets.isNotEmpty()) {
                maintenance = minOf(maintenance, localInstant(day + 1, 0, zone))
                dao.nextMinute(day, minute)?.let { maintenance = minOf(maintenance, localInstant(day, it, zone)) }
            }
            alarm(c, Intent(c, ScheduleReceiver::class.java).setAction(REFRESH), maintenance, false)
            if (widgets.isNotEmpty()) DeadlinesWidget.render(c, dao, widgets)
        } catch (e: Exception) { Log.e("Deadlines", "Scheduling failed", e) }
    }

    private fun summary(dao: TaskDao, day: Long, now: Long, zone: ZoneId, morning: Boolean): String? {
        val list = dao.upcoming(day + 1)
        val overdue = list.count { expiresAt(it, zone).toEpochMilli() <= now }
        val today = list.count { it.dueDay <= day } - overdue
        if (morning) {
            val first = dao.nearest(1).firstOrNull() ?: return null
            val next = if (overdue == 0) first else list.filter { expiresAt(it, zone).toEpochMilli() > now }.minWithOrNull(byDeadline)
            return "На сегодня — $today, просрочено — $overdue" +
                (next?.let { "\nБлижайшее — ${it.title} · ${exactDay(it)}" } ?: "")
        }
        val done = dao.doneCount(localInstant(day, 0, zone), localInstant(day + 1, 0, zone))
        if (done == 0 && list.isEmpty()) return null
        return "Выполнено — $done, осталось — ${today + overdue}, на завтра — ${list.count { it.dueDay == day + 1 }}"
    }

    private fun alarm(c: Context, intent: Intent, at: Long, wake: Boolean) {
        val manager = c.getSystemService(AlarmManager::class.java)
        if (at == Long.MAX_VALUE) {
            val existing = PendingIntent.getBroadcast(c, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
            if (existing != null) {
                manager.cancel(existing)
                existing.cancel()
            }
            return
        }
        val pi = PendingIntent.getBroadcast(c, 0, intent, PI_FLAGS)
        if (!wake) { manager.set(AlarmManager.RTC, at, pi); return }
        if (canExact(c)) {
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                return
            } catch (_: SecurityException) { /* Exact access may have been revoked. */ }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private fun post(c: Context, tag: String, title: String, body: String, quiet: Boolean, tap: PendingIntent) {
        val nm = c.getSystemService(NotificationManager::class.java)
        val channel = if (quiet) "quiet" else if (tag.startsWith("task")) "deadlines" else "briefings"
        val name = if (quiet) "Тихие часы" else if (channel == "deadlines") "Напоминания" else "Сводки"
        val config = NotificationChannel(channel, name, if (quiet) NotificationManager.IMPORTANCE_LOW
            else NotificationManager.IMPORTANCE_DEFAULT)
        if (quiet) { config.setSound(null, null); config.enableVibration(false) }
        nm.createNotificationChannel(config)
        val n = Notification.Builder(c, channel).setSmallIcon(R.drawable.notify_mark)
            .setContentTitle(title).setContentText(body).setContentIntent(tap)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
            .setStyle(Notification.BigTextStyle().bigText(body)).build()
        try { nm.notify(tag, 1, n) } catch (_: SecurityException) { }
    }
}
