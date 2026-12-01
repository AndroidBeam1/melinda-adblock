package com.melinda.adblock

import android.content.Context

/**
 * Embedded blocklist, loaded once from assets/blocklist-part01..20.txt
 * (the 1.6 MB list is split in twenty ~80 KB parts so it can be pushed via the GitHub API).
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
        for (name in listOf("blocklist.txt", "blocklist-part01.txt", "blocklist-part02.txt", "blocklist-part03.txt", "blocklist-part04.txt", "blocklist-part05.txt", "blocklist-part06.txt", "blocklist-part07.txt", "blocklist-part08.txt", "blocklist-part09.txt", "blocklist-part10.txt", "blocklist-part11.txt", "blocklist-part12.txt", "blocklist-part13.txt", "blocklist-part14.txt", "blocklist-part15.txt", "blocklist-part16.txt", "blocklist-part17.txt", "blocklist-part18.txt", "blocklist-part19.txt", "blocklist-part20.txt")) {
            try {
                context.assets.open(name).bufferedReader().useLines { lines ->
                    for (line in lines) {
                        val d = line.trim().lowercase()
                        if (d.isNotEmpty() && !d.startsWith("#")) set.add(d)
                    }
                }
            } catch (e: Exception) {
                // Missing part: skip it; the blocker allows what it cannot list
                // rather than crashing. The UI still works.
            }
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
