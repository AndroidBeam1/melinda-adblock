package com.melinda.adblock

import android.content.Context
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared state between the VPN service and the UI.
 * Counters live in memory and are also saved to SharedPreferences when the
 * service stops, so they survive an app restart.
 */
object AdBlockStats {
    val blocked = AtomicLong(0)
    val allowed = AtomicLong(0)
    val recentBlocked = CopyOnWriteArrayList<String>()

    fun recordBlocked(domain: String) {
        blocked.incrementAndGet()
        recentBlocked.add(0, domain)
        while (recentBlocked.size > 50) {
            recentBlocked.removeAt(recentBlocked.size - 1)
        }
    }

    fun recordAllowed() {
        allowed.incrementAndGet()
    }
}

/** Whitelist + pause state, stored in SharedPreferences so both the UI and the service see it. */
object AdBlockStore {
    private const val PREFS = "adblock_prefs"
    private const val KEY_WHITELIST = "whitelist"
    private const val KEY_PAUSE_UNTIL = "pause_until"
    private const val KEY_BLOCKED = "blocked_total"
    private const val KEY_ALLOWED = "allowed_total"

    fun getWhitelist(context: Context): MutableSet<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_WHITELIST, emptySet())?.toMutableSet() ?: mutableSetOf()
    }

    fun addWhitelist(context: Context, domain: String) {
        val set = getWhitelist(context)
        set.add(domain.trim().lowercase().trimStart('.'))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_WHITELIST, set).apply()
    }

    fun isWhitelisted(context: Context, domain: String): Boolean {
        val list = getWhitelist(context)
        if (list.isEmpty()) return false
        var d = domain.lowercase()
        while (true) {
            if (list.contains(d)) return true
            val dot = d.indexOf('.')
            if (dot < 0) return false
            d = d.substring(dot + 1)
        }
    }

    fun getPauseUntil(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_PAUSE_UNTIL, 0L)

    fun setPauseUntil(context: Context, untilMillis: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong(KEY_PAUSE_UNTIL, untilMillis).apply()
    }

    fun isPaused(context: Context): Boolean = System.currentTimeMillis() < getPauseUntil(context)

    fun saveCounters(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_BLOCKED, AdBlockStats.blocked.get())
            .putLong(KEY_ALLOWED, AdBlockStats.allowed.get())
            .apply()
    }

    fun loadCounters(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        AdBlockStats.blocked.set(prefs.getLong(KEY_BLOCKED, 0L))
        AdBlockStats.allowed.set(prefs.getLong(KEY_ALLOWED, 0L))
    }
}
