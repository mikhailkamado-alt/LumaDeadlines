package ru.luma.deadlines

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/** dueDay is a local epoch day, dueMinute is minutes after local midnight.
 * Created/completed are absolute instants in Unix milliseconds. */
@Entity(tableName = "tasks")
data class Task(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val subject: String,
    val dueDay: Long,
    val dueMinute: Int?,
    val createdAt: Long,
    val completedAt: Long? = null,
)

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY id")
    fun observe(): Flow<List<Task>>

    @Insert
    suspend fun insert(task: Task): Long

    // Editing a deadline never changes the completion or creation timestamp.
    @Query("""UPDATE tasks SET title=:title, subject=:subject,
              dueDay=:day, dueMinute=:minute WHERE id=:id""")
    suspend fun edit(id: Long, title: String, subject: String, day: Long, minute: Int?): Int

    @Query("DELETE FROM tasks WHERE id=:id")
    suspend fun delete(id: Long): Int

    @Query("UPDATE tasks SET completedAt=:now WHERE id=:id AND completedAt IS NULL")
    suspend fun finish(id: Long, now: Long): Int

    // A stale Undo cannot undo a more recent completion of the same task.
    @Query("UPDATE tasks SET completedAt=NULL WHERE id=:id AND completedAt=:stamp")
    suspend fun restore(id: Long, stamp: Long): Int
}

@Database(entities = [Task::class], version = 1, exportSchema = true)
abstract class TaskDatabase : RoomDatabase() {
    abstract fun tasks(): TaskDao

    companion object {
        @Volatile private var instance: TaskDatabase? = null

        fun get(context: Context): TaskDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext, TaskDatabase::class.java, "deadlines.db"
            ).build().also { instance = it }
        }
    }
}

data class Draft(
    val editing: Task? = null,
    val title: String = editing?.title.orEmpty(),
    val subject: String = editing?.subject.orEmpty(),
    val day: Long = editing?.dueDay ?: LocalDate.now().toEpochDay(),
    val minute: Int? = editing?.dueMinute,
    val titleError: Boolean = false,
    val message: String? = null,
    val busy: Boolean = false
) {
    fun normalized(now: Long): Task? {
        val name = title.trim()
        if (name.isEmpty()) return null
        return Task(
            id = editing?.id ?: 0L, title = name, subject = subject.trim(),
            dueDay = day, dueMinute = minute,
            createdAt = editing?.createdAt ?: now, completedAt = editing?.completedAt
        )
    }
}
