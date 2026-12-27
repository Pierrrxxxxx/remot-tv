package com.remottv.tv

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Process
import android.provider.Settings
import android.util.LruCache
import android.view.inputmethod.InputMethodManager

/**
 * Satu sumber daftar aplikasi untuk layar TV maupun endpoint /api/apps di HP.
 *
 * Aturan:
 * - Paket yang selalu dikecualikan: Remot TV sendiri, launcher/home, keyboard/IME,
 *   aplikasi sistem, dan CetusPlay.
 * - Default hanya aplikasi yang kemungkinan berjalan: ApplicationInfo.FLAG_STOPPED dibuang.
 * - "Aktif" = package muncul di ActivityManager.getRunningServices (berfungsi di Android 7;
 *   di Android 8+ API ini dibatasi sistem untuk service milik sendiri).
 * - Urutan memakai UsageStatsManager jika izin Usage Access tersedia; jika tidak,
 *   fallback ke "Aktif" lebih dulu lalu nama.
 */
data class TvApp(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    val active: Boolean,
    val stopped: Boolean,
    val lastUsed: Long
)

/**
 * Cache ikon aplikasi di memori (LruCache). Ikon dimuat di background thread oleh pemanggil
 * (UI TV memakai iconExecutor) lalu disimpan di sini agar daftar berikutnya instan.
 */
object AppIconCache {
    private val cache = object : LruCache<String, Drawable>(160) {}

    fun peek(pkg: String): Drawable? = try {
        synchronized(cache) { cache.get(pkg) }
    } catch (_: Exception) {
        null
    }

    fun put(pkg: String, icon: Drawable) {
        try {
            synchronized(cache) { cache.put(pkg, icon) }
        } catch (_: Exception) {
        }
    }

    fun load(context: Context, pkg: String): Drawable? {
        peek(pkg)?.let { return it }
        val d = try {
            context.packageManager.getApplicationIcon(pkg)
        } catch (_: Exception) {
            null
        }
        if (d != null) put(pkg, d)
        return d
    }
}

object AppRepository {

    fun hasUsageAccess(context: Context): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    fun loadIcon(context: Context, pkg: String): Drawable? = AppIconCache.load(context, pkg)

    fun loadApps(context: Context, includeAll: Boolean): List<TvApp> {
        val pm = context.packageManager
        val excluded = excludedPackages(context, pm)
        val running = runningServicePackages(context)
        val usage = usageMap(context)

        val launcherIntent = Intent(Intent.ACTION_MAIN, null)
        launcherIntent.addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = try {
            pm.queryIntentActivities(launcherIntent, 0)
        } catch (_: Exception) {
            emptyList()
        }

        val result = HashMap<String, TvApp>()
        for (ri in resolved) {
            val ai = ri.activityInfo?.applicationInfo ?: continue
            val pkg = ai.packageName ?: continue
            if (pkg.isBlank() || pkg in excluded) continue
            if (result.containsKey(pkg)) continue

            // Aplikasi sistem (termasuk system app yang sudah di-update) tidak ditampilkan.
            val sysFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            if ((ai.flags and sysFlags) != 0) continue

            val label = try {
                ri.loadLabel(pm)?.toString() ?: pkg
            } catch (_: Exception) {
                pkg
            }
            if (isCetusPlay(pkg, label)) continue

            val stopped = (ai.flags and ApplicationInfo.FLAG_STOPPED) != 0
            if (stopped && !includeAll) continue

            // Ikon diambil dari cache bila ada; pemuatan async dilakukan oleh pemanggil.
            val icon = AppIconCache.peek(pkg)
            result[pkg] = TvApp(
                packageName = pkg,
                label = label,
                icon = icon,
                active = running.contains(pkg),
                stopped = stopped,
                lastUsed = usage[pkg] ?: 0L
            )
        }

        val list = result.values.toList()
        return if (usage.isNotEmpty()) {
            list.sortedWith(
                compareByDescending<TvApp> { it.lastUsed }
                    .thenByDescending { it.active }
                    .thenBy { it.label.lowercase() }
            )
        } else {
            list.sortedWith(
                compareByDescending<TvApp> { it.active }
                    .thenBy { it.label.lowercase() }
            )
        }
    }

    private fun isCetusPlay(pkg: String, label: String): Boolean {
        val p = pkg.lowercase()
        val l = label.lowercase()
        return p.contains("cetusplay") || p.contains("cetus.play") || p.contains("cetusplaytv") ||
            l.contains("cetusplay") || l.contains("cetus play")
    }

    private fun excludedPackages(context: Context, pm: PackageManager): Set<String> {
        val out = HashSet<String>()
        out.add(context.packageName)

        // Launcher / home screen.
        val homeIntent = Intent(Intent.ACTION_MAIN)
        homeIntent.addCategory(Intent.CATEGORY_HOME)
        try {
            pm.queryIntentActivities(homeIntent, 0).forEach { ri ->
                ri.activityInfo?.packageName?.let { out.add(it) }
            }
        } catch (_: Exception) {
        }
        try {
            pm.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName?.let { out.add(it) }
        } catch (_: Exception) {
        }

        // Keyboard / Input Method.
        try {
            val imeIntent = Intent("android.view.InputMethod")
            pm.queryIntentServices(imeIntent, 0).forEach { si ->
                si.serviceInfo?.packageName?.let { out.add(it) }
            }
        } catch (_: Exception) {
        }
        try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.enabledInputMethodList?.forEach { info ->
                info.packageName?.let { out.add(it) }
            }
            imm?.inputMethodList?.forEach { info ->
                info.packageName?.let { out.add(it) }
            }
        } catch (_: Exception) {
        }
        try {
            val def = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD
            )
            if (!def.isNullOrBlank()) {
                ComponentName.unflattenFromString(def)?.packageName?.let { out.add(it) }
            }
        } catch (_: Exception) {
        }

        return out
    }

    private fun runningServicePackages(context: Context): Set<String> {
        val out = HashSet<String>()
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val services = am.getRunningServices(Int.MAX_VALUE) ?: return out
            for (rs in services) {
                val pkg = rs.service?.packageName ?: continue
                out.add(pkg)
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun usageMap(context: Context): Map<String, Long> {
        if (!hasUsageAccess(context)) return emptyMap()
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val end = System.currentTimeMillis()
            val start = end - 7L * 24L * 60L * 60L * 1000L
            val stats = usm.queryAndAggregateUsageStats(start, end) ?: return emptyMap()
            val map = HashMap<String, Long>()
            for ((pkg, s) in stats) {
                map[pkg] = s.lastTimeUsed
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
