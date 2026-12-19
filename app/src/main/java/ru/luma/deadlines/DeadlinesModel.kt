package ru.luma.deadlines

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate

data class Board(val data: Agenda? = null, val failed: Boolean = false)
data class Notice(val text: String, val undo: Task? = null)

@OptIn(ExperimentalCoroutinesApi::class)
class DeadlinesModel(application: Application) : AndroidViewModel(application) {
    private val dao by lazy { TaskDatabase.get(application).tasks() }
    private val retries = MutableStateFlow(0)
    private val clock = MutableStateFlow(0)
    private val editing = MutableStateFlow<Draft?>(null)
    private val messages = Channel<Notice>(Channel.CONFLATED)
    private val pending = mutableSetOf<Long>()
    private val completed = MutableStateFlow(false)

    val draft = editing.asStateFlow()
    val notices = messages.receiveAsFlow()
    val showCompleted = completed.asStateFlow()

    // While the screen is stopped there is no timer, polling or database observation.
    val board = retries.flatMapLatest {
        flow { emitAll(dao.observe()) }
            .combine(clock) { tasks, _ -> tasks }
            .transformLatest { tasks ->
                while (true) {
                    val current = agenda(tasks, Instant.now(), ZoneId.systemDefault())
                    emit(Board(current))
                    val remaining = current.nextChange.toEpochMilli() - System.currentTimeMillis()
                    delay(remaining.coerceAtLeast(1L))
                }
            }
            .catch { error ->
                Log.e("Deadlines", "Database read failed", error)
                emit(Board(failed = true))
            }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), Board())

    fun refreshClock() { clock.update { it + 1 } }
    fun retry() { retries.update { it + 1 } }
    fun selectTab(done: Boolean) { completed.value = done }

    fun open(task: Task? = null) {
        if (editing.value == null && task?.id !in pending) editing.value = Draft(task)
    }

    fun close() {
        if (editing.value?.busy != true) editing.value = null
    }

    fun change(transform: (Draft) -> Draft) {
        val form = editing.value ?: return
        if (!form.busy) editing.value = transform(form).copy(message = null)
    }

    fun quickDate(offset: Long) {
        change { it.copy(day = LocalDate.now().plusDays(offset).toEpochDay()) }
        refreshClock()
    }

    fun save() {
        val form = editing.value ?: return
        if (form.busy) return
        val task = form.normalized(System.currentTimeMillis())
        if (task == null) {
            editing.value = form.copy(titleError = true, message = null)
            return
        }
        commit(form, "Не удалось сохранить задание. Проверьте свободное место и повторите попытку.") {
            if (form.editing == null) {
                dao.insert(task)
            } else {
                check(dao.edit(task.id, task.title, task.subject, task.dueDay, task.dueMinute) == 1)
            }
        }
    }

    fun delete() {
        val form = editing.value ?: return
        val task = form.editing ?: return
        if (!form.busy) commit(form, "Не удалось удалить задание. Попробуйте ещё раз.") {
            check(dao.delete(task.id) == 1)
        }
    }

    private fun commit(form: Draft, errorText: String, operation: suspend () -> Unit) {
        // Set the guard on the UI thread, before the first suspension point.
        editing.value = form.copy(busy = true, message = null)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { operation() }
                if (form.editing == null) selectTab(false)
                editing.value = null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Log.e("Deadlines", "Write failed", error)
                editing.value = form.copy(busy = false, message = errorText)
            }
        }
    }

    fun toggle(task: Task) {
        if (!pending.add(task.id)) return
        val mark = task.completedAt ?: System.currentTimeMillis()
        viewModelScope.launch {
            try {
                val changed = withContext(Dispatchers.IO) {
                    if (task.completedAt == null) dao.finish(task.id, mark)
                    else dao.restore(task.id, mark)
                }
                if (changed > 0) {
                    if (task.completedAt == null) {
                        messages.trySend(Notice("Задание выполнено", task.copy(completedAt = mark)))
                    } else {
                        // Also dismiss an outstanding Undo for a manually restored task.
                        messages.trySend(Notice(""))
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Log.e("Deadlines", "Status change failed", error)
                messages.trySend(Notice("Не удалось изменить статус. Повторите попытку."))
            } finally {
                pending.remove(task.id)
            }
        }
    }
}
