package de.sampanzee.saalplan

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Sucht auf GitHub nach einer neuen Version und installiert sie auf Wunsch. */
object Updater {
    private const val API = "https://api.github.com/repos/sampanzee/saalplan/releases/latest"
    private const val CHANNEL = "updates"
    private const val CHECK_EVERY = 12 * 3600_000L
    private const val AGENT = "Saalplan (Android; github.com/sampanzee/saalplan)"

    data class Release(val code: Long, val name: String, val apkUrl: String)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("update", Context.MODE_PRIVATE)

    private fun httpGet(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", AGENT)
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    fun currentCode(ctx: Context): Long = ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode
    fun currentName(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    /** Neueste Version auf GitHub (Netzwerk). Die Zahl hinter dem letzten Punkt im Tag ist die Versionsnummer. */
    fun latest(): Release? {
        val o = JSONObject(String(httpGet(API)))
        val tag = o.optString("tag_name")
        val code = tag.substringAfterLast('.').toLongOrNull() ?: return null
        val assets = o.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk")) return Release(code, tag.removePrefix("v"), a.getString("browser_download_url"))
        }
        return null
    }

    /** Gemerkte neuere Version, falls es eine gibt (ohne Netzwerk). */
    fun pending(ctx: Context): Release? {
        val p = prefs(ctx)
        val code = p.getLong("code", 0)
        if (code <= currentCode(ctx)) return null
        return Release(code, p.getString("name", "") ?: "", p.getString("url", "") ?: "")
    }

    fun remember(ctx: Context, r: Release) = prefs(ctx).edit()
        .putLong("code", r.code).putString("name", r.name).putString("url", r.apkUrl)
        .putLong("checked", System.currentTimeMillis()).apply()

    /** Im Hintergrund hoechstens alle 12 Stunden nachsehen, bei neuer Version einmal benachrichtigen. */
    fun checkInBackground(ctx: Context) {
        val p = prefs(ctx)
        if (System.currentTimeMillis() - p.getLong("checked", 0) < CHECK_EVERY) return
        val r = runCatching { latest() }.getOrNull() ?: return
        remember(ctx, r)
        if (r.code > currentCode(ctx) && p.getLong("notified", 0) != r.code) {
            notify(ctx, r)
            p.edit().putLong("notified", r.code).apply()
        }
    }

    private fun notify(ctx: Context, r: Release) {
        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 10, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(2, Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Saalplan: Update verfügbar").setContentText("Version ${r.name} – zum Installieren antippen")
            .setContentIntent(open).setAutoCancel(true).build())
    }

    fun download(ctx: Context, r: Release): File {
        val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
        return File(dir, "saalplan.apk").apply { writeBytes(httpGet(r.apkUrl)) }
    }

    fun install(activity: Activity, f: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", f)
        activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
