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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*

@Composable
fun FileActions(mode: String, tasks: List<Task>, model: DeadlinesModel, dismiss: () -> Unit) {
    var kind by rememberSaveable { mutableStateOf(Export.ALL) }
    var ids by rememberSaveable { mutableStateOf(longArrayOf()) }
    val backup = rememberLauncherForActivityResult(CreateDocument("application/json")) {
        if (it != null) model.export(it, Export.BACKUP, emptySet())
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) model.read(it) }
    val txt = rememberLauncherForActivityResult(CreateDocument("text/plain")) {
        if (it != null) model.export(it, kind, ids.toSet())
    }
    val busy by model.transferring.collectAsStateWithLifecycle()
    val preview by model.preview.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    fun text(scope: Export) {
        kind = scope
        ids = if (scope == Export.SELECTED) tasks.map { it.id }.toLongArray() else longArrayOf()
        dismiss()
        txt.launch("Дедлайны-${LocalDate.now()}.txt")
    }
    when (mode) {
        "backup" -> Panel("Резервное копирование", dismiss) {
            Text("Файл JSON содержит задания, корзину и настройки уведомлений. Храните его в безопасном месте.",
                color = Quiet, fontSize = 14.sp, modifier = Modifier.padding(bottom = 14.dp))
            Option("Создать копию") { dismiss(); backup.launch("LumaDeadlines-${LocalDate.now()}.json") }
            Option("Восстановить из файла") { dismiss(); open.launch(arrayOf("application/json","text/plain","application/octet-stream")) }
        }
        "txt" -> Panel("Экспорт в TXT", dismiss) {
            Option("Активные") { text(Export.ACTIVE) }
            Option("Выполненные") { text(Export.DONE) }
            Option("Все без корзины") { text(Export.ALL) }
        }
        "selected" -> LaunchedEffect(Unit) { text(Export.SELECTED) }
    }
    if (busy) {
        Panel("Обработка файла", {}) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    } else preview?.let { copy ->
        val cancel = { model.preview.value = null }
        if (!confirm) Panel("Восстановить копию?", cancel) {
            val stats = remember(copy) {
                val active = copy.items.count { it.completedAt == null && it.deletedAt == null }
                val bin = copy.items.count { it.deletedAt != null }
                "Активные · $active\nВыполненные · ${copy.items.size - active - bin}\nВ корзине · $bin"
            }
            Text(stats, color = Bright, fontSize = 16.sp)
            Text("При объединении сохранятся местные настройки и существующие задания. Срок хранения корзины — 7 дней.",
                color = Quiet, fontSize = 14.sp, modifier = Modifier.padding(vertical = 14.dp))
            Option("Объединить") { model.restore(false) }
            Option("Заменить всё", danger = true) { confirm = true }
            Option("Отмена", click = cancel)
        } else Confirm("Заменить все данные?", "Текущие задания, корзина и настройки будут заменены содержимым файла.",
            "Заменить", { confirm = false }) { model.restore(true) }
    }
}
