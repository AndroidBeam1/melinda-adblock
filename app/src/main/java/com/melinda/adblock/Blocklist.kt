package com.melinda.adblock

import android.content.Context

/**
 * Embedded blocklist, loaded once from assets/blocklist.txt.
 * One domain per line, 80,616 ad/tracker domains, deduplicated, from the
 * StevenBlack unified hosts list (MIT licensed).
 * No blocklist is downloaded at runtime — this works offline.
 */
object Blocklist {
    @Volatile
    private var domains: HashSet<String>? = null

    fun load(context: Context): HashSet<String> {
        domains?.let { return it }
        val set = HashSet<String>()
        try {
            context.assets.open("blocklist.txt").bufferedReader().useLines { lines ->
                for (line in lines) {
                    val d = line.trim().lowercase()
                    if (d.isNotEmpty() && !d.startsWith("#")) set.add(d)
                }
            }
        } catch (e: Exception) {
            // If the asset is missing, the blocker simply allows everything
            // rather than crashing. The UI still works.
        }
        domains = set
        return set
    }

    fun size(context: Context): Int = load(context).size

    /**
     * True if the domain itself, or any parent domain, is on the list.
     * e.g. ads.example.com is blocked if example.com or ads.example.com is listed.
     */
    fun isBlocked(context: Context, domain: String): Boolean {
        val set = load(context)
        if (set.isEmpty()) return false
        var d = domain.lowercase().trimEnd('.')
        while (true) {
            if (set.contains(d)) return true
            val dot = d.indexOf('.')
            if (dot < 0) return false
            d = d.substring(dot + 1)
        }
    }
}
