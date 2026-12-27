package com.remottv.phone

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cek update lewat GitHub Releases API (latest) tanpa token.
 * - Otomatis maksimal sekali sehari (prefs "update_prefs", key last_auto_check).
 * - Aset yang diunduh: remot-tv.apk (modul tv) / remot-phone.apk (modul phone).
 * - Instalasi lewat FileProvider + konfirmasi user (ACTION_VIEW package installer).
 * - Android 7 (API 24-25): langsung ACTION_VIEW. Android 8+: cek REQUEST_INSTALL_PACKAGES.
 * Semua kegagalan jaringan ditangkap; tidak pernah crash.
 */
class UpdateChecker(private val ctx: Context) {

    data class Info(val version: String, val url: String, val notes: String)

    /** Rilis belum ada di GitHub (HTTP 404). */
    class NoReleaseException : Exception("Belum ada rilis")

    private val prefs = ctx.getSharedPreferences("update_prefs", Context.MODE_PRIVATE)

    fun currentVersion(): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0.0.0"
    } catch (_: Exception) {
        "0.0.0"
    }

    fun shouldAutoCheck(): Boolean {
        val last = prefs.getLong(KEY_LAST_AUTO, 0L)
        return System.currentTimeMillis() - last >= DAY_MS
    }

    fun markAutoChecked() {
        prefs.edit().putLong(KEY_LAST_AUTO, System.currentTimeMillis()).apply()
    }

    fun dismissedVersion(): String = prefs.getString(KEY_DISMISSED, "") ?: ""

    fun dismiss(version: String) {
        prefs.edit().putString(KEY_DISMISSED, version).apply()
    }

    /** @return Info rilis terbaru jika versinya lebih baru, atau null jika sudah terbaru. */
    fun check(): Info? {
        val body = httpGet(RELEASES_LATEST_URL)
        val json = JSONObject(body)
        val tag = json.optString("tag_name", "").trim()
        val version = tag.removePrefix("v").removePrefix("V")
        if (version.isBlank()) return null
        if (!isNewer(version, currentVersion())) return null
        val assets = json.optJSONArray("assets")
        var url = ""
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                if (a.optString("name", "") == assetName()) {
                    url = a.optString("browser_download_url", "")
                    break
                }
            }
        }
        if (url.isBlank()) return null
        return Info(version, url, json.optString("body", ""))
    }

    fun download(info: Info): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, assetName())
        if (out.exists()) out.delete()
        val conn = (URL(info.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "RemotTV")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            val code = conn.responseCode
            if (code == 302 || code == 301 || code == 303 || code == 307 || code == 308) {
                val loc = conn.getHeaderField("Location")
                if (!loc.isNullOrBlank()) {
                    conn.disconnect()
                    return downloadFrom(loc, out)
                }
            }
            if (code != 200) throw IllegalStateException("HTTP $code")
            conn.inputStream.use { input -> FileOutputStream(out).use { input.copyTo(it) } }
        } finally {
            try {
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
        if (!out.exists() || out.length() < 1024L) throw IllegalStateException("File APK tidak valid")
        return out
    }

    private fun downloadFrom(url: String, out: File): File {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "RemotTV")
        }
        try {
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            conn.inputStream.use { input -> FileOutputStream(out).use { input.copyTo(it) } }
        } finally {
            try {
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
        return out
    }

    /** Apakah perlu izin "Install unknown apps" (Android 8+). */
    fun needsInstallPermission(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !ctx.packageManager.canRequestPackageInstalls()
    }

    fun openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (_: Exception) {
            try {
                val i = Intent(Settings.ACTION_SECURITY_SETTINGS)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
            } catch (_: Exception) {
            }
        }
    }

    /** Buka paket installer sistem dengan URI FileProvider (dengan konfirmasi user). */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        val i = Intent(Intent.ACTION_VIEW)
        i.setDataAndType(uri, "application/vnd.android.package-archive")
        i.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_ACTIVITY_NEW_TASK
        )
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val chooser = Intent.createChooser(i, "Pasang update", null)
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(chooser)
    }

    private fun httpGet(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "RemotTV")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            val code = conn.responseCode
            if (code == 404) throw NoReleaseException()
            if (code != 200) throw IllegalStateException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            try {
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun assetName(): String = if (ctx.packageName == "com.remottv.tv") "remot-tv.apk" else "remot-phone.apk"

    companion object {
        private const val RELEASES_LATEST_URL = "https://api.github.com/repos/Pierrrxxxxx/remot-tv/releases/latest"
        private const val KEY_LAST_AUTO = "last_auto_check"
        private const val KEY_DISMISSED = "dismissed_version"
        private const val DAY_MS = 24L * 60L * 60L * 1000L

        fun isNewer(candidate: String, current: String): Boolean {
            val a = candidate.split(".", "-").mapNotNull { it.toIntOrNull() }
            val b = current.split(".", "-").mapNotNull { it.toIntOrNull() }
            val n = maxOf(a.size, b.size)
            for (i in 0 until n) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
