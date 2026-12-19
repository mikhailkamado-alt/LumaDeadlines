package ru.luma.deadlines

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Editor(model: DeadlinesModel, today: Long) {
    val live by model.draft.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf<Draft?>(null) }
    val form = live ?: last ?: return
    SideEffect { if (live != null) last = live }
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || model.draft.value?.busy != true }
    )
    LaunchedEffect(live == null) {
        if (live == null) {
            sheet.hide()
            last = null
        }
    }
    ModalBottomSheet(
        onDismissRequest = {
            if (model.draft.value?.busy != true) {
                last = null
                model.close()
            }
        },
        sheetState = sheet, sheetMaxWidth = 630.dp, dragHandle = null,
        containerColor = Color.Transparent, contentColor = Bright,
        scrimColor = Color.Black.copy(alpha = .64f), tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        contentWindowInsets = { WindowInsets.safeDrawing }
    ) {
        Form(form, today, model)
    }
}

@Composable
private fun Form(form: Draft, today: Long, model: DeadlinesModel) {
    val focus = LocalFocusManager.current
    val ime = LocalSoftwareKeyboardController.current
    val scroll = rememberScrollState()
    val titleFocus = remember { FocusRequester() }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = form.editing != null
    val compact = LocalConfiguration.current.screenWidthDp < 350 || LocalDensity.current.fontScale > 1.1f
    val enabled = !form.busy
    fun dismissInput() {
        focus.clearFocus()
        ime?.hide()
    }
    LaunchedEffect(form.titleError, form.message) {
        if (form.titleError) {
            scroll.scrollTo(0)
            titleFocus.requestFocus()
        } else if (form.message != null) scroll.scrollTo(scroll.maxValue)
    }

    Column(
        Modifier.fillMaxWidth().glass(Glass.PANEL, 30.dp, topOnly = true)
            .verticalScroll(scroll).padding(horizontal = 17.dp)
            .padding(top = 10.dp, bottom = 23.dp)
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally).size(43.dp, 5.dp)
            .background(Color(0xFFA8A8AC), RoundedCornerShape(10.dp)))
        Spacer(Modifier.height(17.dp))
        Text(if (editing) "Редактировать задание" else "Новое задание",
            fontSize = (if (editing) 26 else 29).sp, lineHeight = 34.sp,
            fontWeight = FontWeight.Bold, color = Bright, letterSpacing = (-.5).sp,
            modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(14.dp))
        Field(
            value = form.title, hint = "Название", enabled = enabled, invalid = form.titleError,
            modifier = Modifier.focusRequester(titleFocus), action = ImeAction.Next,
            keys = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }),
            onChange = { name -> model.change { it.copy(title = name, titleError = false) } }
        )
        if (form.titleError) {
            Text("Введите название задания", color = Red, fontSize = 14.sp,
                modifier = Modifier.padding(start = 4.dp, top = 5.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite })
        }
        Spacer(Modifier.height(12.dp))
        Field(
            value = form.subject, hint = "Предмет", enabled = enabled, invalid = false,
            action = ImeAction.Done, keys = KeyboardActions(onDone = { dismissInput() }),
            onChange = { subject -> model.change { it.copy(subject = subject) } }
        )
        Spacer(Modifier.height(13.dp))
        Text("Срок сдачи", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Bright)
        Spacer(Modifier.height(7.dp))
        val chooseDate = { dismissInput(); picker = "date" }
        Text(dateText(form.day), Modifier.fillMaxWidth().lumaAction(chooseDate, 14.dp, Glass.FIELD, enabled)
            .padding(horizontal = 15.dp, vertical = 13.dp), color = Bright, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        val custom = form.day != today && form.day != today + 1
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            repeat(2) { offset ->
                val selected = form.day == today + offset
                GlassButton(
                    if (offset == 0) "Сегодня" else "Завтра",
                    { dismissInput(); model.quickDate(offset.toLong()) },
                    Modifier.weight(1f).semantics { this.selected = selected },
                    if (selected) Glass.SELECTED else Glass.BUTTON, enabled
                )
            }
            if (!compact) DateButton(Modifier.weight(1.63f), custom, enabled, chooseDate)
        }
        if (compact) {
            Spacer(Modifier.height(8.dp))
            DateButton(Modifier.fillMaxWidth(), custom, enabled, chooseDate)
        }
        Spacer(Modifier.height(9.dp))
        Row(Modifier.fillMaxWidth().glass(Glass.FIELD, 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).lumaAction({ dismissInput(); picker = "time" },
                enabled = enabled, clickLabel = "Выбрать время").heightIn(min = 48.dp)
                .padding(start = 16.dp, end = if (form.minute != null) 0.dp else 13.dp)
                .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Время", color = Bright, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(6.dp))
                Text(form.minute?.let(::timeText) ?: "Необязательно",
                    Modifier.weight(1f), fontSize = 15.sp, textAlign = TextAlign.End,
                    color = if (form.minute == null) Quiet else Bright)
                if (form.minute == null) {
                    Spacer(Modifier.width(9.dp))
                    Symbol(Glyph.ARROW, 16.dp)
                }
            }
            if (form.minute != null) {
                Box(Modifier.size(50.dp).semantics { contentDescription = "Очистить время" }
                    .lumaAction({ model.change { it.copy(minute = null) } }, enabled = enabled),
                    contentAlignment = Alignment.Center) {
                    Symbol(Glyph.CLEAR, 20.dp, Quiet)
                }
            }
        }
        Additional(form, model) { dismissInput() }
        Spacer(Modifier.height(15.dp))
        form.message?.let {
            Text(it, color = Red, fontSize = 15.sp, modifier = Modifier.padding(bottom = 10.dp)
                .semantics { liveRegion = LiveRegionMode.Assertive })
        }
        GlassButton(
            "Сохранить",
            {
                if (form.title.isNotBlank()) dismissInput()
                model.save()
            },
            Modifier.fillMaxWidth(), Glass.SILVER, enabled
        )
        if (editing) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().lumaAction({
                dismissInput()
                confirmDelete = true
            }, enabled = enabled).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                Text("Удалить задание", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Red)
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text("Задание можно восстановить из корзины в течение 7 дней.") },
            title = { Text("Удалить задание?", fontWeight = FontWeight.SemiBold) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; model.delete() }) {
                    Text("Удалить", color = Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Отмена") }
            }
        )
    }
    picker?.let { kind ->
        Picker(kind, form.day, form.minute, { picker = null },
            { date -> model.change { it.copy(day = date) } }, { time -> model.change { it.copy(minute = time) } })
    }
}

@Composable
private fun DateButton(modifier: Modifier, selected: Boolean, enabled: Boolean, action: () -> Unit) {
    GlassButton("Выбрать дату", action, modifier.semantics { this.selected = selected },
        if (selected) Glass.SELECTED else Glass.BUTTON, enabled) {
        Symbol(Glyph.CALENDAR, 18.dp)
    }
}

@Composable
private fun Field(
    value: String, hint: String, enabled: Boolean, invalid: Boolean,
    modifier: Modifier = Modifier, action: ImeAction, keys: KeyboardActions, onChange: (String) -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    BasicTextField(
        value = value, onValueChange = onChange, enabled = enabled,
        modifier = modifier.fillMaxWidth().glass(Glass.FIELD, 16.dp)
            .then(if (invalid) Modifier.border(1.dp, Red, shape) else Modifier)
            .semantics {
                contentDescription = hint
                if (invalid) error("Введите название задания")
            },
        textStyle = TextStyle(color = Bright, fontSize = 17.sp, lineHeight = 23.sp),
        cursorBrush = SolidColor(Bright), singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = action),
        keyboardActions = keys,
        decorationBox = { input ->
            Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 11.dp),
                contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, fontSize = 17.sp, lineHeight = 23.sp, color = Color(0xFFCECED3),
                    modifier = Modifier.clearAndSetSemantics { })
                input()
            }
        }
    )
}

// Use Android's compact calendar and 24-hour time dialog, including on Android 8.
@Composable
internal fun Picker(kind: String, dayValue: Long, minuteValue: Int?, onDismiss: () -> Unit,
                    onDay: (Long) -> Unit = {}, onTime: (Int) -> Unit = {}) {
    val base = LocalContext.current
    DisposableEffect(kind, base) {
        val context = ContextThemeWrapper(base, R.style.PickerTheme).apply {
            applyOverrideConfiguration(Configuration().apply { setLocale(Locale("ru", "RU")) })
        }
        val date = LocalDate.ofEpochDay(dayValue)
        val time = LocalTime.now()
        val dialog = if (kind == "date") {
            DatePickerDialog(context, R.style.PickerTheme, { _, year, month, day ->
                onDay(LocalDate.of(year, month + 1, day).toEpochDay())
            }, date.year, date.monthValue - 1, date.dayOfMonth)
        } else {
            TimePickerDialog(context, R.style.PickerTheme, { _, hour, minute ->
                onTime(hour * 60 + minute)
            }, minuteValue?.div(60) ?: time.hour, minuteValue?.rem(60) ?: time.minute, true)
        }
        dialog.setOnDismissListener { onDismiss() }
        dialog.show()
        onDispose {
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
    }
}
