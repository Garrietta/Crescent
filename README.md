# Crescent

An Android keyboard that is shaped around **your** thumbs, built for the Galaxy Z Fold8: curved on the cover screen, split and fanned when unfolded, with one-thumb layouts as well. It learns from how you type and slowly moves keys to where your thumbs land. AI dictation is built in.

Inspired by the Japanese iOS keyboard FLKB, which adapts its layout to how you hold the device.

## Install

Every push to `main` builds a signed APK:

- **On your phone:** open the repo's **Releases**, then **latest**, download `Crescent-N.apk` and install it. New builds install over old ones, and your fit is kept.
- **After that:** Crescent updates itself. Settings → **Updates** checks the latest release, shows what changed, downloads it and hands it to Android's installer; the keyboard mentions a new build once in its notice spot. (The updater reads the public release, so the repository needs to stay public.)
- Then open **Crescent** and follow the three steps: turn it on, make it your keyboard, allow the microphone.

## How the fit works

### 1. One-time setup per screen (folded and unfolded are separate)

Open Crescent, tap **Fit to my thumbs on this screen** and hold the phone the way you normally type. For each thumb:

1. Sweep the **farthest comfortable arc**, twice.
2. Sweep the **closest arc** with your thumb curled in.
3. Tap 3 times where the thumb **rests**.

From these traces Crescent fits each thumb's *pivot* (roughly where its base joint sits) using a concentric-circle least-squares fit. It then records the comfortable band **angle by angle**, straight from your traces. The band is not assumed to be a circle: thumbs reach less far curling up and inward than swinging sideways.

### 2. Layout solver

Keys are placed by minimising an energy made of:

- **Comfort:** each key is pulled toward its thumb's resting radius, weighted by how often the key is used. `e`, `t`, `a`, space and backspace get the best spots.
- **Learned strain:** see below.
- **Shape springs and row smoothing:** keep it recognisably QWERTY, with rows bending into curves.
- **No-overlap, row-order and screen-bound constraints.**

Keys are rotated to follow their row, so they face the thumb's arc. The same solver produces:

- the smile-curve on the cover screen,
- the fanned split halves on the main screen,
- the one-thumb fan.

### Smooth rows

After every solve and every adjustment, each row is fitted with one smooth curve and the keys are drawn onto it, turned to follow it. On the split keyboard the rows of a half share a family of curves with the pad's inner edge: flat toward the outer edge, bending down toward the middle, all heading for the pad's foot at the bottom. On the folded keyboard each row is a gentle arc, with the rows sharing most of their curvature.

### 3. Learning while you type

Every press is logged relative to the key centre and broken down relative to the thumb that made it:

- **Aim:** where you actually land on each key. A tap on the side of `G` nearest your right thumb's pivot is an *undershoot*: the key sits at the end of your reach.
- **Strain:** the gyroscope and the gravity sensor measure how much the phone twists and tilts away from your normal grip in the moment around each tap. Stretching for a hard key shows up as a jolt. Strain is stored in a per-thumb polar map, so a hard zone stays hard for any key that might move into it.
- **Misses:** backspace followed by a neighbouring key teaches where your aim for the intended key really lands.
- **Which thumb:** worked out from the position, the angle of the contact ellipse (learned during setup), and timing. A tap far from the previous one within ~140 ms was made by the other thumb.

### Two speeds of adaptation

- **Invisible, immediate:** each key's touch target shifts toward your real aim point.
- **Visible, between sessions:** only when the keyboard closes, after at least 150 taps of evidence. Each key moves at most about 0.12 of a key width per step, and never more than one key width from your setup fit. Steps shrink as your taps centre and strain evens out.

A notice lets you undo the last adjustment. Settings can freeze the layout, reset to your setup fit, or forget the learned data.

### Typing insights and the AI layout review

The keyboard also keeps per-key counts for each layout: how often a key is hit as meant, which neighbour gets hit instead (from letters deleted and retyped), and how swipes turn out. Settings → **Typing insights** shows them.

Settings → **AI layout review** can hand those numbers to Gemini or a Groq / OpenAI-compatible model (the keys from dictation). It sees only layout geometry and per-key statistics, never text, and answers in a strict line format that the keyboard validates: at most ten key moves of at most 1.2 mm each (15% of a key), only on keys with enough taps, applied through the same solver and drift limit as everyday tuning, and undoable. Size, shape and split-row ideas are only ever applied with a tap. "Let AI tune automatically" runs it about once a day after 400+ new letters, between typing sessions. "Show what gets sent" shows the exact payload.

## Look

- **Split keyboard (unfolded):** each half is laid out like a split desk keyboard, with a tall thumb **space key** on its inner side, reaching from the bottom row up past the end of the row above.
- **Key style** (Settings, Fit to your hands): *Keycaps that fan with your thumb* (separate rounded keys that turn along your thumb's arc) or *Tiles that fill the space* (trapezoids that share their edges, frequent keys slightly larger). Either way a tap anywhere between keys still goes to the nearest one.
- **Split keyboard background:** *Rounded pads* (each half filled out to its screen edge and down to the bottom; its top and inner side are one smooth curve set by how far your keys reach, flat over the outer keys and bending down to meet the bottom) or *Flowing to the bottom* (follows the keys and runs down into the navigation bar). Only the unfolded split keyboard is shaped: the folded and one-thumb keyboards have a flat top edge with the toolbar in one straight row.

## Dictation

Tap the orange mic and tap again to finish, or hold it while you speak.

| Engine | What it does | Needs |
|---|---|---|
| **Gemini** (Flow-style) | Audio goes straight to Gemini, which returns clean text. Fillers and false starts are removed, self-corrections are applied ("scratch that"), and spoken formatting and lists are handled. It is context-aware: it sees the text before the cursor and the app, and uses your personal dictionary. | A free key from aistudio.google.com/apikey |
| **Whisper** | Any OpenAI-compatible server (Groq by default: `whisper-large-v3-turbo`), plus an optional LLM clean-up pass. | A Groq or OpenAI key |
| **Google speech** | Android's recogniser: on-device when available, free, with live partial results. It can optionally be polished by Gemini. | Nothing |
| **Gboard voice** | Hands off to Google's own voice typing and returns automatically. | Gboard installed |

**Command mode:** select text, tap the mic and say what to do with it, for example "make this friendlier", "translate to Spanish" or "bullet points". This works with Gemini, with Whisper plus a clean-up model, and with Google speech plus a Gemini key.

## Typing test

Settings → **Typing test – tune key positions**. Type the phrases shown; every tap (including the ones you fix) is matched to the letter you meant, so Crescent learns exactly where your thumbs land for each key. **Apply to my fit** moves the keys; run it a few times to keep refining.

**Reach and position.** Misses that go together say something about the whole thumb, not one key. If the taps for Y, G and B (far end of the left half) fall short toward the thumb while A and Z land on target, your comfortable reach is shorter there than setup measured. If A, Z *and* Y all land 2 mm to the right, the whole half belongs 2 mm to the right. The test fits each thumb's taps with a few whole-hand terms in its own frame around the pivot (`core/ReachFit.java`):

- **Shift** moves the thumb's pivot, and with it the whole half (left/right and up/down placement).
- **Reach** changes the outer radius at the far keys and the inner radius near space/enter, including how they vary across the arc.
- **Turn** rotates the swept arc a few degrees.
- **Spread** sets key **width** (taps spread wider or narrower along the rows than the keys) and row **height** (the reach band is deeper or shallower than the keys).

The results screen lists what this round changes, for example *"Left half: moves 1.2 mm right, reach 1.4 mm shorter at the far keys (Y, G, B)"*. Blue outlines show where the keyboard moves. **Apply** corrects the stored thumb profiles and key width/height, moves every key by its thumb's fitted offset, and re-solves rows and spacing around the corrected reach. What you've already taught it stays: aim statistics and fitted shapes are re-expressed around the moved keys. Each test applies 70% of what it measured, with per-round limits, so repeated tests converge. Other keyboard modes (full width, one-handed) re-fit to the corrected reach the next time you use them, and keep their learning too. **Key width** is now a slider of its own next to Key height.

**Reach vs aim.** Some offsets aren't reach. Most people's fingers land a little low on *every* key, wherever it's drawn, and moving the keys can't fix that: they'd just walk down the screen test after test. So Crescent compares tests. It checks how far each key *really* moved since the previous test, using where it was during that test (kept in the history), not what was planned. If the error shrank by that much, it was reach, and it keeps correcting. If the same offset came back relative to the moved keys, it follows what you see. That part, at most 2 mm (a quarter of a key), is left to the touch targets and the keyboard holds still for it. Anything bigger moves the keys whatever its cause: a learned touch target can lean at most 0.35 of a key, and a tap deep inside a drawn key always types it, so a 5–6 mm offset lands on the neighbouring key until the keys move. If your taps later land clearly differently (a new grip), it measures again.

The AI review can also **SHIFT** a whole half (or the whole keyboard) by up to 5 mm when most of its keys share an offset, instead of nudging keys one by one. It sees each half's mean test offset measured from where the keys are now, so a fit you've just applied isn't counted twice.

**Tests build on each other.** Every typing test is kept per screen, tap by tap: the key you meant, where your tap landed, where that key was at the time, and which half it landed on. Deciding which half a split letter (T, G, B…) goes on reads your last 8 split-keyboard tests on that screen together, not just the latest one (`core/TestHistory.java`):

- **Habit wins.** If your left thumb types T, the right half costs a typo every time that thumb goes for it. Timing alone (whether you alternate thumbs faster than you stay on one) can no longer move a letter away from the thumb that types it.
- **Timing only counts when it's real.** Same-half and cross-half rhythm must differ by more than twice their measurement noise, or they count as equal.
- **No ping-pong.** A letter that just came off a half needs much clearer evidence (30% of its typing time instead of 4%) to go straight back.
- **Moving a letter doesn't reset the keyboard.** Only its row (on both halves) re-fits to make room; every other row stays exactly where your typing put it, and keeps what it learned.
- **Each screen keeps its own split.** A test folded no longer moves letters on the unfolded keyboard, or the other way round. Each starts from the split you had.

**AI review of your tests.** The Gemini / Groq review now sees each key's aim, misses and spread from your recent tests (measured from where the key was during the test), which thumb types each split letter, and a line per test. It can run with test taps alone. It's also on the results screen (**Ask Gemini to review my tests**), with a button to apply what it suggests. A split change against the thumb that types a letter is refused.

**Typing log.** Settings → Fit → **Export typing log** saves everything Crescent knows about your typing to `Downloads/Crescent` as JSON and opens the share sheet, so it can be reviewed. That covers your thumb setup per screen, every layout and what it learned, the reach adjustments, and every kept test tap by tap. It never includes API keys, swipe memory or anything typed outside the test.

Settings → Fit shows what the typing tests have adjusted per screen. **Reset reach & position to my setup** puts the setup profiles back; key width and height stay as set. A new thumb setup also starts the adjustments over.

## Typing extras

- **Swipe typing:** slide across the letters to type a word. The path is matched against the dictionary using the live key positions (whatever shape the layout has, shifted by half of where your taps on each key really land), other matches appear above the keys, the next word gets its space automatically, and backspace right after removes the whole word.
- **It learns how you swipe:** picking another suggestion, or deleting a swiped word and swiping or typing it again, teaches it what that path meant. Up to three personal templates per word (your path, stored relative to the word's key-to-key path, so they survive keys moving) compete with the ideal path; a word you corrected away from loses to the one you wanted; names you typed become swipeable. Split and single layouts learn separately; nothing leaves the phone, and passwords and incognito fields are never learned from.

- Autocorrect that knows the keyboard (neighbouring-key slips, doubled or swapped letters, missing apostrophes), plus word completions. Backspace right after a correction undoes it and remembers the word.
- Smart touch: a tap that lands between two letters goes to the one that fits what you just typed.
- Clipboard history (with pins), an emoji panel, and inline autofill chips from your password manager.
- The keyboard's background follows the shape of the keys; taps outside it go to the app.
- Auto-capitalisation, and double-space for a period.
- Long-press, or flick down, for the character in a key's corner. Long-press also gives accents.
- Slide along the space bar to move the cursor. Hold space to switch keyboards.
- Haptics.

## Project layout

```
app/src/main/java/com/garrietta/crescent/
  core/            pure Java, no Android: thumb fitting, layout solver, learning, thumb classifier
  Ergo.kt          posture/mode selection, persistence, tuning between sessions
  KeyboardView.kt  drawing + multi-touch (roll-over, long-press menus, flicks, cursor slide)
  CrescentIME.kt   the input method: text editing, suggestions, sensors, dictation glue
  dictation/       audio capture, Gemini / OpenAI-compatible clients, prompts, controller
  SetupActivity.kt the thumb-sweep calibration
  SettingsActivity.kt
```

The `core` package has no Android dependencies, so it can be compiled and simulated on any JVM.

The APK is signed with `app/crescent-debug.keystore`, a throwaway sideload key with the password `android`, so that updates install over each other. Use your own key if you ever publish the app.

Word frequencies come from [wordfreq](https://github.com/rspeer/wordfreq) (CC BY-SA 4.0).
