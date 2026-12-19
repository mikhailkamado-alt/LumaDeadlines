package ru.luma.deadlines

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class Group(val label: String) {
    PINNED("Закреплённые"), OVERDUE("Просрочено"), TODAY("Сегодня"), TOMORROW("Завтра"), LATER("Позже")
}

data class TaskRow(val task: Task, val group: Group?, val badge: String, val end: Long = 0)
data class Section(val group: Group, val items: List<TaskRow>)
data class Agenda(
    val day: Long,
    val sections: List<Section>,
    val finished: List<TaskRow>,
    val nextChange: Instant,
)

private val russian = Locale("ru", "RU")
private val shortDate = DateTimeFormatter.ofPattern("d MMMM", russian)
private val fullDate = DateTimeFormatter.ofPattern("d MMMM yyyy", russian)
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

fun dateText(day: Long): String = LocalDate.ofEpochDay(day).format(fullDate)
fun timeText(minute: Int): String = LocalTime.of(minute / 60, minute % 60).format(timeFormat)

fun expiresAt(task: Task, zone: ZoneId): Instant {
    val date = LocalDate.ofEpochDay(task.dueDay)
    val minute = task.dueMinute ?: return date.plusDays(1).atStartOfDay(zone).toInstant()
    val due = date.atTime(minute / 60, minute % 60)
    // If the local time is skipped in spring, expire as soon as the clock jumps past it.
    val change = zone.rules.getTransition(due)
    return if (change != null && change.isGap) change.instant else due.atZone(zone).toInstant()
}

private fun badge(task: Task, group: Group?, today: LocalDate): String {
    val date = LocalDate.ofEpochDay(task.dueDay)
    val time = task.dueMinute?.let(::timeText)
    if (group == Group.TODAY && time != null) return "До $time"
    val name = when (task.dueDay - today.toEpochDay()) {
        -1L -> "Вчера"
        0L -> "Сегодня"
        1L -> "Завтра"
        else -> date.format(if (today.year == date.year) shortDate else fullDate)
    }
    return if (time == null) name else "$name, $time"
}

val byDeadline = compareBy<Task>({ it.dueDay }, { it.dueMinute ?: 1440 }, { -it.priority }, { it.createdAt }, { it.id })
private val byCompletion = compareByDescending<Task> { it.completedAt }.thenByDescending { it.id }

/** Called only when Room emits a list, the clock changes or a deadline is reached. */
fun agenda(tasks: List<Task>, now: Instant, zone: ZoneId): Agenda {
    val today = now.atZone(zone).toLocalDate()
    val day = today.toEpochDay()
    var next = today.plusDays(1).atStartOfDay(zone).toInstant()
    val buckets = Group.entries.associateWith { mutableListOf<TaskRow>() }
    val done = mutableListOf<Task>()
    for (task in tasks) {
        if (task.deletedAt != null) continue
        if (task.completedAt != null) {
            done.add(task)
            continue
        }
        val end = if (task.dueDay in (day - 1)..(day + 1)) expiresAt(task, zone) else null
        val group = when {
            task.dueDay < day -> Group.OVERDUE
            task.dueDay == day -> {
                val todayEnd = requireNotNull(end)
                if (todayEnd <= now) Group.OVERDUE else {
                    if (todayEnd < next) next = todayEnd
                    Group.TODAY
                }
            }
            task.dueDay == day + 1 -> Group.TOMORROW
            else -> Group.LATER
        }
        val bucket = if (task.pinned) Group.PINNED else group
        buckets.getValue(bucket).add(TaskRow(task, group, badge(task, group, today), end?.toEpochMilli() ?: 0))
    }
    val active = Group.entries.mapNotNull { group ->
        val items = buckets.getValue(group)
        if (items.isEmpty()) return@mapNotNull null
        items.sortWith(compareBy(byDeadline) { it.task })
        Section(group, items)
    }
    done.sortWith(byCompletion)
    return Agenda(day, active, done.map { TaskRow(it, null, badge(it, null, today)) }, next)
}
