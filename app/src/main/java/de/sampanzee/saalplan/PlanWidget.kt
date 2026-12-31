package de.sampanzee.saalplan

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.LocalDateTime

class PlanWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, m: AppWidgetManager, ids: IntArray) {
        updateAll(ctx)
        Checker.schedule(ctx)
    }

    companion object {
        fun updateAll(ctx: Context) {
            val m = AppWidgetManager.getInstance(ctx)
            val ids = m.getAppWidgetIds(ComponentName(ctx, PlanWidget::class.java))
            if (ids.isNotEmpty()) m.updateAppWidget(ids, views(ctx))
        }

        private fun views(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget)
            val s = Store(ctx)
            val e = Plan.forWidget(s.days, LocalDateTime.now())
            var head = "Einteilung"; var main: String; var state = ""; var info = ""
            if (e != null) {
                head = (if (e.date == LocalDate.now()) "Heute · " else "") + Plan.shortDay(e.date) + if (e.houses.isEmpty()) "" else " · " + e.houses
                main = e.label
                state = when { e.allFinal -> "endgültig"; e.items.none { it.final } -> "vorläufig"; else -> "teils vorläufig" }
                info = (e.leads.map { l ->
                    listOf(l.koord.takeIf { it.isNotEmpty() }?.let { "Koord. $it" }, l.hintergrund.takeIf { it.isNotEmpty() }?.let { "HG $it" })
                        .filterNotNull().joinToString(" · ").let { if (e.leads.size > 1) "${l.house}: $it" else it }
                } + e.ownNotes + e.notes).filter { it.isNotBlank() }.joinToString("\n")
            } else {
                val w = Plan.nextWorkday(LocalDate.now())
                val d = s.days.firstOrNull { it.date == w }
                main = if (!s.ready) "Einrichten" else if (d != null && d.sent.containsAll(Plan.HOUSES)) "Nicht im Plan" else "Noch offen"
                if (s.ready) head = Plan.shortDay(w)
            }
            if (s.failures >= 2) info = "Abruf gestört, Stand evtl. alt" + if (info.isEmpty()) "" else "\n$info"
            v.setTextViewText(R.id.head, head)
            v.setTextViewText(R.id.main, main)
            v.setTextViewText(R.id.state, state)
            v.setTextColor(R.id.state, if (state == "endgültig") 0xFF8FD6A3.toInt() else 0xFFF2C14E.toInt())
            v.setViewVisibility(R.id.state, if (state.isEmpty()) View.GONE else View.VISIBLE)
            v.setTextViewText(R.id.info, info)
            v.setViewVisibility(R.id.info, if (info.isEmpty()) View.GONE else View.VISIBLE)
            v.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            return v
        }
    }
}
