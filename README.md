<div align="center">

<img src="docs/logo.svg" width="112" alt="Dawnstep logo: a clock rising like the sun">

# Dawnstep

**An Android alarm that only stops once you're out of bed and walking.**

<img src="docs/list.png" width="190" alt="The alarm list, with the time until the next alarm at the top">
<img src="docs/edit.png" width="190" alt="Editing an alarm: time, days, puzzle and sound">
<img src="docs/walk.png" width="190" alt="The alarm ringing: three steps to go">
<img src="docs/tiles.png" width="190" alt="The memory tiles puzzle">

</div>

There is no snooze. To silence the alarm you walk 15 steps and solve a puzzle, three times over. A Galaxy Watch, if you
wear one, checks that you're really walking, and rings the alarm again if you go back to bed.

I built it for my own phone and watch: a Galaxy S24 Ultra and a Galaxy Watch 7. It isn't on the Play Store.

## How it works

1. **It rings**, over the lock screen, at 70% volume or more, even in silent mode or with alarms allowed in Do Not Disturb.
2. **You walk 15 steps**, holding the phone so you can read it. The puzzle doesn't exist until the walk is done.
3. **You solve the puzzle**: math (easy, medium or hard) or repeating a pattern of tiles. A mistake gets you a new one.
   The sound is softer while you walk and solve, and returns to full if you stop for 20 seconds.
4. **Do that three times** and it goes quiet.
5. **Stay up.** For the next 15 minutes the watch checks that you keep moving. If you lie still for about five minutes, the
   alarm starts over.

## Groups

Hold an alarm, or tap the tick at the top, to select several. You can then delete them together, or put them in a group with its own
switch. Switching a group off turns its alarms off. Switching it back on restores the ones that were on. An alarm that's shown as on
always rings, whatever group it's in.

## What doesn't work as a way out

- Back, Home, or turning the volume down
- Closing or updating the app, or restarting the phone, even before it's unlocked
- Switching the phone off: an alarm missed by less than an hour rings when it's back on
- Bouncing or shaking the phone in bed
- Deleting the alarm from the watch while it rings

**Force stop** in Android's settings does silence it, until you next open the app. Moving the phone and your watch arm
together convincingly enough can also fool the step counter. The stay-up check is there for that.

If the motion sensor stops working, the alarm offers ten hard math problems in place of the walking.

## On the watch

<img src="docs/watch.png" width="190" align="right" alt="Editing an alarm on the watch">

The watch app is optional. With it, the watch:

- buzzes along with the alarm
- confirms that your arm is moving as it does in a walk, so bouncing the phone in one hand doesn't count
- checks that you stay up afterwards
- lets you add and delete alarms, switch them and their groups on and off, and change their time and days

The puzzle, the sound and the groups are set on the phone. If the watch is off your wrist or out of reach, the phone decides alone.

<br clear="right">

## Install

You need Android 14 or later. For the watch app, which is optional, you need Wear OS 5 or later.

**On the phone**

1. Download `dawnstep-phone.apk` from the [latest release](https://github.com/carykees98/dawnstep/releases/latest) and open it. Android
   will ask you to allow installs from your browser. Samsung's **Auto Blocker** may also need to be off while you install.
2. In Dawnstep, open **Settings** (the sliders icon) and turn on everything in the first group.
3. On a Samsung phone, check that Dawnstep isn't listed under **Settings → Battery → Background usage limits** as a sleeping app.
4. Tap **Test alarm** to try it. Only a test has an **End test** button.

Step counting has only been tuned on one person's walk so far. **Keep a second alarm as a backup** until you trust it. To silence the
alarm you have to be able to walk, so it isn't suitable if some mornings you can't.

**On the watch**

A watch can't open downloaded apps by itself, so this part needs a computer with
[adb](https://developer.android.com/tools/releases/platform-tools). Turn on developer options and wireless debugging on the watch, and pair it
as described in [Google's guide](https://developer.android.com/training/wearables/get-started/debugging). Then download `dawnstep-watch.apk` and run:

```sh
adb -s WATCH-ADDRESS install dawnstep-watch.apk
```

Install both apps from the same release, or they can't talk to each other. To update, install the newer version over the old one. Your
alarms are kept.

## Privacy

The app has no account, ads or analytics, and doesn't ask for internet access. Alarms are stored on the phone and shared only with
your own watch, through Google Play services.

## Development

| Folder | What's in it |
|---|---|
| `core` | The rules, without Android: schedule, puzzles, step counting, watch messages |
| `app` | The phone app |
| `wear` | The watch app |

Phones' built-in step detectors can miss steps when the phone is held flat to be read, so Dawnstep counts them itself from the
accelerometer. It looks for the body's up-and-down bounce together with the sideways sway that hand-bouncing lacks. It was tuned on
recordings of real walks and real attempts to cheat, which are in `core/src/test/resources` and are replayed by the tests.

### Building

You need JDK 21 and the Android SDK, with its location in `local.properties` as `sdk.dir=...`.

```sh
./gradlew :app:assembleDebug :wear:assembleDebug
```

Debug builds are signed with your own debug key, so they can't be installed over a release. Release builds are signed only if
`~/.dawnstep/signing.properties` exists, with `file`, `alias` and `password`.

### Tests

```sh
./check            # everything, on emulators; never touches your phone or watch
./check --fast     # logic tests and build checks only
./check --keep     # leaves the emulators running, so the next run starts sooner
./check --devices  # the link between a real phone and watch: adds an alarm on the watch and deletes it again
```

`./gradlew dawnstepCheck` does the same as `./check`, and `./gradlew :core:test` runs only the logic tests. Gradle's own
`connectedAndroidTest` is switched off: it runs on whatever is connected and then uninstalls the app, which would erase the alarms on a
real phone.

A full run takes about four minutes. The script is written for WSL, with the Android SDK and an emulator on Windows. Screenshots
and logs of failures go to `build/check`.

| Tests | Where | What they cover |
|---|---|---|
| logic | `core/src/test` | Schedule and daylight saving, puzzles, recorded walks and cheats, watch messages |
| alarms | `app/src/androidTest` | Adding, changing and deleting alarms, on the phone and from the watch |
| ringing | `app/src/androidTest` | Whole mornings, ways to try to silence it, sound, recorded walks through the real alarm |
| watch | `wear/src/androidTest` | The watch's screens with a pretend phone, buzzing, the stay-up check |
| restarts | `check` | Killed, force-stopped, updated, restarted, switched off, locked and in deep sleep |

Emulators can't test real walking with a phone and watch together, how the buzz feels while asleep, or Samsung's battery management
overnight.

### Releasing

GitHub runs the logic tests and builds both apps on every push. It can't run the emulator tests, so run `./gradlew dawnstepCheck` first.
To publish a version:

1. Raise `versionCode` and `versionName` in both `app/build.gradle.kts` and `wear/build.gradle.kts`.
2. Describe what changed in `docs/releases/v0.1.1.md`, named after the version.
3. Commit, then push a tag: `git tag -a v0.1.1 -m "Dawnstep 0.1.1" && git push origin main v0.1.1`.
4. Approve the **Release** run on the repo's **Actions** page. It then signs both apps and publishes them.

## License

[MIT](LICENSE)
