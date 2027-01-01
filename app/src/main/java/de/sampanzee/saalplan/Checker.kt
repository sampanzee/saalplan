package de.sampanzee.saalplan

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object Checker {
    private val lock = Mutex()
    private val HM = DateTimeFormatter.ofPattern("dd.MM. HH:mm")

    suspend fun run(ctx: Context, tappedAt: Long = 0): Boolean = lock.withLock {
        val s = Store(ctx)
        if (!s.ready) { s.status = "Bitte zuerst Adresse und Namen eintragen."; return@withLock false }
        val presence = if (tappedAt > 0 && s.fast) Presence(tappedAt) else null
        val today = LocalDate.now()
        val workday = Plan.nextWorkday(today)
        val until = maxOf(workday, today.plusDays(4))
        try {
            val read = Reader(ctx, s.url, presence).read(today, until)
            val now = LocalDateTime.now()
            val old = s.days.associateBy { it.date }
            val fresh = old.filterKeys { !it.isBefore(today) }.toMutableMap()
            val news = mutableListOf<Entry>()
            for (day in read) {
                // Leere Tage oder ein verschwundener Versand-Vermerk heissen: noch nicht fertig geladen.
                if (!day.hasNames) continue
                val e = Plan.entryFor(day, s.name)
                if (old[e.date]?.sent?.any { it !in e.sent } == true) continue
                fresh[e.date] = e
                if (e.date.isAfter(today) && !now.toLocalTime().isBefore(Plan.START)) news += e
            }
            // Der spaeteste Tag zuerst: Handy und Uhr zeigen die neueste Meldung oben, also steht der naechste Tag oben.
            for (e in news.sortedByDescending { it.date }) if (announce(ctx, s, e, workday, today)) delay(2_000)
            s.days = fresh.values.sortedBy { it.date }
            s.failures = 0
            s.warned = ""
            Notify.clearProblem(ctx)
            s.worked = true
            val next = fresh[workday]
            s.status = "Zuletzt geprüft: ${now.format(HM)}\n" + when {
                next == null -> "Plan für ${Plan.shortDay(workday)} ist noch leer."
                next.items.isEmpty() -> "${Plan.shortDay(workday)}: „${s.name}“ steht nicht im Plan."
                else -> Plan.title(next)
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            s.failures += 1
            s.status = "${LocalDateTime.now().format(HM)}: ${e.message ?: "Unbekannter Fehler"}"
            if (tappedAt > 0) {
                // Unterschrieben, aber abgelehnt: Dann reicht der Seite das Tippen allein nicht.
                if (e is LoginNeeded && presence?.used == true) s.needsFinger = true
                if (e is LoginNeeded) Notify.login(ctx) else Notify.problem(ctx, e.message ?: "Plan konnte nicht geladen werden.")
            } else if (s.worked && (e is LoginNeeded || s.failures >= 4) && s.warned != today.toString()) {
                s.warned = today.toString()
                if (e is LoginNeeded) Notify.login(ctx)
                else Notify.problem(ctx, e.message ?: "Plan konnte nicht geladen werden.")
            }
            false
        } finally {
            runCatching { Updater.checkInBackground(ctx) }
            PlanWidget.updateAll(ctx)
        }
    }

    private fun announce(ctx: Context, s: Store, e: Entry, workday: LocalDate, today: LocalDate): Boolean {
        val prev = s.alerted(e.date)
        val kind = Plan.decide(prev, e, !e.date.isAfter(workday))
        when (kind) {
            Kind.NONE -> Unit
            Kind.SILENT -> Notify.refresh(ctx, e)
            else -> {
                Notify.alert(ctx, e, kind, prev?.label)
                s.setAlerted(e.date, Plan.alertedFrom(e), today)
                return true
            }
        }
        return false
    }

    private fun done(ctx: Context): Boolean {
        val s = Store(ctx)
        val e = s.days.firstOrNull { it.date == Plan.nextWorkday(LocalDate.now()) } ?: return false
        return s.failures == 0 && (e.allFinal || e.sent.containsAll(Plan.HOUSES))
    }

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(ctx, 1, Intent(ctx, AlarmReceiver::class.java).setAction("check"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val at = Plan.nextCheck(LocalDateTime.now(), done(ctx)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    fun enqueue(ctx: Context, tappedAt: Long = 0) {
        WorkManager.getInstance(ctx).enqueueUniqueWork("check", if (tappedAt > 0) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<CheckWorker>()
                .setInputData(workDataOf("tappedAt" to tappedAt))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build())
    }
}

class CheckWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        try { Checker.run(applicationContext, inputData.getLong("tappedAt", 0)) } finally { Checker.schedule(applicationContext) }
        return Result.success()
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        // Erst den naechsten Wecker stellen, damit die Kette auch bei einem Abbruch weiterlaeuft.
        Checker.schedule(ctx)
        if (i.action == "login") {
            Notify.working(ctx)
            return Checker.enqueue(ctx, System.currentTimeMillis())
        }
        if (i.action == "check") Checker.enqueue(ctx) else PlanWidget.updateAll(ctx)
    }
}
