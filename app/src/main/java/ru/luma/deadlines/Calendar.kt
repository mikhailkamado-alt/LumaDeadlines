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
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ru = Locale("ru", "RU")
private val monthFormat = DateTimeFormatter.ofPattern("LLLL yyyy", ru)
private val dayFormat = DateTimeFormatter.ofPattern("d MMMM", ru)
fun shortDay(day: Long): String = LocalDate.ofEpochDay(day).format(dayFormat)

@Composable
fun CalendarGrid(selected: Long, today: Long, dots: Map<Long, Set<Group?>>, choose: (Long) -> Unit) {
    val date = LocalDate.ofEpochDay(selected)
    val month = YearMonth.from(date)
    val start = month.atDay(1)
    val offset = start.dayOfWeek.value - 1
    val weeks = (month.lengthOfMonth() + offset + 6) / 7
    val compact = LocalDensity.current.fontScale > 1.22f
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconTap(Glyph.LEFT, "Предыдущий месяц", { choose(date.minusMonths(1).toEpochDay()) })
        Text(date.format(monthFormat).replaceFirstChar { it.uppercase() }, Modifier.weight(1f),
            color = Bright, textAlign = TextAlign.Center, fontSize = (if (compact) 16 else 20).sp, fontWeight = FontWeight.Bold)
        IconTap(Glyph.ARROW, "Следующий месяц", { choose(date.plusMonths(1).toEpochDay()) })
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс").forEach {
            Text(it, Modifier.weight(1f), color = Quiet, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
    }
    repeat(weeks) { week ->
        Row(Modifier.fillMaxWidth()) {
            repeat(7) { weekday ->
                val d = week*7 + weekday - offset
                if (d !in 0 until month.lengthOfMonth()) {
                    Spacer(Modifier.weight(1f))
                } else {
                    val day = start.toEpochDay() + d
                    val marks = dots[day].orEmpty()
                    val chosen = day == selected
                    val mod = when {
                        chosen -> Modifier.glass(Glass.SILVER, 32.dp)
                        day == today -> Modifier.border(1.dp, Quiet, CircleShape)
                        else -> Modifier
                    }
                    val desc = marks.joinToString(", ") { it?.label ?: "Выполнено" }
                    Box(Modifier.weight(1f).heightIn(min = 44.dp).semantics(mergeDescendants = true) {
                        this.selected = chosen
                        contentDescription = listOf(dateText(day), desc).filter { it.isNotBlank() }.joinToString(", ")
                    }.lumaAction({ choose(day) }, 32.dp), contentAlignment = Alignment.Center) {
                        Column(Modifier.sizeIn(minWidth = 39.dp, minHeight = 40.dp).then(mod)
                            .padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            Text((d+1).toString(), Modifier.clearAndSetSemantics { }, textAlign = TextAlign.Center,
                                fontSize = (if (compact) 14 else 17).sp, lineHeight = 20.sp,
                                color = if (chosen) Color.Black else Bright, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
                            Row(Modifier.height(7.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                marks.forEach { group ->
                                    val color = when (group) {
                                        Group.OVERDUE -> Color(0xFFFF5457)
                                        Group.TODAY -> if (chosen) Color(0xFFF29F22) else Amber
                                        null -> Color(0xFF686870)
                                        else -> Color(0xFFA8A8B1)
                                    }
                                    Box(Modifier.size(6.dp).background(color, CircleShape))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Reschedule(tasks: List<Task>, dismiss: () -> Unit, save: (Move) -> Unit) {
    val many = tasks.size > 1
    var date by rememberSaveable { mutableLongStateOf(if (many) today() else tasks.first().dueDay) }
    var minute by rememberSaveable { mutableStateOf(if (many) null else tasks.first().dueMinute) }
    var shift by rememberSaveable { mutableStateOf<Int?>(null) }
    var keep by rememberSaveable { mutableStateOf(many) }
    var picker by rememberSaveable { mutableStateOf("") }
    Panel("Перенести срок", dismiss) {
        Text(shift?.let { "Каждый срок +$it дн." } ?: dateText(date), color = Bright, fontSize = 17.sp, modifier = Modifier.padding(bottom = 10.dp))
        for (pair in listOf(listOf(0, 1), listOf(3, 7))) {
            Row(Modifier.fillMaxWidth().padding(bottom = 7.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                pair.forEach { d ->
                    val label = when (d) { 0 -> "Сегодня"; 1 -> "Завтра"; else -> "+$d дня" }
                    GlassButton(if (d == 7) "+7 дней" else label, {
                        shift = if (many && d >= 3) d else null
                        date = if (d < 2) today() + d else tasks.first().dueDay + d
                    }, Modifier.weight(1f), if (shift == d || (shift == null && date == today() + d && d < 2)) Glass.SELECTED else Glass.BUTTON)
                }
            }
        }
        Option("Выбрать дату", icon = Glyph.CALENDAR, arrow = true) { picker = "date" }
        Option("Время", if (keep) "Сохранить" else minute?.let(::timeText) ?: "Нет", Glyph.CLOCK, arrow = true) {
            picker = "time"
        }
        if (minute != null || keep) Option("Очистить время", icon = Glyph.CLEAR) { keep = false; minute = null }
        if (many && !keep) Option("Оставить исходное время") { keep = true }
        GlassButton("Сохранить", { save(Move(date, minute, keep, shift)) },
            Modifier.fillMaxWidth().padding(top = 9.dp), Glass.SILVER)
    }
    if (picker.isNotEmpty()) Picker(picker, date, minute, { picker = "" }, { date = it; shift = null }, { keep = false; minute = it })
}
