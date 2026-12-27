package com.remottv.tv

import android.content.Context

/**
 * Daftar pengecualian: aplikasi yang tidak ikut "Tutup Semua" (TV maupun API),
 * tersimpan permanen di SharedPreferences.
 */
object Exclusions {
    private const val PREFS = "remot_tv_settings"
    private const val KEY = "excluded_packages"

    fun load(context: Context): Set<String> {
        return try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getStringSet(KEY, null)?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun save(context: Context, packages: Set<String>) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putStringSet(KEY, HashSet(packages))
                .apply()
        } catch (_: Exception) {
        }
    }

    fun setExcluded(context: Context, pkg: String, excluded: Boolean): Set<String> {
        val cur = load(context).toMutableSet()
        if (excluded) cur.add(pkg) else cur.remove(pkg)
        save(context, cur)
        return cur
    }

    fun isExcluded(context: Context, pkg: String): Boolean = load(context).contains(pkg)

    /** Filter daftar package agar pengecualian dan Remot TV sendiri tidak ikut ditutup. */
    fun filterCloseAll(context: Context, packages: List<String>): List<String> {
        val ex = load(context)
        val self = context.packageName
        return packages.filter { it.isNotBlank() && it != self && !ex.contains(it) }
    }
}
