package com.carykees.dawnstep.core

/** Messages between the phone and the watch. */
object WatchProtocol {
    /** Phone to watch, repeated every [HEARTBEAT_MS] while ringing. Payload is [LOUD] or [QUIET]. */
    const val RING = "/dawnstep/ring"
    const val RING_STOP = "/dawnstep/ring-stop"
    /** Phone to watch: record motion. Payload is the recording's name. */
    const val RECORD = "/dawnstep/record"
    const val RECORD_STOP = "/dawnstep/record-stop"
    /** Watch to phone: the recording has started. Payload is its name. */
    const val RECORDING = "/dawnstep/recording"

    /** Watch to phone, every [MOTION_MS] while ringing: [MOVING], [STILL] or [UNKNOWN]. */
    const val MOTION = "/dawnstep/motion"
    /** Phone to watch: the alarm was solved, watch for going back to bed. */
    const val STAY_UP = "/dawnstep/stay-up"
    /** Watch to phone: the wearer seems to be back in bed. */
    const val ASLEEP = "/dawnstep/asleep"

    /** Shared data item holding all alarms, written by the phone. */
    const val ALARMS = "/dawnstep/alarms"
    const val ALARMS_KEY = "alarms"
    /** Watch to phone: a [WatchEdit]. */
    const val EDIT = "/dawnstep/edit"
    /** Phone to watch: a [WatchEdit.Reply]. */
    const val EDITED = "/dawnstep/edited"

    const val MOTION_MS = 500L
    const val MOVING = "moving"
    const val STILL = "still"
    /** Not worn, or no sensor readings: the phone must decide alone. */
    const val UNKNOWN = "unknown"

    const val LOUD = "loud"
    /** The user is walking or solving: stop buzzing, which would also disturb the watch's motion readings. */
    const val QUIET = "quiet"

    const val HEARTBEAT_MS = 5_000L
    /** With no word from the phone for this long, the watch stops buzzing rather than buzz forever. */
    const val LOST_MS = 60_000L
}
