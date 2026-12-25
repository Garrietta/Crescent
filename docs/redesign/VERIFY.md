# Checking the redesign

## Five minutes on the phone

Install `Crescent-preview.apk` from the [preview release](https://github.com/Garrietta/Crescent/releases/tag/preview). It goes over build 45, keeps everything, and build 45 goes back over it.

1. **Unfolded, open any chat.** Your keys should be where they were. The exception is a key that H1 or H3 in the [audit](AUDIT.md) had bent out of shape: one that had grown oddly wide, or lay on its neighbour, goes back into its row, once. In a simulated phone with the old mistake in it, Y moved 2.8 mm that way and T 1.6; on phones without it no key moved more than 0.1 mm. Anything beyond that is a bug worth stopping for, and **Fit**, **Undo the last change to my keys** takes that screen back to how the update found it.
2. **Fold it.** The same.
3. **Hold space.** Slide to Layout, let go, pick another layout, type on it. That is the button that used to crash.
4. **Type a few lines the way you do**, with mistakes. Space fixes, delete right after puts your word back.
5. **Slide on space, slide left on delete.** Nothing should happen by accident in ordinary typing. If the arc or the cursor ever opens when you only wanted a space, make **How long to hold** longer in *Space and delete*, or switch the slide off, and tell me.
6. **A sign-in.** Your password manager's logins should sit above the keys, which they never did before: the line went blank instead. Touch one and the page is filled in. If yours don't come, *Clipboard and privacy*, **Password manager** says what happened.
7. **Copy a password from it.** The keyboard should show dots.
8. **Take a typing test** on the unfolded screen, make its changes, then touch **Undo**. The folded keyboard should not have changed at all. Then take three in a row and accept each: the letters should come nearer to your thumbs every time. They used to wander off again from the second one on (audit item C4).
9. **Open Crescent.** Touch the space bar, a letter, the word line. Try *Finish* under *Keys and look*: Pebble is the look you had.

## Build and test

```
./gradlew testDebugUnitTest        # the typing rules, touch, scenes, words, palettes, the solver
./gradlew assembleRelease          # shrunk, optimised, with the startup profile
python3 tools/check_apk.py app/build/outputs/apk/release/app-release.apk 1
bash tools/emulator/run.sh         # with an API 35 emulator running
```

GitHub runs all of it on every push to `redesign`: **Preview APK** for the first three, **Emulator** for the last, whose screenshots and log land on the branch `ci-out/redesign`. The emulator run does what you would do, folded and unfolded:

- every layout, every kind of field, typing, correcting, swiping, the tools, and the whole keyboard by name, as TalkBack uses it; 24 random hands through every layout
- voice, from the microphone to the text, and the AI review, from the question to the moved key and back, with a server of its own in place of Whisper, Gemini and Groq
- with the build people install, in somebody else's app: signing in with a saved login, writing, finding an emoji, pasting a picture, the spell checker's marks, and writing with a finger that explores, as TalkBack has it
- the update from the release you have, a restart, and back; the app updating itself; the change to another signing key

## Measure

On your phone, with USB debugging on. Do it folded, then unfolded. The number has to be that of the build on the phone, or Android won't install over it.

```
CRESCENT_BUILD=45 ./gradlew assembleDebug assembleDebugAndroidTest
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.garrietta.crescent.VitalsHere com.garrietta.crescent.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s VITALS
```

It opens the keyboard four times, types two hundred keys in a private field, which teaches it nothing, changes layout and back, and prints main-thread time, garbage and tap-to-text per key. Install the preview or the release over it again afterwards: a debug build is slower. (Once your builds are signed with your own key, run both of these APKs through `tools/sign.sh` first.) How long the very first keyboard took is in the log of any build, this one or the one you install: `adb logcat -d -s Crescent`. For frames while you type yourself:

```
adb shell dumpsys gfxinfo com.garrietta.crescent reset
# type for a minute
adb shell dumpsys gfxinfo com.garrietta.crescent | grep -E "Janky|percentile"
```

The budgets those numbers are held to are in [AUDIT.md](AUDIT.md#budgets), with what the emulator measured.

## What carries over

| | |
|---|---|
| Thumb measurements, layouts, what was learned, typing tests | Same files, same format (`ergo_*.json`, `tests_*.json`). A layout keeps the height it was saved with, so no key moves; a taller navigation bar holds it higher only while it is there. Four entries are new (`room`, `place`, `thumbs`, `typed`), which build 45 ignores. Checked both ways with files written by build 45's own code (`CarriesOver`), and with the two APKs themselves (`tools/emulator/upgrade.py`) |
| Settings and API keys | Same store, same names. New settings only add names |
| Key size, width and height | Each screen starts from the one size you had, and keeps its own from the first change on |
| Words, phrases, swipes, email addresses, clips | Same files, same format |
| Keyboard, setup and test ids | `com.garrietta.crescent/.CrescentIME` and the four other root classes keep their names, so Android keeps Crescent switched on |
| Updates | Same `latest` release, same `Crescent-<build>.apk` |
| Typing log | Same `crescent-typing-log/1` |

Nothing has to be migrated by hand. The fit of each screen is also kept aside once, as the update found it: **Fit**, **Undo the last change to my keys** goes back to it. Three looks are gone: tiles, freeform shapes, and pads that flow down to the edge. Whatever you had chosen is still stored, just not read. *One plate* survives as a switch in **Fit**.

## Going back

- **From the preview:** install `Crescent-45.apk` from the `latest` release over it. Every file it reads is as it left it, or in the same format. It knows only one key size, so a screen whose size you changed in the preview goes back to the size you had before. And it forgets again: audit item C3 is in build 45, so what everyday typing taught either build is gone after its next start.
- **After merging:** revert the merge. The next build of `main` is the old keyboard with a higher number, and the updater offers it.

## Rotating the signing key

Audit item C1. The key that signs every build is in the public repository, with its password. Until it is replaced, install Crescent only from its own updater or its own release page. This one is a job for you, because the new key must never be in a chat, a commit or a log:

1. On your own computer, in a copy of this repository, run `bash tools/new_key.sh`. It needs Java, and `apksigner` from Android's build tools. It makes a key with a password, has the old key vouch for the new one, and puts everything in `~/crescent-key`. Nothing leaves the computer unless you answer yes to its one question: if you are signed in to GitHub's `gh`, it can store the three secrets for you.
2. Otherwise make them yourself: on GitHub, **Settings**, **Secrets and variables**, **Actions**, three secrets named like the three `SIGNING_….txt` files, each with what is in its file.
3. Let `main` build again. `tools/sign.sh` signs that build with both keys, so it installs over the one you have and keeps everything.

From the moment such a build is on the phone, Android refuses anything signed with the old key alone. That includes every build from before the change, so going back then means a fresh install. Keep a copy of `~/crescent-key` somewhere safe: without it there are no more updates at all.

Without the three secrets nothing changes. The emulator run rehearses the whole change with a throwaway key and the same two scripts (`tools/emulator/newkey.sh`): the new build installs over the old one, what was stored is still there, Crescent is still the keyboard, and the old key is refused.
