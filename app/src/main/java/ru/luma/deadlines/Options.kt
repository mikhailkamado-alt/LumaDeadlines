package ru.luma.deadlines

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.*
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.window.Dialog

@Composable
fun Panel(label: String, dismiss: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = dismiss) {
        Column(Modifier.fillMaxWidth().glass(Glass.PANEL, 24.dp).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 17.dp)) {
            Text(label, fontWeight = FontWeight.Bold, color = Bright, fontSize = 21.sp,
                lineHeight = 26.sp, modifier = Modifier.padding(bottom = 13.dp).semantics { heading() })
            body()
        }
    }
}

@Composable
internal fun Option(label: String, value: String = "", icon: Glyph? = null, danger: Boolean = false,
           checked: Boolean? = null, arrow: Boolean = false, click: () -> Unit) {
    val ink = if (danger) Red else Bright
    val stacked = LocalDensity.current.fontScale > 1.18f && value.isNotBlank()
    HorizontalDivider(color = Color(0x24FFFFFF), thickness = .65.dp)
    Row(Modifier.fillMaxWidth().then(if (checked == null) Modifier else Modifier.semantics {
        stateDescription = if (checked) "Включено" else "Выключено"
    }).lumaAction(click, 9.dp).heightIn(min = 48.dp).padding(vertical = 7.dp, horizontal = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Symbol(icon, 21.dp, ink)
            Spacer(Modifier.width(11.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(label, color = ink, fontSize = 15.sp, lineHeight = 20.sp)
            if (stacked) Text(value, color = Quiet, fontSize = 14.sp)
        }
        if (!stacked && value.isNotBlank()) {
            Spacer(Modifier.width(5.dp))
            Text(value, Modifier.weight(.94f), color = Quiet,
                fontSize = 14.sp, lineHeight = 19.sp, textAlign = TextAlign.End, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
        if (arrow) { Spacer(Modifier.width(6.dp)); Symbol(Glyph.ARROW, 16.dp) }
        if (checked != null) {
            val x by androidx.compose.animation.core.animateFloatAsState(if (checked) 1f else 0f, androidx.compose.animation.core.tween(150, easing = LumaCurve), label = "switch")
            Box(Modifier.size(42.dp, 25.dp).background(if (checked) Bright else Color(0xFF202020), CircleShape)
                .padding(3.dp)) {
                Box(Modifier.offset(x = (17*x).dp).size(19.dp).background(if (checked) Color.Black else Bright, CircleShape))
            }
        }
    }
}

@Composable
fun Choices(label: String, labels: List<String>, index: Int, dismiss: () -> Unit, selected: (Int) -> Unit) {
    Panel(label, dismiss) {
        labels.forEachIndexed { i, text ->
            Option(text, icon = if (index == i) Glyph.CHECK else null) { dismiss(); selected(i) }
        }
        GlassButton("Отмена", dismiss, Modifier.fillMaxWidth().padding(top = 5.dp))
    }
}
@Composable
fun Confirm(title: String, note: String, button: String, dismiss: () -> Unit, ok: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(note) }, dismissButton = { TextButton(dismiss) { Text("Отмена") } },
        confirmButton = { TextButton({ dismiss(); ok() }) { Text(button, color = Red) } })
}

@Composable
fun notificationRequest(): () -> Unit {
    val c = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        if (Build.VERSION.SDK_INT >= 33 && !canPost(c)) request.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

@Composable
fun AccessNote(model: DeadlinesModel) {
    val c = LocalContext.current
    val tick by model.clock.collectAsStateWithLifecycle()
    var ask by rememberSaveable { mutableStateOf(false) }
    val granted = remember(tick) { canPost(c) }
    val precise = remember(tick) { canExact(c) }
    if (granted && precise) return
    val text = if (!granted) "Уведомления отключены. Разрешить в настройках"
        else "Android может задержать доставку. Настроить точное время"
    Text(text, color = Amber, fontSize = 13.sp, lineHeight = 18.sp,
        modifier = Modifier.fillMaxWidth().lumaAction({ ask = true }).padding(vertical = 10.dp))
    if (ask) AlertDialog(onDismissRequest = { ask = false },
        title = { Text(if (granted) "Точное время" else "Уведомления") },
        text = { Text(if (granted) "Чтобы получать напоминания вовремя, разрешите точные будильники. Без этого доступна приблизительная доставка."
            else "Android запрещает этому приложению показывать уведомления. Задания сохранятся при любом выборе.") },
        confirmButton = { TextButton({
            ask = false
            val intent = if (granted && Build.VERSION.SDK_INT >= 31)
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${c.packageName}"))
                else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)
            runCatching { c.startActivity(intent) }.onFailure { model.say("Откройте настройки приложения в Android") }
        }) { Text("Настройки") } }, dismissButton = { TextButton({ ask = false }) { Text("Позже") } })
}

@Composable
fun Additional(f: Draft, model: DeadlinesModel, unfocus: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var custom by rememberSaveable { mutableLongStateOf(0) }
    val request = notificationRequest()
    val close = { mode = "" }
    Spacer(Modifier.height(9.dp))
    HorizontalDivider(color = Color(0x48FFFFFF), thickness = .7.dp)
    Row(Modifier.fillMaxWidth().lumaAction({ unfocus(); expanded = !expanded }, enabled = !f.busy)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Дополнительно", Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Symbol(if (expanded) Glyph.UP else Glyph.DOWN, 20.dp)
    }
    if (!expanded) return
    Option("Категория", f.category.ifEmpty { "Нет" }, Glyph.CATEGORY, arrow = true) { mode = "category" }
    Option("Описание", f.description.take(90).ifEmpty { "Добавить" }, Glyph.NOTE, arrow = true) {
        note = f.description
        mode = "description"
    }
    Option("Приоритет", priorities[f.priority+1], Glyph.PRIORITY, arrow = true) { mode = "priority" }
    Option("Напоминание", reminders.getValue(f.reminder), Glyph.BELL, arrow = true) { mode = "alarm" }
    if (f.reminder != null) {
        val at = remember(f.day, f.minute, f.reminder, f.customDay, f.customMinute) {
            f.copy(title = "•").normalized(0)?.notifyAt()
        }
        if (at != null) {
            val passed = at <= System.currentTimeMillis()
            Text(stamp(at) + (if (passed) " · время прошло" else "") +
                (if (f.minute == null && f.reminder != -1) "\nБез времени срок наступает в полночь после дня сдачи." else ""),
                color = if (passed) Red else Quiet, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
            AccessNote(model)
        }
    }
    Option("Повторение", frequencies[f.repeat], Glyph.REPEAT, arrow = true) { mode = "repeat" }
    Option("Закрепить", icon = Glyph.PIN, checked = f.pinned) { model.change { it.copy(pinned = !it.pinned) } }
    when (mode) {
        "category" -> Choices("Категория", listOf("Нет") + categories, categories.indexOf(f.category)+1, close) { n ->
            model.change { it.copy(category = categories.getOrNull(n-1).orEmpty()) }
        }
        "description" -> Panel("Описание", close) {
            OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 7,
                shape = RoundedCornerShape(15.dp), placeholder = { Text("Подробности задания") })
            GlassButton("Готово", { model.change { it.copy(description = note) }; close() },
                Modifier.fillMaxWidth().padding(top = 12.dp), Glass.SILVER)
        }
        "priority" -> Choices("Приоритет", priorities, f.priority+1, close) { n -> model.change { it.copy(priority = n-1) } }
        "repeat" -> Choices("Повторение", frequencies, f.repeat, close) { n -> model.change { it.copy(repeat = n) } }
        "alarm" -> Choices("Напоминание", reminders.values.toList(), reminders.keys.indexOf(f.reminder), close) { n ->
            val selected = reminders.keys.elementAt(n)
            if (selected == -1) mode = "customDay"
            else {
                model.change { it.copy(reminder = selected) }
                if (selected != null) request()
            }
        }
        "customDay" -> Picker("date", f.customDay ?: f.day, null, { if (mode == "customDay") close() },
            onDay = { custom = it; mode = "customMinute" })
        "customMinute" -> Picker("time", custom, f.customMinute ?: f.minute, close, onTime = { min ->
            model.change { it.copy(reminder = -1, customDay = custom, customMinute = min) }
            request()
        })
    }
}

@Composable
fun SummarySettings(model: DeadlinesModel, dismiss: () -> Unit) {
    val saved by model.prefs.collectAsStateWithLifecycle()
    var p by remember { mutableStateOf(saved) }
    var which by rememberSaveable { mutableStateOf("") }
    val request = notificationRequest()
    Panel("Уведомления и сводки", dismiss) {
        Option("Утренняя сводка", checked = p.morning) {
            p = p.copy(morning = !p.morning)
            if (p.morning) request()
        }
        if (p.morning) Option("Время", timeText(p.am), Glyph.CLOCK) { which = "am" }
        Option("Вечерняя сводка", checked = p.evening) {
            p = p.copy(evening = !p.evening)
            if (p.evening) request()
        }
        if (p.evening) Option("Время", timeText(p.pm), Glyph.CLOCK) { which = "pm" }
        Option("Тихие часы", checked = p.quiet) { p = p.copy(quiet = !p.quiet) }
        if (p.quiet) {
            Option("С", timeText(p.start), Glyph.CLOCK) { which = "start" }
            Option("До", timeText(p.end), Glyph.CLOCK) { which = "end" }
            Text(if (p.start == p.end) "Укажите разное время начала и окончания." else "Уведомления придут без звука.",
                color = Quiet, fontSize = 14.sp)
        }
        AccessNote(model)
        GlassButton("Сохранить", { model.configure(p); dismiss() }, Modifier.fillMaxWidth().padding(top = 12.dp),
            Glass.SILVER, !p.quiet || p.start != p.end)
    }
    if (which != "") {
        val value = when (which) { "am" -> p.am; "pm" -> p.pm; "start" -> p.start; else -> p.end }
        Picker("time", today(), value, { which = "" }, onTime = {
            p = when (which) {
                "am" -> p.copy(am = it)
                "pm" -> p.copy(pm = it)
                "start" -> p.copy(start = it)
                else -> p.copy(end = it)
            }
        })
    }
}
