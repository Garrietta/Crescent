# Audit of build 44

Every file of the app was read, and the app was run on an Android 15 emulator at the Fold's two screen sizes. File names are those of build 44 (commit `00629f8`); "now" names where the fix lives on this branch.

## Critical

| | What | Where | Root cause | Done |
|---|---|---|---|---|
| **C1** | Anyone can sign an update that installs over your keyboard | `app/crescent-debug.keystore`, `app/build.gradle.kts` | The signing key and its password (`android`) are in a public repository. The in-app updater trusts the signature alone, and a keyboard sees everything you type | **Not changed: it needs you.** A new key is a credential, and swapping it wrongly locks you out of updates. The steps are in [VERIFY.md](VERIFY.md#rotating-the-signing-key). Until then the updater also checks the file's SHA-256 against what GitHub published, and CI refuses an APK signed by another key |
| **C2** | The layout button did nothing or crashed the keyboard, and opening it could too | `Ergo.kt:527`, `scaledAboutHalves` | My own bug, from build 39. It assigned `Placed.w` and `.h`, which are `final` in Java. Kotlin compiled it; Android throws `IllegalAccessError` when it runs. It ran whenever a layout saved at another key size was opened, which is every layout after a typing test or a size change | Fixed on `main` as **build 45**. 80 random hands through 3,008 steps: 207 failures before, none after. `tools/check_apk.py` now reads the bytecode of every release for writes to final fields |

## High

| | What | Where | Root cause | Done |
|---|---|---|---|---|
| H1 | On a fresh unfolded split keyboard the window hung 60 px below the glass; the layout button missed 5 taps of 5 | `CrescentIME.applyNavBarColor` | `setDecorFitsSystemWindows` was switched per layout on a live window | One window mode, always edge to edge; the keyboard leaves the navigation bar's height itself. `KeyboardDeck`, `CrescentIME.edgeToEdge` |
| H2 | A password copied from a password manager was shown in plain text above the keys for a minute | `CrescentIME.onClipChanged` | Android's "sensitive" mark was read, but only to keep it out of history | Dots, never stored, and the setting to hide them is on by default. `ClipWatch`, `Clips` |
| H3 | API keys could leave the phone in a cloud backup | `AndroidManifest.xml`, `Prefs.kt` | `allowBackup` with no rules, and keys in the same file as every setting | The settings file and the clipboard are left out; a copy of the settings without the keys goes instead. `data_extraction.xml`, `SettingsBackup` |
| H4 | Every key waited on the app being typed into | `CrescentIME` (`currentWord`, `updateShiftAuto`, `letterPrior`, `requestSuggestions`…) | 4 to 6 synchronous reads of the text per key, each a call into another process that may be busy | A local mirror of the text, checked against the cursor positions Android reports, read again only when it is wrong. `Editor` |
| H5 | Layouts were solved, parsed and outlined on the main thread | `ErgoEngine.refresh`, `ErgoStore.awaitWrites` (up to 2 s), `Outline.kt` | No threading boundary: the view pulled geometry when it needed it | One worker makes a finished, immutable scene; the main thread swaps it in. The other layouts are made ahead. `LayoutRepository`, `KeyScene` |
| H6 | Closing the keyboard formatted up to 40,000 learned phrases into text, on the main thread | `CrescentIME.savePhrases` | Saving tied to hiding, with no idea whether anything had changed | On the language worker, only after a change, written beside the file and swapped in. `Language`, `SafeFile` |
| H7 | TalkBack could not use the keyboard at all | `KeyboardView.kt` | A custom view with no accessibility nodes | Every key is a node, with its name and state. `KeyNodes` |
| H8 | Five minutes of dictation took about 40 MB, and stopping it could freeze the keyboard for 0.8 s | `AudioCapture.kt`, `AiClients.kt` | Sound held in memory, copied into a WAV, then Base64, then JSON; `Thread.join` on the main thread | Recorded to a file and streamed from it; nobody waits. A few KB in memory whatever the length |
| H9 | Four classes held 7,600 of 12,900 lines | `KeyboardView` 2,682, `CrescentIME` 2,107, `Ergo` 1,797, `SettingsActivity` 1,404 | Everything new went where it was handy. C2 and H1 both hid there | Eleven packages with one job each. The typing rules and the touch rules have no Android in them, so they are tested as plain code |
| H10 | The release was neither shrunk, optimised nor compiled ahead | `app/build.gradle.kts` | Debug settings carried over | R8, resource shrinking and a startup profile. Names are kept, so crash reports stay readable |

## Medium

| | What | Where | Done |
|---|---|---|---|
| M1 | A finger landing while another key was being committed could throw `ConcurrentModificationException` | `KeyboardView.handleTouch` | A copy is walked. `TouchEngine`, tested |
| M2 | 150 to 166 KB allocated per key | drawing, `Corrector`, trails | Shapes and shaders made once, two recorded layers, reused tables |
| M3 | Opening laid out the keyboard two or three times | `setLayout` / `reportGeometry` loop | One measured height, remembered per screen |
| M4 | Delete could arrive before the letters typed just ahead of it | `sendDownUpKeyEvents` | Deletes go the same road as text |
| M5 | 800 characters of context were sent with dictation from private fields too | `dictationContext` | Nothing from private or password fields |
| M6 | What you said was lost if the call failed | `Dictation.process` | Kept until it is text; one tap sends it again, and a passing error is retried by itself |
| M7 | A typo typed twice became your word for good | `noteUnknown` | Three times, and any word can be forgotten or blocked by holding it |
| M8 | A typo before `!` or `?` was never corrected | `maybeAutocorrect` left on the symbols page | Corrected on any page |
| M9 | Autocorrect ignored the words before, and where you tapped | `Corrector` | Both weigh in; words run together come apart; `friday` becomes Friday |
| M10 | Gyroscope and gravity ran at 50 Hz with learning off | `MotionSensor` | Only while learning is on, and off with the keyboard |
| M11 | The clipboard was parsed from storage on every look, and never expired | `ClipStore` | In memory, written behind, with an expiry you choose |
| M12 | A typing test was lost by folding the phone, and its history could be half written | `TrainActivity`, `ErgoStore.addTest` | Handled in place; files are swapped, never rewritten |
| M13 | Settings read and parsed all four screens' files on the main thread at every return | `SettingsActivity.onResume` | In the background, for the lines that show it |
| M14 | Publishing deleted the release first, so an update check could find nothing | `build.yml` | The new file is added, then the old one removed. `tools/publish.sh` |
| M15 | `planReach` wrote settings to storage to compute a preview | `Ergo.kt` | Computed from values |
| M16 | Thumb setup and the typing test were dark whatever the theme | hard-coded colours | One palette for everything |

## Low, and dead code

Two parallel colour models; a `HIDE` tool nothing placed; `padEvidence()` unused since the history came; switches for tiles, trapezoids, freeform shapes and "flowing" pads that no longer had a reason (the values stay in storage, unread); three `Prefs` objects in one view; the word "Crescent" on the space bar, where the arc's five dots now say what the bar does.

## Budgets

What the keyboard is held to on a Fold, and how to read each number on the phone.

| | Budget | Why |
|---|---|---|
| Key down to pressed on screen | 1 frame (8.3 ms at 120 Hz) | It is what makes keys feel real |
| Main-thread work per key | 4 ms, never over 8 | Half a frame, leaving the rest to drawing |
| Tap to text in the app | 30 ms at the median | Below what a thumb notices |
| Keyboard already loaded, field touched to keys up | 120 ms | |
| Cold start to a usable keyboard | 450 ms; suggestions by 900 | |
| Layout change, main thread | 8 ms; keys in place in 260 ms | The travel is on purpose |
| Garbage per key | 15 KB | Under one collection a minute while typing |
| Memory with the keyboard open | 90 MB PSS, 25 MB of it Java heap | |
| Battery | No sensor, sound or network unless a feature that needs it is on and showing | |
| Network | Dictation and AI review when asked; one update check per 12 hours | |

<!--NUMBERS-->

## Gboard's basics

| | Build 44 | Now |
|---|---|---|
| Password autofill above the keys | Yes | Yes, with a setting and a page that says what the last fields did |
| Autocorrect, with undo | Yes | Also uses context and tap position |
| Suggestions, next word, phrases | Yes | Yes; hold one to block or keep it |
| Swipe typing | Yes | Yes |
| Personal dictionary, import from Gboard | Yes | Yes, and a list you can edit |
| Number, phone, date and PIN pads | No, the symbols page | **Yes** |
| `@`, `/` and `.com` for email and web fields | No | **Yes** |
| Number row | No | **Yes** |
| Delete words by sliding, with undo | No | **Yes** |
| Cursor by sliding | Left and right | **All directions**, and a board with selection, copy, cut, paste, undo, redo |
| Clipboard history | Text | **Pictures too**, expiry, hidden passwords |
| Emoji search | Yes | Yes; **skin tones and emoji suggestions** |
| Spell checker for other apps | No | **Yes** |
| Vibration strength, key sound, popup | On or off | **Strength too** |
| One-handed layouts, key size, themes | Yes | Yes |
| Voice typing | Yes | Yes |
| TalkBack | No | **Yes** |

**Not built, and why.** Languages other than English: the word list, letter model and swipe decoder would each need their own data. GIF and sticker search needs a service with an account. A floating keyboard fights the fitted layout. Handwriting and Translate need Google's models. On the lock screen after a restart, Android uses Samsung's keyboard until the first unlock.
