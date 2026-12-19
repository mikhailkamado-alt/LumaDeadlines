package ru.luma.deadlines

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class ScheduleTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private val date = LocalDate.of(2026, 12, 17)
    private val day = date.toEpochDay()
    private val noon = date.atTime(12, 0).atZone(zone).toInstant()
    private val midnight = date.plusDays(1).atStartOfDay(zone).toInstant()

    private fun task(id: Long, delta: Long = 0, minute: Int? = null, completed: Long? = null) =
        Task(id, "Задание $id", "", day + delta, minute, 5L, completed)
    private fun groupAt(task: Task, now: Instant) =
        agenda(listOf(task), now, zone).sections.single().group

    @Test fun emptyDatabase() {
        val state = agenda(emptyList(), noon, zone)
        assertTrue(state.sections.isEmpty() && state.finished.isEmpty())
        assertEquals(midnight, state.nextChange)
    }

    @Test fun timedBoundaryIsInclusive() {
        val item = task(1, minute = 720)
        assertEquals(Group.TODAY, groupAt(item, noon.minusMillis(1)))
        assertEquals(Group.OVERDUE, groupAt(item, noon))
        assertEquals("Сегодня, 12:00", agenda(listOf(item), noon, zone).sections.single().items.single().badge)
    }

    @Test fun dayOnlyExpiresOnNextLocalDay() {
        val item = task(1)
        assertEquals(Group.TODAY, groupAt(item, midnight.minusMillis(1)))
        assertEquals(Group.OVERDUE, groupAt(item, midnight))
        assertEquals("Вчера", agenda(listOf(item), midnight, zone).sections[0].items[0].badge)
    }

    @Test fun midnightMovesTomorrowToToday() {
        assertEquals(Group.TOMORROW, groupAt(task(1, 1), noon))
        assertEquals(Group.TODAY, groupAt(task(1, 1), midnight))
        assertEquals(Group.OVERDUE, groupAt(task(2, 1, 0), midnight))
    }

    @Test fun groupOrderAndNullTimesLast() {
        val list = listOf(task(1), task(2, 2), task(3, -1), task(4, 1),
            task(5, 0, 900), task(6, 0, 780), task(7, 3, 10), task(8, 2, 900),
            task(9, -1, 700), task(10, -2))
        val state = agenda(list, noon, zone)
        assertEquals(Group.entries.toList(), state.sections.map { it.group })
        assertEquals(listOf(10L,9L,3L,6L,5L,1L,4L,8L,2L,7L),
            state.sections.flatMap { it.items.map { row -> row.task.id } })
        assertEquals("До 13:00", state.sections[1].items[0].badge)
        assertEquals("19 декабря", state.sections.last().items[1].badge)
    }

    @Test fun nextChangeIgnoresFinishedAndPast() {
        val tasks = listOf(task(1, minute = 740), task(2, minute = 751), task(3, minute = 100),
            task(4, minute = 730, completed = 1), task(5, 1))
        val next = noon.plusSeconds(1200)
        assertEquals(next, agenda(tasks, noon, zone).nextChange)
        assertEquals(noon.plusSeconds(1860), agenda(tasks, next, zone).nextChange)
        assertEquals(midnight, agenda(tasks, noon.plusSeconds(1860), zone).nextChange)
    }

    @Test fun completedNewestFirstAndUndoReturnsOriginalDeadline() {
        val a = task(1, -1, 800)
        val b = task(2, 3)
        val done = listOf(a.copy(completedAt = 30), b.copy(completedAt = 20))
        val state = agenda(done, noon, zone)
        assertTrue(state.sections.isEmpty())
        assertEquals(listOf(1L, 2L), state.finished.map { it.task.id })
        val restored = state.finished.first().task.copy(completedAt = null)
        assertEquals(a, restored)
        assertEquals(Group.OVERDUE, groupAt(restored, noon))
    }

    @Test fun validationAndEditing() {
        assertNull(Draft(title = " \t \u00a0 ").normalized(4))
        val a = Draft(title = "  Сдать ЛР №6  ", subject = "  Базы данных  ", day = day).normalized(50)!!
        assertEquals("Сдать ЛР №6", a.title)
        assertEquals("Базы данных", a.subject)
        val b = Draft(a.copy(id = 3, completedAt = 65), day = day + 1, minute = 800, subject = " ").normalized(80)!!
        assertEquals(3L, b.id)
        assertEquals(65L, b.completedAt)
        assertEquals(50L, b.createdAt)
        assertEquals("", b.subject)
        assertEquals(day + 1, b.dueDay)
        assertEquals(800, b.dueMinute)
        assertNull(Draft(b, minute = null).normalized(100)!!.dueMinute)
    }

    @Test fun localDeadlineFollowsTimeZone() {
        val timed = listOf(task(1, minute = 720))
        assertEquals(Group.TODAY, agenda(timed, noon, ZoneOffset.UTC).sections.single().group)
        assertEquals(Group.OVERDUE, agenda(timed, noon, zone).sections.single().group)
    }

    @Test fun daylightSavingGapAndShortDay() {
        val berlin = ZoneId.of("Europe/Berlin")
        val item = task(1).copy(dueDay = LocalDate.of(2026, 3, 29).toEpochDay())
        assertEquals(Instant.parse("2026-03-29T22:00:00Z"), expiresAt(item, berlin))
        assertEquals(Instant.parse("2026-03-29T01:00:00Z"), expiresAt(item.copy(dueMinute = 150), berlin))
    }

    @Test fun fiveHundredEntriesAreKeptAndSorted() {
        val tasks = (1L..500L).map { task(it, (it % 11) - 5, (1439 - it).toInt()) }
        val state = agenda(tasks, noon, zone)
        val rows = state.sections.flatMap { it.items }.map { it.task }
        assertEquals(500, rows.map { it.id }.toSet().size)
        assertEquals(tasks.sortedWith(compareBy({ it.dueDay }, { it.dueMinute })), rows)
    }
}
