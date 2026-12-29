# Dawnstep

An Android alarm that only stops once you have got up, walked and solved puzzles. A Galaxy Watch app confirms the walking,
checks that you stay up, and can edit alarms.

- `core`: the rules (schedule, puzzles, step counting, watch messages), without Android
- `app`: the phone app
- `wear`: the watch app

## Testing

    ./check            everything, on emulators; never touches your phone or watch
    ./check --fast     logic tests and build checks only
    ./check --keep     leaves the emulators running, so the next run starts sooner
    ./check --devices  the link between the real phone and watch: adds an alarm on the watch and deletes it again

Runs in WSL, using the Android SDK installed on Windows. Screenshots and logs of failures go to `build/check`.

| Tests | Where | What they cover |
|---|---|---|
| logic | `core/src/test` | schedule and daylight saving, puzzles, recorded walks and cheats, watch messages |
| alarms | `app/src/androidTest` | adding, changing and deleting alarms, on the phone and from the watch |
| ringing | `app/src/androidTest` | whole mornings, every way to try to silence it, sound, recorded walks through the real alarm |
| watch | `wear/src/androidTest` | the watch's screens with a pretend phone, buzzing, stay-up check |
| restarts | `check` | killed, force-stopped, updated, rebooted, switched off, locked and in deep sleep |

Not covered, as emulators can't do it: real walking with the phone and watch together, how the watch's buzz feels while asleep,
and Samsung's own battery management overnight.
