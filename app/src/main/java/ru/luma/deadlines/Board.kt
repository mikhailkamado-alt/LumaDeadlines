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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collectLatest
import java.time.LocalDate
import kotlin.math.roundToInt

@Composable
fun DeadlinesScreen(model: DeadlinesModel) {
    val board by model.board.collectAsStateWithLifecycle()
    val done by model.showCompleted.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var pulse by remember { mutableStateOf<Offset?>(null, neverEqualPolicy()) }
    LaunchedEffect(model) {
        model.notices.collectLatest { message ->
            if (message.text.isBlank()) return@collectLatest
            val result = snackbar.showSnackbar(
                message.text, if (message.undo != null) "Отменить" else null,
                duration = if (message.undo != null) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) message.undo?.let(model::toggle)
        }
    }
    // Position the check overlay relative to the same origin as positionInRoot().
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing)
            .widthIn(max = 630.dp).fillMaxSize()) {
            AssignmentList(board, done, model) { pulse = it }
            Column(
                Modifier.align(Alignment.BottomEnd).fillMaxWidth().padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp), horizontalAlignment = Alignment.End
            ) {
                SnackbarHost(snackbar) { data ->
                    Snackbar(
                        data, modifier = Modifier.padding(bottom = 12.dp),
                        shape = RoundedCornerShape(18.dp), containerColor = Color(0xFF262627),
                        contentColor = Bright, actionColor = Amber
                    )
                }
                GlassButton(
                    "Задание", { model.open() },
                    Modifier.semantics { contentDescription = "Добавить задание" },
                    style = Glass.FLOATING
                ) { Symbol(Glyph.PLUS, 22.dp) }
            }
        }
        pulse?.let { center -> key(center) { CheckPulse(center) { pulse = null } } }
    }
    Editor(model, board.data?.day ?: LocalDate.now().toEpochDay())
}

@Composable
private fun AssignmentList(board: Board, done: Boolean, model: DeadlinesModel, showMark: (Offset) -> Unit) {
    val activeScroll = rememberLazyListState()
    val completedScroll = rememberLazyListState()
    val fontScale = LocalDensity.current.fontScale
    val landscape = LocalConfiguration.current.screenHeightDp < 420
    val data = board.data
    val empty = data != null && if (done) data.finished.isEmpty() else data.sections.isEmpty()
    val inset = if (fontScale > 1.5f) 112.dp else 96.dp
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (landscape && LocalConfiguration.current.screenWidthDp >= 550) {
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Дедлайны", color = Bright, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(end = 16.dp).semantics { heading() })
                Tabs(done, model::selectTab)
            }
        } else {
            val size = if (landscape) 22 else 34
            Text("Дедлайны", color = Bright, fontSize = size.sp, lineHeight = (size + 8).sp,
                fontWeight = FontWeight.Bold, letterSpacing = (-.8).sp,
                modifier = Modifier.padding(start = 3.dp, top = if (landscape) 4.dp else 21.dp,
                    bottom = if (landscape) 6.dp else 16.dp).semantics { heading() })
            Tabs(done, model::selectTab)
        }
        when {
            board.failed -> Column(
                Modifier.fillMaxSize().padding(bottom = 50.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("Не удалось открыть список заданий", color = Quiet, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                GlassButton("Повторить", model::retry, Modifier.widthIn(min = 132.dp))
            }
            empty -> Box(Modifier.fillMaxSize().padding(horizontal = 12.dp).padding(bottom = inset),
                contentAlignment = Alignment.Center) {
                Text(if (done) "Пока нет выполненных заданий" else "Нет активных заданий",
                    color = Quiet, textAlign = TextAlign.Center, fontSize = 17.sp, lineHeight = 24.sp)
            }
            data != null -> {
                val onToggle: (Task, Offset) -> Unit = { task, center ->
                    if (task.completedAt == null && center != Offset.Zero) showMark(center)
                    model.toggle(task)
                }
                LazyColumn(
                    Modifier.fillMaxSize(), state = if (done) completedScroll else activeScroll,
                    contentPadding = PaddingValues(top = if (done) 17.dp else 2.dp, bottom = inset)
                ) {
                    // Anchor the beginning so a restored first section stays in view.
                    // Farther down the list, stable task IDs preserve the reading position.
                    item(key = "top", contentType = "start") { Spacer(Modifier.height(1.dp)) }
                    if (done) {
                        items(data.finished, key = { it.task.id }, contentType = { "task" }) { row ->
                            TaskCard(row, model::open, onToggle, Modifier.animateItem())
                        }
                    } else {
                        data.sections.forEach { section ->
                            item(key = section.group.name, contentType = "header") {
                                Text(section.group.label, color = Color(0xFFE2E2E4),
                                    fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 10.dp)
                                        .semantics { heading() })
                            }
                            items(section.items, key = { it.task.id }, contentType = { "task" }) { row ->
                                TaskCard(row, model::open, onToggle, Modifier.animateItem(
                                    fadeInSpec = tween(110), placementSpec = tween(180, easing = LumaCurve),
                                    fadeOutSpec = tween(140)
                                ))
                            }
                        }
                    }
                }
            }
        }
    }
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
                        color = if (chosen) Bright else Color(0xFFD4D4D6),
                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun TaskCard(
    row: TaskRow, onEdit: (Task) -> Unit, onToggle: (Task, Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val task = row.task
    val done = task.completedAt != null
    val below = LocalDensity.current.fontScale > 1.25f ||
        LocalConfiguration.current.screenWidthDp < 345 || row.badge.length > 14
    Row(modifier.padding(bottom = 9.dp).fillMaxWidth()
        .lumaAction({ onEdit(task) }, 18.dp, Glass.CARD, clickLabel = "Редактировать задание")
        .heightIn(min = 70.dp).padding(end = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        var center by remember { mutableStateOf(Offset.Zero) }
        Box(
            Modifier.width(55.dp).height(58.dp).clip(CircleShape)
                .onGloballyPositioned {
                    center = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f)
                }
                .semantics {
                    contentDescription = if (done) "Вернуть в активные, ${task.title}"
                        else "Отметить выполненным, ${task.title}"
                }.toggleable(done, role = Role.Checkbox) { onToggle(task, center) },
            contentAlignment = Alignment.Center
        ) { CheckIcon(done) }
        Column(Modifier.weight(1f).padding(vertical = 11.dp)) {
            Text(task.title, fontSize = 17.sp, lineHeight = 22.sp, color = Bright,
                fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (task.subject.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(task.subject, color = Quiet, fontSize = 14.sp, lineHeight = 19.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (below) {
                Spacer(Modifier.height(7.dp))
                Badge(row)
            }
        }
        if (!below) {
            Spacer(Modifier.width(8.dp))
            Badge(row)
        }
    }
}

@Composable
private fun Badge(row: TaskRow) {
    val ink = when (row.group) {
        Group.OVERDUE -> Red
        Group.TODAY -> Amber
        else -> Color(0xFFD6D6D9)
    }
    val shape = RoundedCornerShape(13.dp)
    Text(row.badge, color = ink, fontSize = 13.sp, lineHeight = 17.sp,
        modifier = Modifier.background(ink.copy(alpha = .14f), shape)
            .border(.65.dp, ink.copy(alpha = .34f), shape).padding(horizontal = 10.dp, vertical = 5.dp))
}

@Composable
private fun CheckIcon(checked: Boolean) {
    Canvas(Modifier.size(24.dp)) {
        val u = size.width / 24
        if (checked) {
            drawCircle(Bright)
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
        progress.animateTo(1f, tween(260, easing = LinearEasing))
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
