package ru.luma.deadlines

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import java.io.*
import java.nio.charset.CodingErrorAction
import java.time.*

enum class Export { BACKUP, ACTIVE, DONE, ALL, SELECTED }
data class Backup(val items: List<Task>, val prefs: Prefs) {
    fun write(writer: Writer) {
        val w = JsonWriter(writer)
        w.beginObject().name("format").value("LumaDeadlines").name("version").value(1L)
        w.name("preferences").beginObject()
        with(prefs) {
            w.name("morning").value(morning).name("am").value(am)
            w.name("evening").value(evening).name("pm").value(pm)
            w.name("quiet").value(quiet).name("start").value(start).name("end").value(end)
        }
        w.endObject().name("tasks").beginArray()
        for (t in items) with(t) {
            w.beginObject().name("uid").value(uid).name("title").value(title).name("subject").value(subject)
            w.name("dueDay").value(dueDay).name("dueMinute").value(dueMinute)
            w.name("createdAt").value(createdAt).name("completedAt").value(completedAt)
            w.name("priority").value(priority).name("category").value(category).name("description").value(description)
            w.name("pinned").value(pinned).name("repeat").value(repeat).name("anchor").value(anchor)
            w.name("parent").value(parent).name("reminder").value(reminder)
            w.name("customDay").value(customDay).name("customMinute").value(customMinute)
            w.name("changedAt").value(changedAt).name("deletedAt").value(deletedAt).endObject()
        }
        w.endArray().endObject()
        w.flush()
    }
}

// Read one object at a time. Never modify storage before complete validation and explicit confirmation.
private fun JsonReader.record(): Map<String, Any?> {
    val result = mutableMapOf<String, Any?>()
    beginObject()
    while (hasNext()) {
        val key = nextName()
        require(!result.containsKey(key) && result.size < 24)
        result[key] = when (peek()) {
            JsonToken.NULL -> { nextNull(); null }
            JsonToken.STRING -> nextString()
            JsonToken.NUMBER -> nextString().toLong()
            JsonToken.BOOLEAN -> nextBoolean()
            else -> error("Invalid field")
        }
    }
    endObject()
    return result
}
private fun Map<String, Any?>.num(key: String) = getValue(key) as Long?
private fun Map<String, Any?>.integer(key: String) = num(key)?.let { Math.toIntExact(it) }
private fun Map<String, Any?>.minute(key: String) = integer(key)?.also { require(it in 0..1439) }
private fun Map<String, Any?>.day(key: String) = num(key)?.also { require(it in -719162L..2932896L) }
private fun Map<String, Any?>.str(key: String) = getValue(key) as String
private fun Map<String, Any?>.task(): Task {
    val t = Task(uid = str("uid"), title = str("title"), subject = str("subject"),
        dueDay = day("dueDay")!!, dueMinute = minute("dueMinute"), createdAt = num("createdAt")!!,
        completedAt = num("completedAt"), priority = integer("priority")!!, pinned = getValue("pinned") as Boolean,
        description = str("description"), category = str("category"), repeat = integer("repeat")!!,
        anchor = integer("anchor")!!, parent = getValue("parent") as String?, reminder = integer("reminder"),
        customDay = day("customDay"), customMinute = minute("customMinute"),
        changedAt = num("changedAt")!!, deletedAt = num("deletedAt"))
    with(t) {
        require(uid.matches(idFormat) && (parent == null || (parent.matches(idFormat) && parent != uid)))
        require(title.isNotBlank() && title.length <= 2000 && subject.length <= 2000 && description.length <= 100000)
        require(priority in -1..1 && repeat in 0..3 && (category.isEmpty() || category in categories))
        require(if (repeat == 3) anchor in 1..31 else anchor == 0)
        require(reminder in reminders && (customDay != null) == (reminder == -1) && (customMinute != null) == (reminder == -1))
        require(listOfNotNull(createdAt, completedAt, changedAt, deletedAt).all { it in 0..253402300799999L })
    }
    return t
}
private val idFormat = Regex("[0-9a-f]{32}|[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

fun readBackup(input: InputStream): Backup {
    val limited = object : FilterInputStream(input) {
        var remaining = 32 * 1024 * 1024
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) { remaining -= n; require(remaining >= 0) }
            return n
        }
    }
    val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
    val r = JsonReader(InputStreamReader(limited, decoder).buffered())
    val tasks = ArrayList<Task>()
    val ids = HashSet<String>()
    val parents = HashSet<String>()
    val keys = mutableSetOf<String>()
    var prefs: Prefs? = null
    r.beginObject()
    while (r.hasNext()) {
        val k = r.nextName()
        require(keys.add(k))
        when (k) {
            "format" -> require(r.nextString() == "LumaDeadlines")
            "version" -> require(r.peek() == JsonToken.NUMBER && r.nextInt() == 1)
            "preferences" -> with(r.record()) {
                prefs = Prefs(morning = getValue("morning") as Boolean, am = minute("am")!!,
                    evening = getValue("evening") as Boolean, pm = minute("pm")!!, quiet = getValue("quiet") as Boolean,
                    start = minute("start")!!, end = minute("end")!!)
            }
            "tasks" -> {
                r.beginArray()
                while (r.hasNext()) {
                    val t = r.record().task()
                    require(ids.add(t.uid) && (t.parent == null || parents.add(t.parent)) && ids.size <= 50000)
                    tasks.add(t)
                }
                r.endArray()
            }
            else -> error("Unknown format")
        }
    }
    r.endObject()
    require(keys.size == 4 && r.peek() == JsonToken.END_DOCUMENT)
    // An orphan is valid when the earlier occurrence has been permanently deleted.
    val chain = tasks.associate { it.uid to it.parent }
    val seen = hashSetOf<String>()
    for (t in tasks) {
        if (t.uid in seen) continue
        val path = hashSetOf<String>()
        var key: String? = t.uid
        while (key != null && key !in seen) { require(path.add(key)); key = chain[key] }
        seen.addAll(path)
    }
    return Backup(tasks, requireNotNull(prefs))
}

fun TaskDao.importData(data: Backup, replace: Boolean): Int {
    val now = System.currentTimeMillis()
    if (replace) {
        wipe()
        val p = settings()
        put(data.prefs.copy(lastAm = p?.lastAm, lastPm = p?.lastPm))
    }
    val existing = uids().toHashSet()
    val add = data.items.filter { it.uid !in existing && (it.parent == null || child(it.parent) == null)
        && (it.deletedAt == null || it.deletedAt > now - WEEK) }
    add.chunked(400).forEach { batch -> insert(batch.map { it.plan(now) }) }
    return add.size
}

fun writeText(w: Writer, kind: Export, tasks: List<Task>) {
    val a = agenda(tasks, Instant.now(), ZoneId.systemDefault())
    var i = 0
    fun section(label: String, rows: List<TaskRow>) {
        if (rows.isEmpty()) return
        w.appendLine("$label · ${rows.size}").appendLine()
        rows.forEach { row ->
            with(row.task) {
                w.appendLine("${++i}. $title")
                if (subject.isNotBlank()) w.appendLine("Предмет — $subject")
                if (category.isNotBlank()) w.appendLine("Категория — $category")
                w.appendLine("Срок — ${exactDay(this)}")
                if (priority != 0) w.appendLine("Приоритет — ${priorities[priority+1]}")
                if (repeat != 0) w.appendLine("Повторение — ${frequencies[repeat]}")
                notifyAt()?.let { w.appendLine("Напоминание — ${stamp(it)}") }
                completedAt?.let { w.appendLine("Выполнено — ${stamp(it)}") }
                if (description.isNotBlank()) w.appendLine(description)
                w.appendLine()
            }
        }
    }
    w.appendLine("Дедлайны · ${dateText(a.day)}").appendLine()
    if (kind != Export.DONE) a.sections.forEach { section(it.group.label, it.items) }
    if (kind != Export.ACTIVE) section("Выполненные", a.finished)
    if (i == 0) w.appendLine("Нет заданий")
}
