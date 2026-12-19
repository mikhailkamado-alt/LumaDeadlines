package ru.luma.deadlines

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.time.*

enum class Page { ACTIVE, DONE, TRASH, CALENDAR }
data class Route(val page: Page = Page.ACTIVE, val day: Long = 0)
data class Board(val data: Agenda? = null, val failed: Boolean = false,
    val route: Route = Route(), val dots: Map<Long, Set<Group?>> = emptyMap(),
    val extra: List<TaskRow> = emptyList()) {
    fun rows() = when (route.page) {
        Page.ACTIVE -> data?.sections?.flatMap { it.items }.orEmpty()
        Page.DONE -> data?.finished.orEmpty()
        else -> extra
    }
}
data class Notice(val text: String, val undo: Task? = null)

@OptIn(ExperimentalCoroutinesApi::class)
class DeadlinesModel(private val app: Application) : AndroidViewModel(app) {
    private val db by lazy { TaskDatabase.get(app) }
    private val dao get() = db.tasks()
    private val retries = MutableStateFlow(0)
    val clock = MutableStateFlow(0)
    private val editing = MutableStateFlow<Draft?>(null)
    private val messages = Channel<Notice>(Channel.CONFLATED)
    private val pending = mutableSetOf<Long>()
    val route = MutableStateFlow(Route())
    val draft = editing.asStateFlow()
    val notices = messages.receiveAsFlow()
    val preview = MutableStateFlow<Backup?>(null)
    val transferring = MutableStateFlow(false)
    private var opening = false
    val prefs = flow { emitAll(dao.watchPrefs()) }.map { it ?: Prefs() }
        .catch { emit(Prefs()) }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Prefs())

    private fun source(r: Route) = when (r.page) {
        Page.ACTIVE -> dao.active()
        Page.DONE -> dao.completed()
        Page.TRASH -> dao.trash()
        Page.CALENDAR -> {
            val m = YearMonth.from(LocalDate.ofEpochDay(r.day))
            dao.month(m.atDay(1).toEpochDay(), m.atEndOfMonth().toEpochDay())
        }
    }

    val board = combine(route, retries) { r, _ -> r }.flatMapLatest { r ->
        flow { emitAll(source(r)) }.distinctUntilChanged().combine(clock) { tasks, _ -> tasks }.transformLatest { tasks ->
            while (true) {
                val now = Instant.now()
                val a = agenda(tasks, now, ZoneId.systemDefault())
                val page = when (r.page) {
                    Page.TRASH -> Board(a, route = r, extra = tasks.filter {
                        it.deletedAt!! + WEEK > now.toEpochMilli()
                    }.map { TaskRow(it, null, exactDay(it)) })
                    Page.CALENDAR -> {
                        val all = a.sections.flatMap { it.items } + a.finished
                        Board(a, route = r, dots = all.groupBy { it.task.dueDay }
                            .mapValues { (_, rows) -> rows.mapTo(mutableSetOf()) { it.group } },
                            extra = all.filter { it.task.dueDay == r.day }.sortedWith(compareBy(byDeadline) { it.task }))
                    }
                    else -> Board(a, route = r)
                }
                emit(page)
                val expiry = page.extra.lastOrNull()?.task?.deletedAt?.plus(WEEK) ?: Long.MAX_VALUE
                delay((minOf(expiry, a.nextChange.toEpochMilli()) - System.currentTimeMillis()).coerceAtLeast(1L))
            }
        }.catch { e ->
            Log.e("Deadlines", "Read failed", e)
            emit(Board(failed = true, route = r))
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Board())

    fun refreshClock() { clock.update { it + 1 } }
    fun retry() { retries.update { it + 1 } }
    fun go(page: Page, day: Long = 0) { route.value = Route(page, day) }
    fun say(text: String) { messages.trySend(Notice(text)) }
    fun open(task: Task? = null) {
        if (task != null) return edit(task.id)
        if (editing.value != null || opening) return
        val r = route.value
        editing.value = Draft(day = if (r.page == Page.CALENDAR) r.day else today())
    }
    fun edit(id: Long) {
        if (opening || editing.value != null || id in pending) return
        opening = true
        viewModelScope.launch {
            try {
                val t = withContext(Dispatchers.IO) { dao.one(id) }
                if (t != null && t.deletedAt == null) editing.value = Draft(t)
                else say("Задание недоступно")
            } catch (e: Exception) { say("Не удалось открыть задание") }
            finally { opening = false }
        }
    }
    fun close() { if (editing.value?.busy != true) editing.value = null }
    fun change(transform: (Draft) -> Draft) {
        val form = editing.value ?: return
        if (!form.busy) editing.value = transform(form).copy(message = null)
    }
    fun quickDate(offset: Long) = change { it.copy(day = today() + offset) }
    fun delete() = save(true)
    fun save(delete: Boolean = false) {
        val form = editing.value ?: return
        if (form.busy || transferring.value) return
        val now = System.currentTimeMillis()
        val task = if (delete) form.editing?.copy(deletedAt = now, changedAt = now) else form.normalized(now)
        if (task == null) {
            editing.value = form.copy(titleError = true, message = null)
            return
        }
        if (task.title.length > 2000 || task.subject.length > 2000 || task.description.length > 100000) {
            editing.value = form.copy(message = "Сократите название и предмет до 2 000 знаков, описание до 100 000.")
            return
        }
        editing.value = form.copy(busy = true, message = null)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    db.write {
                        if (form.editing == null) insert(task.plan(now))
                        else {
                            // A reminder may have fired while the editor was open.
                            check(one(task.id)?.copy(alarmAt = form.editing.alarmAt) == form.editing)
                            check(update(task.plan(now)) == 1)
                        }
                    }
                    Planner.cancelPosted(app, listOf(task.id))
                    Planner.sync(app)
                }
                if (form.editing == null && route.value.page == Page.DONE) go(Page.ACTIVE)
                if (route.value.page == Page.CALENDAR && !delete) go(Page.CALENDAR, task.dueDay)
                editing.value = null
                if (delete) say("Перемещено в корзину")
                else if (task.notifyAt()?.let { it <= now } == true) say("Время напоминания уже прошло")
            } catch (e: Exception) {
                Log.e("Deadlines", "Save failed", e)
                editing.value = form.copy(message = "Не удалось сохранить изменения. Проверьте свободное место и повторите попытку.")
            }
        }
    }
    fun toggle(task: Task) = applyTo(listOf(task), Operation.STATUS)
    fun applyTo(tasks: List<Task>, op: Operation, priority: Int = 0, move: Move? = null) {
        if (tasks.isEmpty() || transferring.value || tasks.any { it.id in pending }) return
        val ids = tasks.associateBy { it.id }
        pending.addAll(ids.keys)
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    db.write {
                        ids.keys.chunked(96).forEach { batch ->
                            val rows = find(batch)
                            check(rows.size == batch.size)
                            for (t in rows) {
                                val expected = ids.getValue(t.id)
                                check(t.uid == expected.uid && t.completedAt == expected.completedAt &&
                                    t.deletedAt == expected.deletedAt)
                                modify(t, op, now, priority, move)
                            }
                        }
                    }
                    Planner.cancelPosted(app, ids.keys)
                    Planner.sync(app)
                }
                when {
                    op == Operation.STATUS && tasks.size == 1 && tasks.first().completedAt == null ->
                        messages.trySend(Notice("Задание выполнено", tasks.first().copy(completedAt = now)))
                    op == Operation.TRASH -> say("Перемещено в корзину")
                    op == Operation.ERASE -> say("Удалено навсегда")
                    op == Operation.RESTORE -> say("Восстановлено")
                    op == Operation.MOVE -> say("Срок изменён")
                    tasks.size > 1 -> say("Изменено заданий · ${tasks.size}")
                    else -> say("")
                }
            } catch (e: Exception) {
                Log.e("Deadlines", "Change failed", e)
                say("Не удалось изменить задание. Обновите список и повторите попытку.")
            } finally { pending.removeAll(ids.keys) }
        }
    }

    fun configure(p: Prefs) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                db.write {
                    val old = settings()
                    put(p.copy(lastAm = old?.lastAm, lastPm = old?.lastPm))
                }
                Planner.sync(app)
            } catch (e: Exception) { say("Не удалось сохранить настройки") }
        }
    }
    private fun transfer(block: () -> Unit) {
        if (!transferring.compareAndSet(false, true)) return
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { block() } }
            catch (e: Exception) {
                Log.w("Deadlines", "Transfer failed", e)
                say("Не удалось обработать файл. Проверьте формат, доступ и свободное место.")
            } finally { transferring.value = false }
        }
    }
    fun export(uri: Uri, kind: Export, ids: Set<Long>) = transfer {
        val items = if (kind == Export.SELECTED) ids.chunked(500).flatMap { dao.find(it) } else dao.all()
        app.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter(Charsets.UTF_8).use {
            if (kind == Export.BACKUP) Backup(items, dao.settings() ?: Prefs()).write(it)
            else writeText(it, kind, items)
        }
        say("Файл сохранён")
    }
    fun read(uri: Uri) = transfer {
        preview.value = app.contentResolver.openInputStream(uri)!!.use { readBackup(it) }
    }
    fun restore(replace: Boolean) {
        val data = preview.value ?: return
        transfer {
            val count = db.write { importData(data, replace) }
            preview.value = null
            if (replace) Planner.clearPosted(app)
            Planner.sync(app)
            say("Добавлено заданий · $count")
        }
    }
}
