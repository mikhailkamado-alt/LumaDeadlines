package ru.luma.deadlines

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalView
import android.view.HapticFeedbackConstants
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collectLatest
import java.time.LocalDate
import kotlin.math.roundToInt
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun DeadlinesScreen(model: DeadlinesModel) {
    val board by model.board.collectAsStateWithLifecycle()
    val nav by model.route.collectAsStateWithLifecycle()
    val tick by model.clock.collectAsStateWithLifecycle()
    val prefs by model.prefs.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val page = nav.page
    val isTrash = page == Page.TRASH
    val isCalendar = page == Page.CALENDAR
    val main = !isTrash && !isCalendar
    val data = board.data
    val today = data?.day ?: today()
    var pulse by remember { mutableStateOf<Offset?>(null, neverEqualPolicy()) }
    var selecting by remember(page) { mutableStateOf(false) }
    var selected by remember(page) { mutableStateOf(emptySet<Long>()) }
    var dialog by remember { mutableStateOf("") }
    var targets by remember { mutableStateOf(emptyList<Task>()) }
    val close = { dialog = "" }
    val stop = { selecting = false; selected = emptySet<Long>() }
    val leave = { if (selecting) stop() else model.go(Page.ACTIVE) }
    BackHandler(enabled = selecting || !main, onBack = leave)
    fun choose(t: Task) { selected = if (t.id in selected) selected - t.id else selected + t.id }
    fun request(mode: String, tasks: List<Task>) { targets = tasks; dialog = mode }
    fun run(op: Operation, priority: Int = 0, move: Move? = null) {
        model.applyTo(targets, op, priority, move)
        stop()
        close()
    }
    LaunchedEffect(model) {
        model.notices.collectLatest { message ->
            if (message.text.isBlank()) return@collectLatest
            val result = snackbar.showSnackbar(message.text, if (message.undo != null) "Отменить" else null,
                duration = if (message.undo != null) SnackbarDuration.Long else SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) message.undo?.let(model::toggle)
        }
    }
    val owner = LocalLifecycleOwner.current
    // State is read only inside visible countdown labels.
    val minute = produceState(System.currentTimeMillis(), owner, tick, data?.nextChange) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = System.currentTimeMillis()
                value = now
                delay(60000 - now % 60000)
            }
        }
    }
    val activeScroll = rememberLazyListState()
    val doneScroll = rememberLazyListState()
    val otherScroll = rememberLazyListState()
    val scroll = when (page) { Page.ACTIVE -> activeScroll; Page.DONE -> doneScroll; else -> otherScroll }
    LaunchedEffect(page) { if (!main) otherScroll.scrollToItem(0) }
    LaunchedEffect(board, selecting) {
        if (selecting) selected = selected.intersect(board.rows().mapTo(hashSetOf()) { it.task.id })
    }
    val small = LocalConfiguration.current.screenHeightDp < 450
    val large = LocalDensity.current.fontScale > 1.25f
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing)
            .widthIn(max = 630.dp).fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(horizontal = 15.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = if (small) 0.dp else 13.dp, bottom = if (small) 2.dp else 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (!main || selecting) IconTap(Glyph.BACK, "Назад", leave)
                    val title = when {
                        selecting -> "Выбрано · ${selected.size}"
                        isCalendar -> "Календарь"
                        isTrash -> "Корзина"
                        else -> "LumaDeadlines"
                    }
                    val font = when {
                        small || large -> 21
                        selecting -> 23
                        main -> if (LocalConfiguration.current.screenWidthDp < 355) 22 else 26
                        else -> 31
                    }
                    val brand = main && !selecting
                    val styledTitle = buildAnnotatedString {
                        if (brand) {
                            withStyle(SpanStyle(color = Bright)) { append("Luma") }
                            withStyle(SpanStyle(color = Quiet)) { append("Deadlines") }
                        } else append(title)
                    }
                    Text(styledTitle, Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
                        color = Bright, fontSize = font.sp, lineHeight = (font + 5).sp,
                        fontWeight = FontWeight.Bold, letterSpacing = (-.65).sp,
                        maxLines = if (large) 2 else 1, overflow = TextOverflow.Ellipsis)
                    when {
                        selecting -> IconTap(Glyph.CHECK, "Выбрать все или снять выделение", {
                            val ids = board.rows().mapTo(linkedSetOf()) { it.task.id }
                            selected = if (selected == ids) emptySet() else ids
                        }, Glass.BUTTON)
                        main -> {
                            IconTap(Glyph.CALENDAR, "Календарь", { model.go(Page.CALENDAR, today) }, Glass.BUTTON)
                            IconTap(Glyph.MORE, "Меню", { dialog = "menu" }, Glass.BUTTON)
                        }
                        isCalendar -> IconTap(Glyph.CALENDAR, "Сегодня", { model.go(Page.CALENDAR, today) })
                        isTrash -> IconTap(Glyph.MORE, "Действия с корзиной", { dialog = "bin" })
                    }
                }
                if (main && !selecting) Tabs(page == Page.DONE) { model.go(if (it) Page.DONE else Page.ACTIVE) }
                if (nav == board.route && board.failed) {
                    Spacer(Modifier.height(20.dp))
                    Text("Не удалось открыть список заданий", color = Quiet)
                    GlassButton("Повторить", model::retry)
                } else if (data != null && board.route == nav) {
                    val empty = when (page) {
                        Page.ACTIVE -> data.sections.isEmpty()
                        Page.DONE -> data.finished.isEmpty()
                        else -> board.extra.isEmpty()
                    }
                    val card: @Composable (TaskRow, Modifier) -> Unit = { row, modifier ->
                        val t = row.task
                        TaskCard(row, modifier, minute, data.day, selecting, t.id in selected,
                            edit = { if (selecting) choose(t) else if (isTrash) request("recover", listOf(t)) else model.open(t) },
                            reschedule = { request("move", listOf(t)) },
                            trash = { request("delete", listOf(t)) },
                            toggle = { center ->
                                if (selecting) choose(t)
                                else if (isTrash) request("recover", listOf(t))
                                else {
                                    if (t.completedAt == null && center != Offset.Zero) pulse = center
                                    model.toggle(t)
                                }
                            })
                    }
                    LazyColumn(Modifier.fillMaxSize(), state = scroll,
                        contentPadding = PaddingValues(bottom = if (large) 135.dp else 102.dp)) {
                        item("top") { Spacer(Modifier.height(if (page == Page.DONE) 16.dp else 2.dp)) }
                        if (main && !selecting) {
                            item("cover", "cover") {
                                Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)
                                    .height(if (small) 76.dp else 120.dp)
                                    .glass(Glass.CARD, 30.dp).clip(RoundedCornerShape(30.dp)),
                                    contentAlignment = Alignment.Center) {
                                    Image(painterResource(R.drawable.deadlines_cover), contentDescription = null,
                                        modifier = Modifier.fillMaxHeight().fillMaxWidth())
                                }
                            }
                        }
                        if (isCalendar) {
                            item("grid") {
                                CalendarGrid(nav.day, data.day, board.dots) { model.go(Page.CALENDAR, it) }
                                SectionTitle(shortDay(nav.day) + " · " + board.extra.size)
                            }
                        }
                        if (isTrash) item("hint") {
                            Text("Задания удаляются навсегда через 7 дней.", fontSize = 14.sp,
                                color = Quiet, modifier = Modifier.padding(vertical = 13.dp, horizontal = 4.dp))
                        }
                        if (empty) item("empty") {
                            val msg = when (page) {
                                Page.DONE -> "Пока нет выполненных заданий"
                                Page.TRASH -> "Корзина пуста"
                                Page.ACTIVE -> "Нет активных заданий"
                                Page.CALENDAR -> "На этот день заданий нет"
                            }
                            Box(if (isCalendar) Modifier.fillMaxWidth().padding(top = 18.dp)
                                else Modifier.fillParentMaxHeight(.72f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text(msg, color = Quiet, textAlign = TextAlign.Center, fontSize = 17.sp)
                            }
                        } else {
                            fun androidx.compose.foundation.lazy.LazyListScope.taskRows(rows: List<TaskRow>) {
                                items(rows, key = { it.task.id }, contentType = { "task" }) { row ->
                                    card(row, Modifier.animateItem(fadeInSpec = tween(220, easing = LumaCurve),
                                        placementSpec = tween(215, easing = LumaCurve), fadeOutSpec = tween(170)))
                                }
                            }
                            if (page == Page.ACTIVE) {
                                data.sections.forEach { section ->
                                    item(section.group.name, "header") { SectionTitle("${section.group.label} · ${section.items.size}") }
                                    taskRows(section.items)
                                }
                            } else taskRows(if (page == Page.DONE) data.finished else board.extra)
                        }
                    }
                }
            }
            Column(Modifier.align(Alignment.BottomEnd).fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.End) {
                SnackbarHost(snackbar) { data ->
                    Snackbar(data, modifier = Modifier.padding(bottom = 12.dp), shape = RoundedCornerShape(18.dp),
                        containerColor = Color(0xFF202020), contentColor = Bright, actionColor = Amber)
                }
                if (selecting) {
                    GlassButton("Действия · ${selected.size}", {
                        request("batch", board.rows().map { it.task }.filter { it.id in selected })
                    }, Modifier.fillMaxWidth(), Glass.FLOATING, selected.isNotEmpty())
                } else if (!isTrash) {
                    GlassButton("Задание", { model.open() },
                        Modifier.semantics { contentDescription = "Добавить задание" }, Glass.FLOATING) {
                        Symbol(Glyph.PLUS, 21.dp)
                    }
                }
            }
        }
        pulse?.let { center -> key(center) { CheckPulse(center) { pulse = null } } }
    }
    when (dialog) {
        "menu" -> Panel("Дедлайны", close) {
            Option("Выбрать задания", icon = Glyph.CHECK) { selecting = true; close() }
            Option("Корзина", icon = Glyph.TRASH) { model.go(Page.TRASH); close() }
            Option("Уведомления и сводки", icon = Glyph.BELL) { dialog = "summary" }
            Option("Резервное копирование", icon = Glyph.CATEGORY) { dialog = "backup" }
            Option("Экспорт в TXT", icon = Glyph.NOTE) { dialog = "txt" }
        }
        "summary" -> key(prefs.id) { SummarySettings(model, close) }
        "bin" -> Panel("Корзина", close) {
            Option("Выбрать задания") { selecting = true; close() }
            if (board.extra.isNotEmpty()) Option("Очистить корзину", danger = true) {
                request("clear", board.extra.map { it.task })
            }
        }
        "batch", "recover" -> Panel(if (dialog == "recover") targets.first().title else "Выбрано · ${targets.size}", close) {
            if (isTrash) {
                Option("Восстановить") { run(Operation.RESTORE) }
                Option("Удалить навсегда", danger = true) { dialog = "erase" }
            } else {
                Option(if (page == Page.DONE) "Вернуть в активные" else "Выполнить", icon = Glyph.CHECK) {
                    run(Operation.STATUS)
                }
                Option("Перенести срок", icon = Glyph.CALENDAR) { dialog = "move" }
                Option("Приоритет", icon = Glyph.PRIORITY) { dialog = "priority" }
                if (targets.any { !it.pinned }) Option("Закрепить", icon = Glyph.PIN) { run(Operation.PIN) }
                if (targets.any { it.pinned }) Option("Открепить", icon = Glyph.PIN) { run(Operation.UNPIN) }
                Option("Экспорт в TXT", icon = Glyph.NOTE) { dialog = "selected" }
                Option("В корзину", icon = Glyph.TRASH, danger = true) { dialog = "delete" }
            }
        }
        "priority" -> Choices("Приоритет", priorities, -1, close) { run(Operation.PRIORITY, it - 1) }
        "delete" -> Confirm(if (targets.size == 1) "Удалить задание?" else "Удалить задания?",
            if (targets.size == 1) "Задание можно восстановить из корзины в течение 7 дней."
            else "В корзину попадут задания (${targets.size}). Восстановить их можно в течение 7 дней.", "Удалить", close) { run(Operation.TRASH) }
        "erase", "clear" -> Confirm(if (dialog == "clear") "Очистить корзину?" else "Удалить навсегда?",
            "Будет удалено заданий — ${targets.size}. Это действие нельзя отменить.", "Удалить", close) { run(Operation.ERASE) }
        "move" -> Reschedule(targets, close) { run(Operation.MOVE, move = it) }
    }
    FileActions(dialog, targets, model, close)
    Editor(model, today)
}

@Composable
internal fun IconTap(glyph: Glyph, label: String, action: () -> Unit, style: Glass? = null) {
    Box(Modifier.size(48.dp).semantics { contentDescription = label }.lumaAction(action, 24.dp, style),
        contentAlignment = Alignment.Center) { Symbol(glyph, 24.dp) }
}
@Composable
fun SectionTitle(text: String) {
    Text(text, color = Bright, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 11.dp).semantics { heading() })
}

@Composable
private fun Tabs(done: Boolean, select: (Boolean) -> Unit) {
    val position = animateFloatAsState(if (done) 1f else 0f, tween(190, easing = LumaCurve), label = "tab")
    BoxWithConstraints(Modifier.fillMaxWidth().glass(Glass.TRACK, 22.dp)) {
        val limit = with(LocalDensity.current) { ((maxWidth - 19.dp) / 14.6f).toSp() }
        val font = minOf(16f, limit.value.coerceAtLeast(10f)).sp
        Box(Modifier.matchParentSize().padding(1.dp)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(.5f)
                .graphicsLayer { translationX = size.width * position.value }
                .glass(Glass.SELECTED, 21.dp))
        }
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            repeat(2) { index ->
                val completed = index == 1
                val chosen = completed == done
                Box(Modifier.weight(1f)
                    .lumaAction({ select(completed) }, radius = 22.dp, selectedTab = chosen)
                    .heightIn(min = 48.dp).padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center) {
                    Text(if (completed) "Выполненные" else "Активные", fontSize = font,
                        color = if (chosen) Bright else Quiet,
                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun TaskCard(row: TaskRow, modifier: Modifier, minute: State<Long>, day: Long, selecting: Boolean,
                     selected: Boolean, edit: () -> Unit, reschedule: () -> Unit, trash: () -> Unit, toggle: (Offset) -> Unit) {
    val task = row.task
    val done = task.completedAt != null
    val bin = task.deletedAt != null
    val cardStyle = cardGlass(task.priority, done, bin, selected)
    val view = LocalView.current
    val below = LocalDensity.current.fontScale > 1.15f || LocalConfiguration.current.screenWidthDp < 345 ||
        row.badge.length > 14 || bin
    var dx by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val shifted = animateFloatAsState(dx, if (dragging) snap() else tween(180, easing = LumaCurve), label = "swipe")
    val currentToggle by rememberUpdatedState(toggle)
    val currentTrash by rememberUpdatedState(trash)
    val gesture = if (selecting || bin) Modifier else Modifier.pointerInput(task.id, done) {
        val max = 98.dp.toPx()
        val threshold = 66.dp.toPx()
        try {
            detectHorizontalDragGestures(onDragStart = { dragging = true }, onDragCancel = {
                dx = 0f; dragging = false
            }, onDragEnd = {
                val last = dx
                dragging = false
                dx = 0f
                if (last < -threshold) currentTrash()
                if (last > threshold) currentToggle(Offset.Zero)
            }) { change, amount ->
                change.consume()
                dx = (dx + amount).coerceIn(-max, max)
            }
        } finally { dx = 0f; dragging = false }
    }
    Box(modifier.fillMaxWidth().padding(bottom = 9.dp).clip(RoundedCornerShape(17.dp)).then(gesture)) {
        if (dragging || shifted.value != 0f) {
            val left = dx < 0
            Box(Modifier.matchParentSize().background(if (left) Color(0xFF301C1C) else Color(0xFF182A21))
                .padding(horizontal = 21.dp), contentAlignment = if (left) Alignment.CenterEnd else Alignment.CenterStart) {
                Symbol(if (left) Glyph.TRASH else if (done) Glyph.BACK else Glyph.CHECK, 22.dp)
            }
        }
        Row(Modifier.fillMaxWidth().graphicsLayer { translationX = shifted.value }
            .lumaAction(edit, 17.dp, cardStyle,
                clickLabel = if (selecting) "Выбрать" else if (bin) "Восстановить или удалить" else "Редактировать задание")
            .heightIn(min = 70.dp).padding(end = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            var position by remember { mutableStateOf<LayoutCoordinates?>(null) }
            val checked = if (selecting) selected else done
            Box(Modifier.width(50.dp).height(58.dp).clip(CircleShape).onPlaced { position = it }
                .semantics {
                    contentDescription = when {
                        selecting -> "Выбрать, ${task.title}"
                        bin -> "Восстановить, ${task.title}"
                        done -> "Вернуть в активные, ${task.title}"
                        else -> "Отметить выполненным, ${task.title}"
                    }
                }.toggleable(checked, role = Role.Checkbox) {
                    val point = position?.takeIf { it.isAttached }?.let {
                        it.positionInRoot() + Offset(it.size.width/2f, it.size.height/2f)
                    }
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    toggle(point ?: Offset.Zero)
                }, contentAlignment = Alignment.Center) {
                if (bin && !selecting) Symbol(Glyph.BACK, 21.dp) else CheckIcon(checked, done && !selecting)
            }
            Column(Modifier.weight(1f).padding(vertical = 11.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(task.title, Modifier.weight(1f, fill = false).semantics {
                        if (task.priority != 0) stateDescription =
                            if (task.priority > 0) "Высокий приоритет" else "Низкий приоритет"
                    }, fontSize = 16.sp, lineHeight = 20.sp,
                        color = if (done) Color(0xFFBDBDBD) else Bright,
                        fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (task.pinned && !done) Box(Modifier.padding(start = 4.dp).semantics { contentDescription = "Закреплено" }) {
                        Symbol(Glyph.PIN, 16.dp, Quiet)
                    }
                }
                if (task.subject.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Text(task.subject, color = Quiet, fontSize = 14.sp, lineHeight = 18.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (task.priority != 0 && !done && !bin) Text(
                    if (task.priority > 0) "↑ Высокий приоритет" else "↓ Низкий приоритет",
                    color = Quiet, fontSize = 12.sp, lineHeight = 16.sp)
                if (bin) Text(if (done) "Выполнено" else "Активное", fontSize = 13.sp, color = Quiet)
                if (below) Badge(row, minute, day, true, if (selecting || bin) null else reschedule)
            }
            if (!below) Badge(row, minute, day, false, if (selecting) null else reschedule)
        }
    }
}
@Composable
private fun Badge(row: TaskRow, minute: State<Long>, day: Long, below: Boolean, click: (() -> Unit)?) {
    val ink = when {
        row.task.completedAt != null && row.task.deletedAt == null -> Green
        row.group == Group.OVERDUE -> Red
        row.group == Group.TODAY || row.group == Group.TOMORROW -> Amber
        else -> Quiet
    }
    val shape = RoundedCornerShape(10.dp)
    val target = if (click == null) Modifier else Modifier.lumaAction(click, 12.dp, clickLabel = "Перенести срок")
    Column(Modifier.then(if (!below) Modifier.padding(start = 5.dp).widthIn(max = 132.dp) else Modifier)
        .then(target).heightIn(min = 48.dp).padding(vertical = 7.dp),
        horizontalAlignment = if (below) Alignment.Start else Alignment.End,
        verticalArrangement = Arrangement.Center) {
        Text(row.badge, color = ink, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.background(ink.copy(alpha = .07f), shape)
                .border(.65.dp, ink.copy(alpha = .22f), shape).padding(horizontal = 9.dp, vertical = 5.dp))
        if (row.task.completedAt == null || row.task.deletedAt != null) {
            val live = row.end != 0L || row.task.deletedAt != null
            val label = countdown(row, day, if (live) minute.value else 0L)
            Text(label, color = if (row.group == Group.TODAY || row.group == Group.OVERDUE) ink else Quiet,
                fontSize = 12.sp, lineHeight = 15.sp, textAlign = if (below) TextAlign.Start else TextAlign.End,
                modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun CheckIcon(checked: Boolean, completed: Boolean = false) {
    Canvas(Modifier.size(24.dp)) {
        val u = size.width / 24
        if (checked) {
            drawCircle(if (completed) Green else Bright)
            drawLine(Color.Black, Offset(6*u, 12*u), Offset(10.3f*u, 16.3f*u), 2.3f*u, StrokeCap.Round)
            drawLine(Color.Black, Offset(10.3f*u, 16.3f*u), Offset(18*u, 8*u), 2.3f*u, StrokeCap.Round)
        } else {
            drawCircle(Color(0xFFDBDBDF), radius = size.width / 2 - u, style = Stroke(1.7f*u))
        }
    }
}

// Independent overlay lets Room move the task without waiting for the check mark.
@Composable
private fun CheckPulse(center: Offset, onEnd: () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(220, easing = LinearEasing))
        onEnd()
    }
    Box(Modifier.absoluteOffset {
        IntOffset((center.x - 12.dp.toPx()).roundToInt(), (center.y - 12.dp.toPx()).roundToInt())
    }.graphicsLayer {
        val p = progress.value
        scaleX = .72f + .3f * (p * 3f).coerceAtMost(1f)
        scaleY = scaleX
        alpha = (2f - 2f * p).coerceIn(0f, 1f)
    }) { CheckIcon(true) }
}
