package com.carykees.dawnstep.core

import java.net.URLDecoder
import java.net.URLEncoder

// Names are encoded so that they can't contain the separators used below.
private fun pack(name: String) = URLEncoder.encode(name, "UTF-8")
private fun unpack(text: String) = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrNull()?.takeIf { it.isNotBlank() }

/** What the watch shows of an alarm. The phone keeps the rest, such as its sound. */
data class WatchAlarm(val id: Long, val hour: Int, val minute: Int, val days: Int, val enabled: Boolean, val group: String? = null) {
    fun encode() = "$id,$hour,$minute,$days,${if (enabled) 1 else 0}" + if (group != null) ",${pack(group)}" else ""

    companion object {
        fun decode(text: String): WatchAlarm? {
            val all = text.split(",")
            val p = all.take(5).map { it.toLongOrNull() ?: return null }
            if (p.size != 5 || all.size > 6 || p[0] < 0 || p[1] !in 0..23 || p[2] !in 0..59 || p[3] !in 0..127 || p[4] !in 0..1) return null
            return WatchAlarm(p[0], p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4] == 1L, all.getOrNull(5)?.let { unpack(it) ?: return null })
        }
        fun encodeAll(alarms: List<WatchAlarm>) = alarms.joinToString(";") { it.encode() }
        fun decodeAll(text: String) = if (text.isEmpty()) emptyList() else text.split(";").mapNotNull(::decode)
    }
}

/** A change made on the watch. The phone applies it and answers with [Reply], since only the phone sets alarms. */
sealed interface WatchEdit {
    /** Matches a reply to its request. */
    val request: Int
    /** An alarm with id 0 is new. */
    data class Save(override val request: Int, val alarm: WatchAlarm) : WatchEdit
    data class Delete(override val request: Int, val id: Long) : WatchEdit
    /** Switches a whole group. */
    data class Group(override val request: Int, val name: String, val on: Boolean) : WatchEdit

    fun encode() = when (this) {
        is Save -> "$request save ${alarm.encode()}"
        is Delete -> "$request delete $id"
        is Group -> "$request ${if (on) "group-on" else "group-off"} ${pack(name)}"
    }

    enum class Result { OK, RINGING, FAILED }
    data class Reply(val request: Int, val result: Result) {
        fun encode() = "$request ${result.name}"
    }

    companion object {
        fun decode(text: String): WatchEdit? {
            val p = text.split(" ")
            if (p.size != 3) return null
            val request = p[0].toIntOrNull() ?: return null
            return when (p[1]) {
                "save" -> WatchAlarm.decode(p[2])?.let { Save(request, it) }
                "delete" -> p[2].toLongOrNull()?.let { Delete(request, it) }
                "group-on", "group-off" -> unpack(p[2])?.let { Group(request, it, p[1] == "group-on") }
                else -> null
            }
        }
        fun decodeReply(text: String): Reply? {
            val p = text.split(" ")
            return Reply(p[0].toIntOrNull() ?: return null, Result.entries.find { it.name == p.getOrNull(1) } ?: return null)
        }
    }
}
