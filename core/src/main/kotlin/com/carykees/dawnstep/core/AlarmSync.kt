package com.carykees.dawnstep.core

/** What the watch shows of an alarm. The phone keeps the rest, such as its sound. */
data class WatchAlarm(val id: Long, val hour: Int, val minute: Int, val days: Int, val enabled: Boolean) {
    fun encode() = "$id,$hour,$minute,$days,${if (enabled) 1 else 0}"

    companion object {
        fun decode(text: String): WatchAlarm? {
            val p = text.split(",").map { it.toLongOrNull() ?: return null }
            if (p.size != 5 || p[0] < 0 || p[1] !in 0..23 || p[2] !in 0..59 || p[3] !in 0..127 || p[4] !in 0..1) return null
            return WatchAlarm(p[0], p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4] == 1L)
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

    fun encode() = when (this) {
        is Save -> "$request save ${alarm.encode()}"
        is Delete -> "$request delete $id"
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
                else -> null
            }
        }
        fun decodeReply(text: String): Reply? {
            val p = text.split(" ")
            return Reply(p[0].toIntOrNull() ?: return null, Result.entries.find { it.name == p.getOrNull(1) } ?: return null)
        }
    }
}
