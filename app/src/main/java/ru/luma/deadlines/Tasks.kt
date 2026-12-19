package ru.luma.deadlines

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Callable

// Local epoch days and minutes from midnight are wall times. Other timestamps are Unix ms.
@Entity(tableName = "tasks", indices = [
    Index("uid", unique = true), Index("parent", unique = true), Index("alarmAt"),
    Index("deletedAt", "completedAt", "dueDay"), Index("dueDay")
])
data class Task(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String, val subject: String, val dueDay: Long, val dueMinute: Int?,
    val createdAt: Long, val completedAt: Long? = null,
    val uid: String = UUID.randomUUID().toString(),
    val category: String = "", val description: String = "",
    val priority: Int = 0, val pinned: Boolean = false,
    val repeat: Int = 0, val anchor: Int = 0, val parent: String? = null,
    val reminder: Int? = null, val customDay: Long? = null, val customMinute: Int? = null,
    val alarmAt: Long? = null, val deletedAt: Long? = null, val changedAt: Long = createdAt
)

@Entity(tableName = "preferences")
data class Prefs(
    @PrimaryKey val id: Int = 1,
    val morning: Boolean = false, val am: Int = 540,
    val evening: Boolean = false, val pm: Int = 1200,
    val quiet: Boolean = false, val start: Int = 1380, val end: Int = 480,
    val lastAm: Long? = null, val lastPm: Long? = null
)

// Keep notes out of list and calendar cursors. Writes always re-read the full record.
private const val CARD = """SELECT id,title,subject,dueDay,dueMinute,createdAt,completedAt,
 uid,category,'' AS description,priority,pinned,repeat,anchor,parent,reminder,customDay,
 customMinute,alarmAt,deletedAt,changedAt FROM tasks """
private const val ACTIVE = "deletedAt IS NULL AND completedAt IS NULL"
private const val ORDER = " ORDER BY dueDay, IFNULL(dueMinute,1440), priority DESC, createdAt, id"

@Dao
interface TaskDao {
    @Query(CARD + "WHERE " + ACTIVE) fun active(): Flow<List<Task>>
    @Query(CARD + "WHERE deletedAt IS NULL AND completedAt IS NOT NULL") fun completed(): Flow<List<Task>>
    @Query(CARD + "WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC") fun trash(): Flow<List<Task>>
    @Query(CARD + "WHERE deletedAt IS NULL AND dueDay BETWEEN :first AND :last")
    fun month(first: Long, last: Long): Flow<List<Task>>
    @Query("SELECT * FROM tasks WHERE id=:id") fun one(id: Long): Task?
    @Query("SELECT * FROM tasks WHERE id IN (:ids)") fun find(ids: List<Long>): List<Task>
    @Query("SELECT * FROM tasks WHERE parent=:uid") fun child(uid: String): Task?
    @Query("SELECT * FROM tasks ORDER BY id") fun all(): List<Task>
    @Query("SELECT uid FROM tasks") fun uids(): List<String>
    @Insert fun insert(task: Task): Long
    @Insert fun insert(tasks: List<Task>)
    @Update fun update(task: Task): Int
    @Delete fun remove(task: Task): Int
    @Query("DELETE FROM tasks WHERE deletedAt <= :cutoff") fun purge(cutoff: Long)
    @Query("DELETE FROM tasks") fun wipe()
    @Query("SELECT MIN(deletedAt) FROM tasks") fun firstDeleted(): Long?
    @Query("SELECT * FROM preferences LIMIT 1") fun settings(): Prefs?
    @Query("SELECT * FROM preferences LIMIT 1") fun watchPrefs(): Flow<Prefs?>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(prefs: Prefs)
    @Query(CARD + "WHERE " + ACTIVE + ORDER + " LIMIT :limit") fun nearest(limit: Int): List<Task>
    @Query("SELECT COUNT(*) FROM tasks WHERE " + ACTIVE) fun count(): Int
    @Query("SELECT COUNT(*) FROM tasks WHERE deletedAt IS NULL AND completedAt>=:start AND completedAt<:end")
    fun doneCount(start: Long, end: Long): Int
    @Query(CARD + "WHERE " + ACTIVE + " AND dueDay<=:toDay") fun upcoming(toDay: Long): List<Task>
    @Query("SELECT MIN(dueMinute) FROM tasks WHERE " + ACTIVE + " AND dueDay=:day AND dueMinute>:minute")
    fun nextMinute(day: Long, minute: Int): Int?
    @Query("SELECT MIN(alarmAt) FROM tasks") fun firstAlarm(): Long?
    @Query(CARD + "WHERE alarmAt <= :now") fun dueAlarms(now: Long): List<Task>
    @Query(CARD + "WHERE " + ACTIVE + " AND reminder IS NOT NULL") fun reminders(): List<Task>
    @Query("UPDATE tasks SET alarmAt=:at WHERE id=:id") fun setAlarm(id: Long, at: Long?)
}

val upgrade1 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE tasks_v2 (
          id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, subject TEXT NOT NULL,
          dueDay INTEGER NOT NULL, dueMinute INTEGER, createdAt INTEGER NOT NULL, completedAt INTEGER,
          uid TEXT NOT NULL, category TEXT NOT NULL, description TEXT NOT NULL,
          priority INTEGER NOT NULL, pinned INTEGER NOT NULL, repeat INTEGER NOT NULL, anchor INTEGER NOT NULL,
          parent TEXT, reminder INTEGER, customDay INTEGER, customMinute INTEGER, alarmAt INTEGER,
          deletedAt INTEGER, changedAt INTEGER NOT NULL)""")
        db.execSQL("""INSERT INTO tasks_v2 SELECT id,title,subject,dueDay,dueMinute,createdAt,completedAt,
          lower(hex(randomblob(16))),'','',0,0,0,0,NULL,NULL,NULL,NULL,NULL,NULL,createdAt FROM tasks""")
        db.execSQL("DROP TABLE tasks")
        db.execSQL("ALTER TABLE tasks_v2 RENAME TO tasks")
        db.execSQL("CREATE UNIQUE INDEX index_tasks_uid ON tasks(uid)")
        db.execSQL("CREATE UNIQUE INDEX index_tasks_parent ON tasks(parent)")
        db.execSQL("CREATE INDEX index_tasks_alarmAt ON tasks(alarmAt)")
        db.execSQL("CREATE INDEX index_tasks_dueDay ON tasks(dueDay)")
        db.execSQL("CREATE INDEX index_tasks_deletedAt_completedAt_dueDay ON tasks(deletedAt,completedAt,dueDay)")
        db.execSQL("""CREATE TABLE preferences (id INTEGER NOT NULL PRIMARY KEY, morning INTEGER NOT NULL,
          am INTEGER NOT NULL, evening INTEGER NOT NULL, pm INTEGER NOT NULL, quiet INTEGER NOT NULL,
          start INTEGER NOT NULL, end INTEGER NOT NULL, lastAm INTEGER, lastPm INTEGER)""")
    }
}

@Database(entities = [Task::class, Prefs::class], version = 2, exportSchema = true)
abstract class TaskDatabase : RoomDatabase() {
    abstract fun tasks(): TaskDao
    fun <T> write(block: TaskDao.() -> T): T = runInTransaction(Callable { tasks().block() })

    companion object {
        @Volatile private var instance: TaskDatabase? = null
        fun get(context: Context): TaskDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, TaskDatabase::class.java, "deadlines.db")
                .addMigrations(upgrade1).build().also { instance = it }
        }
    }
}

val categories = listOf("Лабораторная работа", "Практическая работа", "Домашнее задание",
    "Контрольная работа", "Самостоятельная работа", "Курсовая работа", "Реферат", "Доклад",
    "Презентация", "Семинар", "Экзамен", "Зачёт", "Другое")
val priorities = listOf("Низкий", "Обычный", "Высокий")
val frequencies = listOf("Нет", "Каждый день", "Каждую неделю", "Каждый месяц")
val reminders = linkedMapOf<Int?, String>(null to "Нет", 0 to "В срок", 15 to "За 15 минут",
    30 to "За 30 минут", 60 to "За 1 час", 180 to "За 3 часа", 360 to "За 6 часов",
    720 to "За 12 часов", 1440 to "За 1 день", 2880 to "За 2 дня", 4320 to "За 3 дня", -1 to "Своя дата и время")

data class Draft(
    val editing: Task? = null,
    val title: String = editing?.title.orEmpty(),
    val subject: String = editing?.subject.orEmpty(),
    val day: Long = editing?.dueDay ?: LocalDate.now().toEpochDay(),
    val minute: Int? = editing?.dueMinute,
    val category: String = editing?.category.orEmpty(),
    val description: String = editing?.description.orEmpty(),
    val priority: Int = editing?.priority ?: 0,
    val pinned: Boolean = editing?.pinned ?: false,
    val repeat: Int = editing?.repeat ?: 0,
    val reminder: Int? = editing?.reminder,
    val customDay: Long? = editing?.customDay,
    val customMinute: Int? = editing?.customMinute,
    val titleError: Boolean = false, val message: String? = null, val busy: Boolean = false
) {
    fun normalized(now: Long): Task? {
        val name = title.trim()
        if (name.isEmpty()) return null
        return (editing ?: Task(title = name, subject = "", dueDay = day, dueMinute = minute, createdAt = now))
            .copy(title = name, subject = subject.trim(), dueDay = day, dueMinute = minute,
                priority = priority, pinned = pinned, category = category, description = description.trim(),
                repeat = repeat, reminder = reminder, customDay = customDay.takeIf { reminder == -1 },
                customMinute = customMinute.takeIf { reminder == -1 }, changedAt = now,
                anchor = if (repeat != 3) 0 else if (editing?.dueDay == day && editing.anchor > 0) editing.anchor
                         else LocalDate.ofEpochDay(day).dayOfMonth)
    }
}
