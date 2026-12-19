package ru.luma.deadlines

import android.app.PendingIntent
import android.appwidget.*
import android.content.*
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import java.time.*

class DeadlinesWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, mgr: AppWidgetManager, ids: IntArray) = background { Planner.sync(c) }
    override fun onDisabled(c: Context) = background { Planner.sync(c) }
    override fun onAppWidgetOptionsChanged(c: Context, mgr: AppWidgetManager, id: Int, options: Bundle) =
        background { Planner.sync(c) }

    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action != CHECK) return super.onReceive(c, intent)
        background {
            val id = intent.getLongExtra("id", -1)
            TaskDatabase.get(c).write {
                val t = one(id)
                if (t != null && t.deletedAt == null && t.completedAt == null) changeStatus(t, System.currentTimeMillis())
            }
            Planner.cancelPosted(c, listOf(id))
            Planner.sync(c)
        }
    }

    companion object {
        const val CHECK = "ru.luma.deadlines.CHECK"
        fun ids(c: Context): IntArray = AppWidgetManager.getInstance(c)
            .getAppWidgetIds(ComponentName(c, DeadlinesWidget::class.java))
        fun render(c: Context, dao: TaskDao, ids: IntArray) {
            val mgr = AppWidgetManager.getInstance(c)
            val tasks = dao.nearest(7)
            val count = dao.count()
            val now = Instant.now()
            val rows = agenda(tasks, now, ZoneId.systemDefault()).sections.flatMap { it.items }.associateBy { it.task.id }
            val scale = c.resources.configuration.fontScale.coerceAtLeast(1f)
            fun views(width: Int, height: Int): RemoteViews {
                val root = RemoteViews(c.packageName, R.layout.widget)
                root.setOnClickPendingIntent(R.id.home, openApp(c))
                root.setOnClickPendingIntent(R.id.add, openApp(c, ADD))
                root.setTextViewText(R.id.caption, if (width < 175) "$count" else "Дедлайны · $count")
                root.setViewVisibility(R.id.empty, if (count > 0) View.GONE else View.VISIBLE)
                root.removeAllViews(R.id.entries)
                // Leave room for host insets, even on pre-Android 12 launchers.
                val n = ((height - 60) / maxOf(42f, 35 * scale)).toInt().coerceIn(1, 7)
                if (width < 175) {
                    root.setTextViewTextSize(R.id.caption, android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                    root.setTextViewText(R.id.caption, if (width < 140) count.toString() else "Всего $count")
                }
                root.setContentDescription(R.id.caption, "Активных заданий $count")
                for (task in tasks.take(n)) {
                    val row = rows.getValue(task.id)
                    val v = RemoteViews(c.packageName, R.layout.widget_row)
                    v.setTextViewText(R.id.title, task.title.take(130))
                    if (width < 175) {
                        v.setTextViewTextSize(R.id.title, android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
                        v.setTextViewTextSize(R.id.deadline, android.util.TypedValue.COMPLEX_UNIT_SP, 11f)
                    }
                    val due = if (width < 210 && task.dueMinute != null)
                        "${LocalDate.ofEpochDay(task.dueDay).let { "${it.dayOfMonth}.${it.monthValue}" }}  ${timeText(task.dueMinute)}"
                        else row.badge
                    v.setTextViewText(R.id.deadline, due)
                    v.setTextColor(R.id.deadline, when (row.group) {
                        Group.OVERDUE -> 0xFFD58D89.toInt()
                        Group.TODAY -> 0xFFD8B17E.toInt()
                        else -> 0xFFCECED3.toInt()
                    })
                    v.setOnClickPendingIntent(R.id.entry, openApp(c, EDIT, task.id))
                    v.setContentDescription(R.id.finish, "Выполнить, ${task.title.take(120)}")
                    val check = Intent(c, DeadlinesWidget::class.java).setAction(CHECK).putExtra("id", task.id)
                    v.setOnClickPendingIntent(R.id.finish, PendingIntent.getBroadcast(c, task.id.toInt(), check, PI_FLAGS))
                    root.addView(R.id.entries, v)
                }
                return root
            }
            ids.forEach { id ->
                val opts = mgr.getAppWidgetOptions(id)
                val landscape = views(opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 270),
                    opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 120))
                val portrait = views(opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 270),
                    opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 160))
                mgr.updateAppWidget(id, RemoteViews(landscape, portrait))
            }
        }
    }
}
