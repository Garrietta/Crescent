# Audit of build 44

Every file of the app was read, and the app was run on an Android 15 emulator at the Fold's two screen sizes. File names are those of build 44 (commit `00629f8`); the last column names where the fix lives on this branch.

## Critical

| | What | Where | Root cause | Done |
|---|---|---|---|---|
| **C1** | Anyone can sign an update that installs over your keyboard | `app/crescent-debug.keystore`, `app/build.gradle.kts` | The signing key and its password (`android`) are in a public repository. The in-app updater trusts the signature alone, and a keyboard sees everything you type | **Ready, and waiting for you.** Only you should ever have the new key, so it isn't made here. One command makes it ([VERIFY.md](VERIFY.md#rotating-the-signing-key)); every workflow signs with both keys as soon as it exists, and each emulator run rehearses the change with a throwaway key. Until then the updater also checks the file's SHA-256 against what GitHub published, and CI refuses an APK signed by another key. `tools/new_key.sh`, `tools/sign.sh` |
| **C2** | The layout button did nothing or crashed the keyboard, and opening it could too | `Ergo.kt:527`, `scaledAboutHalves` | My own bug, from build 39. It assigned `Placed.w` and `.h`, which are `final` in Java. Kotlin compiled it; Android throws `IllegalAccessError` when it runs. It ran whenever a layout saved at another key size was opened, which is every layout after a typing test or a size change | Fixed on `main` as **build 45**. 80 random hands through 3,008 steps: 207 failures before, none after. `tools/check_apk.py` now reads the bytecode of every release for writes to final fields |
| **C3** | It forgot. What everyday typing had taught it about each key was erased every time Android started the keyboard, and every time the phone was folded or unfolded | `CrescentIME.kt:134`, `:306`, `onCreateInputView` | The layout was opened before the room under the keys was known: with 2 mm, or with the other screen's number. No stored layout has that, so a fresh one was solved, and a moment later it was saved over the one that had learned. Replayed with build 45's own engine: 34 keys known before a start, none after, and keys back by up to 4.6 mm. It is one of two reasons the split layout never seemed to improve; C4 is the other. Typing tests mostly survived, because they also change the thumbs' reach, which is kept apart | A layout has its own height and keeps it; a taller navigation bar only holds the keys higher while it is there. One copy of a layout learns, never two. `tools/emulator/upgrade.py` types on both screens with the real files, updates, restarts the keyboard, and compares every key and everything learned. `LayoutRepository.reserve`, `LayoutEngine.held` |
| **C4** | Keys didn't go where they were sent, and every typing test after the first made the split and one-thumb layouts worse | `Ergo.kt` (`planReach`, `applyAdvice`, `tuneIfDue`), `AdaptiveModel.proposeTargets` | The solver that makes a layout was also used to change one. Every force in it pulls at every key, and a layout is taken from it long before it has come to rest. Asked for one change, it went on settling the whole keyboard. An AI review that wanted E 0.6 mm up got at most 0.1 up and as much as 0.8 to the side. A typing test missed its place by up to 1.9 mm and took the other half along by 2. Everyday typing walked the unfolded keys 5 mm away from your taps in 40 sessions; in build 45 the forgetting (C3) hid that | The solver only makes layouts now. `Moves` changes them: a key goes where it is sent, or as near as its neighbours and the edge leave room for, and nothing else moves. Everyday learning brings the keys to your thumb for as long as that helps, and back where your taps only move along with them (`Place`). Measured below, and tested |

**One typing test after another**, each accepted, with the same six simulated people whose thumbs go somewhere other than setup thought. How far the letters are from where the thumbs go, in mm:

| | Before | Test 1 | 2 | 3 | 4 | 5 | Accuracy, 1st to 5th test |
|---|---|---|---|---|---|---|---|
| Unfolded split, build 45's way | 2.6 | 1.7 | 2.5 | 2.8 | 3.0 | 3.0 | 98 to 98% |
| Unfolded split, now | 2.6 | 1.1 | 0.8 | 0.7 | 0.6 | **0.5** | 98 to 100% |
| Folded one-thumb, build 45's way | 2.4 | 2.1 | 3.0 | 3.2 | 3.1 | 3.1 | 87 to 93% |
| Folded one-thumb, now | 2.4 | 1.0 | 0.7 | 0.6 | 0.6 | **0.5** | 87 to 100% |
| Folded, full width, build 45's way | 1.9 | 1.5 | 1.4 | 1.4 | 1.4 | 1.4 | 99 to 99% |
| Folded, full width, now | 1.9 | 1.1 | 1.0 | 1.0 | 1.0 | **1.0** | 99 to 99% |

The full-width layout fills the folded screen, so its keys can only draw in a little at an edge; the touch targets do the rest there. **Everyday typing** alone, without a single test: taps come from 1.2 mm off the middle of their keys to 0.6 unfolded and 0.8 folded, in about ten sessions, and stay there. Build 45's way took them from 1.2 to 5.5 unfolded, and nowhere folded.

## High

| | What | Where | Root cause | Done |
|---|---|---|---|---|
| H1 | Every change of layout taught the new layout your last word in the wrong place, and its keys wandered | `CrescentIME.kt:1949` with `WordLearner` | A word is held back until the next one starts, so that an undone correction can take back what it taught. Nothing emptied it when the layout changed, so it was learned with the old layout's coordinates. Simulated over 80 sessions on the unfolded split, a quarter of them with a change of layout: keys moved more than 3 dp between sessions 126 times, by up to 12 dp, and Y ended 22 dp away and 1.75 times as wide | Taps stay with the layout they were made on, a tap that can't have hit a key teaches it nothing, and strays already stored are left out of the shapes. The same simulation: no move over 3 dp. `Learning`, `LayoutEngine.landedOn`, `KeyFit.withoutStrays` |
| H2 | A typing test on one screen resized the keys of the other | `Ergo.kt` (`applyReachFit`), `Prefs.keyWidth` | One key width and height for the whole app. A test on the folded screen set them, and the unfolded layout was fitted again at the new size when it next opened; a test there set them back | Size belongs to a screen, starting from the one you have now. Checked: a test on one screen moves the other by 0.000 mm. `Prefs.keyWidthFor` |
| H3 | In the one-thumb layouts M could lie under delete, and Z under shift: touching them typed nothing | `LayoutSolver.java` | Every rule in the solver is a spring. A thumb near the edge of the folded screen could push a wide key through its neighbour. 53 of 214 keyboards for random hands and key sizes had it | Order, distance, the line of the row and the edge of the screen are now certain, whatever the springs say: 0 of 1,517, typing tests included. Rows that were fine are not touched. `LayoutSolver.inOrder`, tested |
| H4 | On a fresh unfolded split keyboard the window hung 60 px below the glass; the layout button missed 5 taps of 5 | `CrescentIME.applyNavBarColor` | `setDecorFitsSystemWindows` was switched per layout on a live window | One window mode, always edge to edge; the keyboard leaves the navigation bar's height itself. `KeyboardDeck`, `CrescentIME.edgeToEdge` |
| H5 | A password copied from a password manager was shown in plain text above the keys for a minute | `CrescentIME.onClipChanged` | Android's "sensitive" mark was read, but only to keep it out of history | Dots, never stored, and the setting to hide them is on by default. `ClipWatch`, `Clips` |
| H6 | API keys could leave the phone in a cloud backup | `AndroidManifest.xml`, `Prefs.kt` | `allowBackup` with no rules, and keys in the same file as every setting | The settings file and the clipboard are left out; a copy of the settings without the keys goes instead. `data_extraction.xml`, `SettingsBackup` |
| H7 | Every key waited on the app being typed into | `CrescentIME` (`currentWord`, `updateShiftAuto`, `letterPrior`, `requestSuggestions`…) | 4 to 6 synchronous reads of the text per key, each a call into another process that may be busy | A local mirror of the text, checked against the cursor positions Android reports, read again only when it is wrong. `Editor` |
| H8 | Layouts were solved, parsed and outlined on the main thread | `ErgoEngine.refresh`, `ErgoStore.awaitWrites` (up to 2 s), `Outline.kt` | No threading boundary: the view pulled geometry when it needed it | One worker makes a finished, immutable scene; the main thread swaps it in. The other layouts are made ahead. `LayoutRepository`, `KeyScene` |
| H9 | Closing the keyboard formatted up to 40,000 learned phrases into text, on the main thread | `CrescentIME.savePhrases` | Saving tied to hiding, with no idea whether anything had changed | On the language worker, only after a change, written beside the file and swapped in. `Language`, `SafeFile` |
| H10 | TalkBack could not use the keyboard at all | `KeyboardView.kt` | A custom view with no accessibility nodes | Keys, words, tools and emoji are all buttons with a name, to touch, to find by exploring, or to press by name. `DrawnNodes`, tested |
| H11 | Five minutes of dictation took about 40 MB, and stopping it could freeze the keyboard for 0.8 s | `AudioCapture.kt`, `AiClients.kt` | Sound held in memory, copied into a WAV, then Base64, then JSON; `Thread.join` on the main thread | Recorded to a file and streamed from it; nobody waits. A few KB in memory whatever the length |
| H12 | Four classes held 7,990 of 13,099 lines of Kotlin | `KeyboardView` 2,682, `CrescentIME` 2,107, `Ergo` 1,797, `SettingsActivity` 1,404 | Everything new went where it was handy. C2, H1 and H4 all hid there | Thirteen packages with one job each. The typing rules and the touch rules have no Android in them, so they are tested as plain code |
| H13 | The release was neither shrunk, optimised nor compiled ahead | `app/build.gradle.kts` | Debug settings carried over | R8, resource shrinking and a startup profile. Names are kept, so crash reports stay readable |
| H14 | Saved logins never appeared. The keyboard asked the password manager for them, they came, and the line above the keys went blank | `CrescentIME.showInline` | Each login is a view drawn by the password manager's own process, and it comes with its size. The keyboard gave it "as wide as what is in it" instead, and in this process there is nothing in it: every login was 0 px wide | They have their width, end where the line ends, and step aside for the tools and the voice. Every emulator run signs in on both screens, with a page from one app and logins from another. `InlineAutofill`, `KeyboardDeck.cutLogins`, `tools/emulator/guest.py` |

## Medium

| | What | Where | Done |
|---|---|---|---|
| M1 | A finger landing while another key was being committed could throw `ConcurrentModificationException` | `KeyboardView.handleTouch` | A copy is walked. `TouchEngine`, tested |
| M2 | 150 to 166 KB allocated per key | drawing, `Corrector`, trails | Shapes and shaders made once, two recorded layers, reused tables |
| M3 | Opening laid out the keyboard two or three times | `setLayout` / `reportGeometry` loop | One measured height, remembered per screen |
| M4 | Delete could arrive before the letters typed just ahead of it | `sendDownUpKeyEvents` | Deletes go the same road as text |
| M5 | 800 characters of context were sent with dictation from private fields too | `dictationContext` | Nothing from password or private fields, except words you select there and ask it to change |
| M6 | What you said was lost if the call failed | `Dictation.process` | Kept until it is text; one tap sends it again, and a passing error is retried by itself |
| M7 | A typo typed twice became your word for good | `noteUnknown` | Three times, and any word can be forgotten or blocked by holding it |
| M8 | A typo before `!` or `?` was never corrected | `maybeAutocorrect` left on the symbols page | Corrected on any page |
| M9 | Autocorrect ignored the words before, and where you tapped | `Corrector` | Both weigh in; words run together come apart; `friday` becomes Friday |
| M10 | Gyroscope and gravity ran at 50 Hz with learning off | `MotionSensor` | Only while learning is on, resting 12 seconds after the last key, and off with the keyboard |
| M11 | The clipboard was parsed from storage on every look, and never expired | `ClipStore` | In memory, written behind, with an expiry you choose |
| M12 | A typing test was lost by folding the phone, and its history could be half written | `TrainActivity`, `ErgoStore.addTest` | Handled in place; files are swapped, never rewritten |
| M13 | Settings read and parsed all four screens' files on the main thread at every return | `SettingsActivity.onResume` | In the background, for the lines that show it |
| M14 | Publishing deleted the release first, so an update check could find nothing | `build.yml` | The new file is added, then the old one removed. `tools/publish.sh` |
| M15 | `planReach` wrote settings to storage to compute a preview | `Ergo.kt` | Computed from values |
| M16 | Thumb setup and the typing test were dark whatever the theme | hard-coded colours | One palette for everything |
| M17 | Changing layout during a typing test scored your taps against the wrong keys | `TrainActivity` | The test starts over for the new layout |
| M18 | A word left off early became a stranger: "tomorr" became "Timor" | `Corrector` | A common word that is nearly all there, exactly, is finished |
| M19 | Changing the key size by more than 10% threw away everything learned about each key | `Ergo.refittable` | A layout you are used to keeps its shape at any size: keys grow and shrink where they are, and where your thumb lands on each is kept. A size and back again puts every key back to within 0.2 mm; it was up to 2.2. `Moves.reach` |
| M20 | A typing test could not be undone, only the last of its small steps | `ErgoEngine.undoTune` | **Undo** on the results and on the Fit page puts the whole screen back: reach, keys, size and split. `LayoutStore.keepBefore` |
| M21 | A slip in "poem" or "cape" could be corrected into a strong word, and swiping "as" offered one | `Corrector`, `SwipeDecoder`, `words.txt` | 136 words are only ever typed, never offered. A switch lets the milder part back in, and a word you keep yourself is yours. `strong.txt`, `Lexicon.quiet`, tested |
| M22 | A test promised to move the keys down when they already stood on the navigation bar | `describeReach` | It says so, and your touches count as if they had moved |

## Low, and dead code

Two parallel colour models; a `HIDE` tool nothing placed; `padEvidence()` unused since the history came; two generations of pad outlines (`PadArc`, `TopBand`); switches for tiles, trapezoids, freeform shapes and "flowing" pads that no longer had a reason (the values stay in storage, unread); three `Prefs` objects in one view; the word "Crescent" on the space bar, where the arc's five dots now say what the bar does.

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
| Garbage per key | 90 KB with the app typed into, whose own text takes about 50 of it | No collection you can feel |
| Memory with the keyboard open | 90 MB PSS, 25 MB of it Java heap | |
| Battery | No sensor, sound or network unless a feature that needs it is on and showing | |
| Network | Dictation and AI review when asked; one update check per 12 hours | |

### Measured

Both versions on one Android 15 emulator, in turns, three rounds each, medians. These are debug builds with software graphics. A phone's graphics chip is many times faster, so read the ratios, not the milliseconds. The test is `Vitals`; [VERIFY.md](VERIFY.md#measure) runs it on your phone, which is the only place the frame and main-thread budgets can be judged.

| | Unfolded, build 45 | Unfolded, now | Folded, build 45 | Folded, now |
|---|---|---|---|---|
| Main thread busy per key | 640 ms | **48 ms** | 407 ms ¹ | **34 ms** |
| Longest block while typing | 392 ms | **70 ms** | 244 ms ¹ | **63 ms** |
| Tap to text, median | 506 ms | **73 ms** | 299 ms ¹ | **54 ms** |
| One frame, median | 200 ms | **38 ms** | | 31 ms |
| Opening again, longest block | 155 ms | **31 ms** | 137 ms | **10 ms** |
| Changing layout, main thread in all | 769 ms | **81 ms** | | 65 ms |
| Garbage per key, with the app typed into | 124 KB | **84 KB** | | 87 KB |
| Memory | 70 MB | 73 MB | | 75 MB |

¹ From an earlier round of the same comparison; in this one build 45 ran out of time.

Two things did not get better. Memory is the same. And the very first keyboard after a start blocks the main thread for 1.1 seconds in this test, as before, nine tenths of it Android starting software graphics. The release build has its first keyboard on the glass 0.2 to 0.3 seconds after it is asked for when Android still has the process, and about 1 second from nothing. That is over the budget; whether it is on a phone, with real graphics, only the phone can say.

## Gboard's basics

| | Build 44 | Now |
|---|---|---|
| Password autofill above the keys | Asked for, never to be seen (H14) | **Yes**, with a setting that says what the last fields did |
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
| Swear words kept out of suggestions | No | **Yes**, with a switch |
| Vibration strength, key sound, popup | On or off | **Strength too** |
| One-handed layouts, key size, themes | Yes | Yes, with keys beside a one-thumb layout to change thumbs or go back to both |
| Voice typing | Yes | Yes |
| TalkBack | No | **Yes** |

**Not built, and why.** Languages other than English: the word list, letter model and swipe decoder would each need their own data. GIF and sticker search needs a service with an account. A floating keyboard fights the fitted layout. Handwriting and Translate need Google's models. Names from your contacts would need a permission a keyboard is better off without; a name you type three times, or add under **Words**, is learned. On the lock screen after a restart, Android uses Samsung's keyboard until the first unlock.
