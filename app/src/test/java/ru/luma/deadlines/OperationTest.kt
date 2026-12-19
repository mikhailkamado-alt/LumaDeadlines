package ru.luma.deadlines

import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class OperationTest {
    private val now = 1797490000123L
    private val task = Task(1, "Лабораторная", "Программирование", 20804, 1080, now-2000,
        priority = 1, pinned = true, repeat = 1, description = "Вариант 2", reminder = 15)
    private val records = mutableMapOf(1L to task)
    // Only the synchronous operations used by the pure transaction rules are needed here.
    private val dao = Proxy.newProxyInstance(TaskDao::class.java.classLoader,
        arrayOf(TaskDao::class.java)) { _, method, args ->
        when (method.name) {
            "insert" -> {
                val id = (records.keys.maxOrNull() ?: 0L) + 1
                records[id] = (args[0] as Task).copy(id = id)
                id
            }
            "child" -> records.values.find { it.parent == args[0] }
            "update" -> { val t = args[0] as Task; records[t.id] = t; 1 }
            "remove" -> { records.remove((args[0] as Task).id); 1 }
            else -> error(method.name)
        }
    } as TaskDao

    @Test fun undoRemovesOnlyTheUntouchedSuccessor() {
        val done = dao.changeStatus(task, now)
        assertEquals(2, records.size)
        val child = records.getValue(2)
        assertEquals(task.uid, child.parent)
        assertEquals(task.description, child.description)
        assertEquals(task.reminder, child.reminder)
        assertNull(done.alarmAt)
        val original = dao.changeStatus(done, now + 40)
        assertEquals(1, records.size)
        assertEquals(task.dueDay, original.dueDay)
        assertNull(original.completedAt)
    }
    @Test fun recheckingDoesNotDuplicateEditedChild() {
        val done = dao.changeStatus(task, now)
        val edited = records.getValue(2).copy(changedAt = now + 100, title = "Изменено")
        dao.update(edited)
        val restored = dao.changeStatus(done, now + 200)
        dao.changeStatus(restored, now + 300)
        assertEquals(2, records.size)
        assertEquals(edited, records.getValue(2))
    }
    @Test fun binPreservesCompletionAndCannotEraseAnActiveRecord() {
        dao.modify(task, Operation.ERASE, now, 0, null)
        assertEquals(1, records.size)
        val done = dao.changeStatus(task, now)
        dao.modify(done, Operation.TRASH, now+10, 0, null)
        val deleted = records.getValue(1)
        assertNull(deleted.alarmAt)
        dao.modify(deleted, Operation.RESTORE, now+30, 0, null)
        assertEquals(now, records.getValue(1).completedAt)
        assertEquals(task.dueMinute, records.getValue(1).dueMinute)
        assertNull(records.getValue(1).deletedAt)
    }
    @Test fun movingKeepsOtherFieldsAndReplans() {
        dao.modify(task, Operation.MOVE, now, 0, Move(20809,null,true,7))
        val moved = records.getValue(1)
        assertEquals(task.dueDay+7, moved.dueDay)
        assertEquals(task.dueMinute, moved.dueMinute)
        assertEquals(task.description,moved.description)
        assertEquals(moved.notifyAt(),moved.alarmAt)
        dao.modify(moved,Operation.MOVE,now+1,0,Move(20810,null))
        assertNull(records.getValue(1).dueMinute)
    }
}
