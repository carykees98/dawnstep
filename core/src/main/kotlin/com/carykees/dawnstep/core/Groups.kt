package com.carykees.dawnstep.core

/** Alarm groups are only a name that alarms share. A group exists while an alarm has its name. */
object Groups {
    const val MAX_LENGTH = 30

    /** A typed name made fit to store, or null if there is nothing left. Reuses a group whose name differs only in capitals. */
    fun clean(typed: String, existing: Collection<String> = emptyList()): String? {
        val name = typed.trim().replace(Regex("\\s+"), " ").take(MAX_LENGTH).trim()
        return if (name.isEmpty()) null else existing.find { it.equals(name, ignoreCase = true) } ?: name
    }

    fun summary(on: Int, all: Int) = when (on) {
        0 -> "Off"
        all -> if (all == 1) "On" else "All on"
        else -> "$on of $all on"
    }

    /** Alarms outside any group come first, then each group by name. Alarms keep their order. */
    fun <T> arrange(alarms: List<T>, group: (T) -> String?): Pair<List<T>, List<Pair<String, List<T>>>> {
        val (loose, grouped) = alarms.partition { group(it) == null }
        return loose to grouped.groupBy { group(it)!! }.toList().sortedBy { it.first.lowercase() }
    }
}
