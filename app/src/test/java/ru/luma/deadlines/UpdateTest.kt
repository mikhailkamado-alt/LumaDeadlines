package ru.luma.deadlines

import org.junit.Assert.*
import org.junit.Test
import java.time.*
import java.io.StringWriter
import java.util.UUID

class UpdateTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private val base = LocalDate.of(2026, 12, 17)
    private val day = base.toEpochDay()
    private val now = base.atTime(15, 30).atZone(zone).toInstant()
    private val ms = now.toEpochMilli()
    private val sample = Task(1, "ЛР №6", "Базы данных", day, 1080, ms-60000)
    private fun on(date: String) = LocalDate.parse(date).toEpochDay()

    @Test fun pinnedOnlyOnceAndActualColor() {
        val t = sample.copy(pinned = true, dueDay = day-1)
        val a = agenda(listOf(t), now, zone)
        assertEquals(Group.PINNED, a.sections.single().group)
        assertEquals(Group.OVERDUE, a.sections.single().items.single().group)
    }
    @Test fun orderIsDeadlineThenPriorityThenCreation() {
        val items = listOf(sample.copy(priority = -1), sample.copy(id=2,priority=1),
            sample.copy(id=3,priority=1,createdAt=1), sample.copy(id=4,dueMinute=1070),
            sample.copy(id=5,dueMinute=null,priority=1),sample.copy(id=6,dueDay=day+1,dueMinute=15))
        val rows = agenda(items,now,zone).sections.flatMap { it.items }
        assertEquals(listOf(4L,3L,2L,1L,5L,6L),rows.map { it.task.id })
    }
    @Test fun countdownAndDeclensions() {
        val r = agenda(listOf(sample),now,zone).sections.single().items.first()
        assertEquals("Осталось 2 ч 30 мин",countdown(r,day,ms))
        assertEquals("11 дней",daysText(11))
        assertEquals("21 день",daysText(21))
        assertEquals("23 дня",daysText(23))
        assertEquals("Через 3 дня",countdown(r.copy(task=sample.copy(dueDay=day+3)),day,ms))
    }
    @Test fun relativeAndWallTimeAlarms() {
        assertNull(sample.notifyAt(zone))
        assertEquals(ms + 90*60000,sample.copy(reminder=60).notifyAt(zone))
        assertEquals(localInstant(day+1, 0, zone),sample.copy(reminder=0,dueMinute=null).notifyAt(zone))
        assertEquals(ms,sample.copy(reminder=-1,customDay=day,customMinute=930).notifyAt(zone))
        assertNull(sample.copy(reminder=15,completedAt=ms).notifyAt(zone))
        assertNull(sample.copy(reminder=15,deletedAt=ms).notifyAt(zone))
    }
    @Test fun quietWrapAndBoundaries() {
        val p = Prefs(quiet=true)
        assertTrue(p.isQuiet(1380))
        assertTrue(p.isQuiet(0))
        assertFalse(p.isQuiet(480))
        assertFalse(p.copy(quiet=false).isQuiet(0))
        assertTrue(p.copy(start=300,end=400).isQuiet(300))
        assertFalse(p.copy(start=300,end=400).isQuiet(400))
    }
    @Test fun monthlyKeepsAnchor() {
        for ((year, feb) in listOf(2027 to 28, 2028 to 29)) {
            val t = sample.copy(dueDay=on("$year-01-31"),repeat=3,anchor=31)
            val a = t.successor(ms,zone)!!
            val b = a.successor(ms,zone)!!
            assertEquals(on("$year-02-$feb"),a.dueDay)
            assertEquals(on("$year-03-31"),b.dueDay)
            assertEquals(a.uid,b.parent)
        }
    }
    @Test fun dailySkipsMissedOccurrences() {
        val t = sample.copy(repeat=1, dueDay=day-100, dueMinute=930, reminder=-1, customDay=day-101,
            customMinute=710, pinned=true, description="Заметка")
        val n = t.successor(ms,zone)!!
        assertEquals(day+1,n.dueDay)
        assertEquals(day,n.customDay)
        assertTrue(n.pinned)
        assertEquals(t.description,n.description)
        assertNotEquals(t.uid,n.uid)
        assertEquals(day,t.copy(dueMinute=null).successor(ms,zone)!!.dueDay)
        assertNull(sample.successor(ms,zone))
    }
    @Test fun weeklyPreservesWeekdayAndMinute() {
        val next = sample.copy(repeat=2,dueDay=day-15).successor(ms,zone)!!
        assertEquals(day+6,next.dueDay)
        assertEquals(1080,next.dueMinute)
    }
    @Test fun deletionHidesAndPreventsNextTimer() {
        val t = sample.copy(deletedAt=ms)
        val a = agenda(listOf(t,t.copy(id=2,completedAt=ms)),now,zone)
        assertTrue(a.sections.isEmpty() && a.finished.isEmpty())
        assertEquals("До удаления 7 дней", countdown(TaskRow(t,null,""),day,ms))
    }
    @Test fun txtExcludesBinAndBlankFields() {
        val w = StringWriter()
        writeText(w,Export.ALL,listOf(sample.copy(subject=""),sample.copy(id=2,deletedAt=ms,title="Скрыто")))
        assertTrue("ЛР №6" in w.toString())
        assertFalse("Скрыто" in w.toString() || "Предмет" in w.toString())
    }
    @Test fun scalesAndKeys() {
        for (size in listOf(10,100,500,1000,5000)) {
            val tasks = List(size) { i -> sample.copy(id=i.toLong()+1,dueDay=day+(i%17)-8,
                dueMinute=if (i%6==0) null else (i*37)%1440, priority=i%3-1,pinned=i%17==0) }
            val a = agenda(tasks,now,zone)
            assertEquals(size,a.sections.flatMap { it.items }.map { it.task.id }.distinct().size)
            for (s in a.sections) assertTrue(s.items.zipWithNext().all { (x,y) -> byDeadline.compare(x.task,y.task) <= 0 })
        }
    }
}
