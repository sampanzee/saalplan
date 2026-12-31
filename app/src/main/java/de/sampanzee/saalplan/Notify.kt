package de.sampanzee.saalplan

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import java.time.LocalDate

@SuppressLint("NotificationPermission")
object Notify {
    private const val CH = "einteilung"

    private fun nm(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).also {
        it.createNotificationChannel(NotificationChannel(CH, "Einteilung", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun build(ctx: Context, title: String, text: String): Notification.Builder =
        Notification.Builder(ctx, CH).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))

    private fun tag(d: LocalDate) = "plan-$d"

    /** Neue Nummer je Meldung, damit auch die Uhr jede als neu erkennt. */
    fun alert(ctx: Context, e: Entry, kind: Kind, before: String?) {
        val m = nm(ctx)
        val old = m.activeNotifications.filter { it.tag == tag(e.date) }
        old.forEach { m.cancel(it.tag, it.id) }
        m.notify(tag(e.date), (System.currentTimeMillis() / 1000 % 1_000_000).toInt(), build(ctx, Plan.title(e), Plan.body(e, kind, before)).build())
    }

    /** Haelt eine noch sichtbare Meldung leise aktuell. */
    fun refresh(ctx: Context, e: Entry) {
        val m = nm(ctx)
        val old = m.activeNotifications.firstOrNull { it.tag == tag(e.date) } ?: return
        val title = Plan.title(e)
        if (old.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() == title) return
        m.notify(old.tag, old.id, build(ctx, title, Plan.body(e, Kind.SILENT, null)).setOnlyAlertOnce(true).build())
    }

    fun problem(ctx: Context, text: String) = nm(ctx).notify("problem", 1, build(ctx, "Saalplan: keine Einteilung", text).build())

    /**
     * Mit eigenem Passkey genuegt der Knopf in der Meldung, der Rest laeuft im Hintergrund.
     * Sonst oeffnet Antippen die Anmeldung.
     */
    fun login(ctx: Context) {
        val s = Store(ctx)
        val open = PendingIntent.getActivity(ctx, 4, Intent(ctx, LoginActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val tap = s.fast && !s.needsFinger
        val b = build(ctx, "Saalplan: anmelden?", when {
            tap -> "Tippe auf „Anmelden“, dann hole ich die Einteilung."
            s.fast -> "Antippen und kurz mit Fingerabdruck oder PIN bestätigen."
            else -> "Antippen und mit Bitwarden bestätigen."
        }).setContentIntent(open)
        if (tap) b.addAction(Notification.Action.Builder(null as Icon?, "Anmelden",
            PendingIntent.getBroadcast(ctx, 5, Intent(ctx, AlarmReceiver::class.java).setAction("login"), PendingIntent.FLAG_IMMUTABLE))
            .setAuthenticationRequired(true).build())
        nm(ctx).notify("problem", 1, b.build())
    }

    fun working(ctx: Context) = nm(ctx).notify("problem", 1,
        build(ctx, "Saalplan: Anmeldung läuft …", "Einen Moment.").setOnlyAlertOnce(true).setTimeoutAfter(240_000).build())

    fun clearProblem(ctx: Context) = nm(ctx).cancel("problem", 1)

    fun test(ctx: Context) = nm(ctx).notify("test", (System.currentTimeMillis() / 1000 % 1_000_000).toInt(),
        build(ctx, "17.01. Saal 6 ✓", "Test\nHaus: DKH\nKoordinator: Muster\nHintergrund: Beispiel").build())
}
