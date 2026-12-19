package ru.luma.deadlines

import java.time.*
import java.time.temporal.ChronoUnit
import java.util.UUID

const val WEEK = 604800000L
fun today() = LocalDate.now().toEpochDay()
fun localInstant(day: Long, minute: Int, zone: ZoneId = ZoneId.systemDefault()) =
    LocalDate.ofEpochDay(day).atTime(minute / 60, minute % 60).atZone(zone).toInstant().toEpochMilli()
fun exactDay(t: Task) = dateText(t.dueDay) + (t.dueMinute?.let { ", " + timeText(it) } ?: "")
fun stamp(ms: Long): String {
    val time = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    return dateText(time.toLocalDate().toEpochDay()) + ", " + timeText(time.hour * 60 + time.minute)
}

fun Task.notifyAt(zone: ZoneId = ZoneId.systemDefault()): Long? {
    if (completedAt != null || deletedAt != null) return null
    val before = reminder ?: return null
    if (before == -1) return localInstant(customDay ?: return null, customMinute ?: return null, zone)
    return expiresAt(this, zone).toEpochMilli() - before * 60000L
}
fun Task.plan(now: Long) = copy(alarmAt = notifyAt()?.takeIf { it > now })

fun Prefs.isQuiet(minute: Int) = quiet && if (start <= end) minute in start until end
    else minute >= start || minute < end

fun daysText(n: Long): String = "$n " + when {
    n % 100 in 11..14 -> "дней"
    n % 10 == 1L -> "день"
    n % 10 in 2..4 -> "дня"
    else -> "дней"
}
fun durationText(ms: Long): String {
    val mins = (ms.coerceAtLeast(0) + 59999) / 60000
    return when {
        mins >= 1440 -> daysText(mins / 1440)
        mins >= 60 -> "${mins / 60} ч" + if (mins % 60 > 0) " ${mins % 60} мин" else ""
        mins == 0L -> "меньше минуты"
        else -> "$mins мин"
    }
}
fun countdown(row: TaskRow, day: Long, now: Long): String {
    val t = row.task
    if (t.deletedAt != null) return "До удаления " + durationText(t.deletedAt + WEEK - now)
    if (t.completedAt != null) return ""
    val days = t.dueDay - day
    return when {
        days > 1 -> "Через " + daysText(days)
        days < -1 -> "Просрочено на " + daysText(-days - if (t.dueMinute == null) 1 else 0)
        row.end <= now -> {
            val late = (now - row.end) / 60000
            when {
                late >= 1440 -> "Просрочено на " + daysText(late / 1440)
                late >= 60 -> "Просрочено на ${late / 60} ч"
                late > 0 -> "Опоздание $late мин"
                else -> "Срок наступил"
            }
        }
        else -> "Осталось " + durationText(row.end - now)
    }
}

// Compute the first future occurrence without iterating through skipped years.
fun Task.successor(now: Long, zone: ZoneId = ZoneId.systemDefault()): Task? {
    if (repeat == 0) return null
    val from = LocalDate.ofEpochDay(dueDay)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val fixedDay = if (anchor > 0) anchor else from.dayOfMonth
    val interval = if (repeat == 2) 7 else 1
    val month = YearMonth.from(from)
    fun occurrence(i: Long): LocalDate {
        if (repeat != 3) return from.plusDays(i * interval)
        val candidate = month.plusMonths(i)
        return candidate.atDay(minOf(fixedDay, candidate.lengthOfMonth()))
    }
    var n = maxOf(1L, if (repeat == 3) ChronoUnit.MONTHS.between(month, YearMonth.from(today))
                      else (today.toEpochDay() - dueDay) / interval)
    var next = occurrence(n).toEpochDay()
    while (expiresAt(copy(dueDay = next), zone).toEpochMilli() <= now) next = occurrence(++n).toEpochDay()
    return copy(id = 0, uid = UUID.randomUUID().toString(), parent = uid, completedAt = null,
        dueDay = next, createdAt = now, changedAt = now, alarmAt = null,
        anchor = if (repeat == 3) fixedDay else 0, customDay = customDay?.plus(next - dueDay))
}

fun TaskDao.changeStatus(t: Task, now: Long): Task {
    if (t.completedAt == null) {
        val completed = t.copy(completedAt = now, changedAt = now, alarmAt = null)
        update(completed)
        if (t.repeat != 0 && child(t.uid) == null) t.successor(now)?.let { insert(it.plan(now)) }
        return completed
    }
    // Never discard an independently changed or already completed child.
    child(t.uid)?.let {
        if (it.createdAt == it.changedAt && it.completedAt == null && it.deletedAt == null && child(it.uid) == null)
            remove(it)
    }
    return t.copy(completedAt = null, changedAt = now).plan(now).also { update(it) }
}

data class Move(val day: Long, val minute: Int?, val keepTime: Boolean = false, val shift: Int? = null)
enum class Operation { STATUS, TRASH, RESTORE, ERASE, PIN, UNPIN, PRIORITY, MOVE }

fun TaskDao.modify(t: Task, op: Operation, now: Long, priority: Int, move: Move?) {
    if (op == Operation.STATUS) { changeStatus(t, now); return }
    if (op == Operation.ERASE) { if (t.deletedAt != null) remove(t); return }
    val result = when (op) {
        Operation.TRASH -> t.copy(deletedAt = now)
        Operation.RESTORE -> t.copy(deletedAt = null)
        Operation.PIN, Operation.UNPIN -> t.copy(pinned = op == Operation.PIN)
        Operation.PRIORITY -> t.copy(priority = priority)
        Operation.MOVE -> {
            requireNotNull(move)
            val day = move.shift?.let { t.dueDay + it } ?: move.day
            t.copy(dueDay = day, dueMinute = if (move.keepTime) t.dueMinute else move.minute,
                anchor = if (t.repeat == 3 && t.dueDay != day) LocalDate.ofEpochDay(day).dayOfMonth else t.anchor)
        }
        else -> error("operation")
    }
    update(result.copy(changedAt = now).plan(now))
}
