# How the fit works

### 1. One-time setup per screen (folded and unfolded are separate)

In Crescent, open **Fit**, then **Measure my thumbs**, and hold the phone the way you normally type. For each thumb:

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

Those are springs, and springs can be outvoted. So the solver ends with a rule that can't: in every row the keys stand in reading order, on the screen, and never on top of each other.

The solver makes a layout; it never changes one. It is stopped long before its springs have come to rest, so asked for a small change it would go on settling the whole keyboard, and keys you know would drift. Everything that changes a layout you are used to (everyday typing, typing tests, the AI review, another key size) goes through `core/Moves.java` instead: a key goes where it is sent, or as near as its neighbours and the edge of the screen leave room for, and nothing else moves.

Keys are rotated to follow their row, so they face the thumb's arc. The same solver produces:

- the smile-curve on the cover screen,
- the fanned split halves on the main screen,
- the one-thumb fan.

### Smooth rows

After every solve and every adjustment, each row is fitted with one smooth curve and the keys are drawn onto it, turned to follow it. On the split keyboard the rows of a half share a family of curves with the pad's inner edge: flat toward the outer edge, bending down toward the middle, all heading for the pad's foot at the bottom. On the folded keyboard each row is a gentle arc, with the rows sharing most of their curvature.

### Stones that grow until they meet

A fit is made key by key. After a few typing tests every key has a place, a turn and a size of its own. That types well, but drawn as so many separate pebbles it looks like an accident: gaps of every width, and no two keys at one height. So the fit isn't what you see. It is what the stones grow from (`core/Pebbles.java`). Each one grows from where its key is until it meets the stones round it, and is worn to the room there is:

- **One line between two rows.** It runs through the whole keyboard as a gentle curve, and all these curves are of one family. Your fit says where a row lies, how high it is and how it bends. Within the row every stone ends at the same two lines and every letter stands on a third. Only where that would take a key more than about 1.7 mm from where its thumb goes, the line gives way.
- **One border between two keys.** It lies half way between them, and it leans when one of them would stand higher than the other. That, and how wide a key is, is what you see of its own fit: no two stones are alike, and what one gives up its neighbour has.
- **They settle.** Under a gap a stone comes up a little and over a gap it goes down, as stones in a bed do. So one that meets two others has five sides, not four.
- **One gap, one softness.** Every stone keeps the same small distance from its neighbours and turns from one side to the next as softly as all the others. There is never a hard corner.

**Touch areas grow the same way**, with one difference: there every key keeps its own height, because that is where your taps for it land. A touch well inside a stone always types that stone. Near an edge, where you usually land for each letter is weighed against what fits the word. In simulated typing this is as accurate as the shapes it replaces, give or take ten letters in 10,000.

### Even, mirrored keys

That is the opposite, for whoever likes it better: a switch in **Fit**, under **Shape**, off unless you turn it on. No key then has anything of its own to see. What your thumbs ask for as a whole is where the keyboard stands, how large its keys are, and how far its rows bend. `core/Even.java` finds the regular keyboard that comes nearest to your fit in exactly those things, and draws that:

- **One curve.** All rows are arcs round one centre, so the room between two rows is the same all the way along. Rows bend so that it can be seen, or they are straight: a lean of a degree only looks crooked. On the split and one-thumb keyboards rows run straight across unless **Rows fan round each thumb** is on.
- **One key.** Every letter has the same size. Shift, Backspace, 123 and Enter are one and a half letters wide, Space two or four. Rows end on the same line, and below the top row keys stand in columns.
- **One mirror.** The curved keyboard is the same on both sides of the middle of the screen; the halves of the split one mirror each other, at one height.

What a key has of its own is then felt, not seen: where your taps for it land, up to half a key from its middle, is where its touch area is. When it is switched on, keys go a millimetre or so. Some thumbs keep going to where a key used to be, others go by what they see, so touch areas start half way between the two and are where they should be after a few hundred letters. A typing test, everyday typing or the AI review moves the keyboard as a whole, both halves together, and says so. Switch it off and every key takes back what it had of its own, on top of where the keyboard has gone since.

### 3. Learning while you type

Every press is logged relative to the key centre and broken down relative to the thumb that made it:

- **Aim:** where you actually land on each key. A tap on the side of `G` nearest your right thumb's pivot is an *undershoot*: the key sits at the end of your reach.
- **Strain:** the gyroscope and the gravity sensor measure how much the phone twists and tilts away from your normal grip in the moment around each tap. Stretching for a hard key shows up as a jolt. Strain is stored in a per-thumb polar map, so a hard zone stays hard for any key that might move into it.
- **Misses:** backspace followed by a neighbouring key teaches where your aim for the intended key really lands.
- **Where it was typed:** a word teaches the layout it was typed on and no other, even when you change layout in the middle of it.
- **It stays learned.** Folding the phone, a restart of the keyboard, another navigation bar, a new key size: none of them erases any of it, or moves a key you know.
- **Which thumb:** worked out from the position, the angle of the contact ellipse (learned during setup), and timing. A tap far from the previous one within ~140 ms was made by the other thumb.

### Two speeds of adaptation

- **Invisible, immediate:** each key's touch target shifts toward your real aim point, by at most 0.35 of a key (half a key with **Even, mirrored keys**, which can't move by themselves). Its stone grows or shrinks to fit too, between typing sessions.
- **Visible, between sessions:** only when the keyboard closes, after at least 150 taps of evidence. Each half comes to meet its thumb, all its keys together, by at most 0.07 of a key width a step and half a key width in all. Its shape follows with an even stretch, squeeze or lean, so far keys that fall short draw in and rows stay rows. What one key has left over is for its own size and its touch target.

**It checks whether that helps** (`core/Place.java`). Your taps may land a millimetre to one side because that is where your thumb goes, or because you aim beside what you see. In the first case the taps stay where they are when the keys come nearer, and the keys go on. In the second they move along with the keys, which would walk across the screen and never arrive. So Crescent remembers how far the keys have gone and what was left each time. Where going doesn't help, the keys come back and the touch targets take your taps where they fall.

A notice lets you undo the last adjustment, and an undo is taken as an answer: the same step isn't tried again for a good while. **Undo the last change to my keys**, under **Fit**, takes back a small move, or a whole typing test or AI review: reach, keys, size and split together. **Fit** can hold the keys still, go back to your measured fit, or forget what was learned.

### Typing insights and the AI layout review

The keyboard also keeps per-key counts for each layout: how often a key is hit as meant, which neighbour gets hit instead (from letters deleted and retyped), and how swipes turn out. **Fit**, **How you type** shows them.

**Fit**, **AI review** can hand those numbers to Gemini or a Groq / OpenAI-compatible model (the keys from dictation). It sees only layout geometry and per-key statistics, never text, and answers in a strict line format that the keyboard validates: at most ten key moves of at most 1.2 mm each (15% of a key), only on keys with enough taps, never further than one key width from your fit, and undoable. Each key goes exactly there, or as near as its neighbours leave room for, and no other key moves. What you are shown is what can be done here; where there is no room, it says so. Size, shape and split-row ideas are only ever applied with a tap. **Even, mirrored keys** aren't moved one by one, and the AI is told so: it can shift the keyboard, or suggest a size or a split. **Review by itself** runs it about once a day after 400+ new letters, between typing sessions; whatever needs a tap waits on the Fit page. **Show what is sent** shows exactly that.

## Typing test

**Fit**, **Typing test**. Type the lines shown; every tap (including the ones you fix) is matched to the letter you meant, so Crescent learns exactly where your thumbs land for each key. **Make these changes** moves the keys; run it a few times to keep refining.

**Reach and position.** Misses that go together say something about the whole thumb, not one key. If the taps for Y, G and B (far end of the left half) fall short toward the thumb while A and Z land on target, your comfortable reach is shorter there than setup measured. If A, Z *and* Y all land 2 mm to the right, the whole half belongs 2 mm to the right. The test fits each thumb's taps with a few whole-hand terms in its own frame around the pivot (`core/ReachFit.java`):

- **Shift** moves the thumb's pivot, and with it the whole half (left/right and up/down placement).
- **Reach** changes the outer radius at the far keys and the inner radius near space/enter, including how they vary across the arc.
- **Turn** rotates the swept arc a few degrees.
- **Spread** sets key **width** (taps spread wider or narrower along the rows than the keys) and row **height** (the reach band is deeper or shallower than the keys).

The results screen lists what this round changes, for example *"Left half: moves 1.2 mm right, reach 1.4 mm shorter at the far keys (Y, G, B)"*. Blue outlines show the stones it would leave. Making the changes corrects the stored thumb profiles and key width/height, and moves every key by its thumb's fitted offset. Rows stay evenly spaced, a half that reaches the edge of the screen draws in a little and stops there, and a half that isn't asked to move doesn't. What you've already taught it stays: aim statistics and fitted shapes are re-expressed around the moved keys. Each test applies 70% of what it measured, with per-round limits, so repeated tests converge. Other keyboard modes (full width, one-handed) follow the corrected reach the next time you use them, and keep their shape and their learning. **Key width** is a slider of its own beside key height. Sizes belong to the screen they were set on, so a test on the folded phone never resizes the unfolded one. **Undo** is on the results page once the changes are made.

**Reach vs aim.** Some offsets aren't reach. Most people's fingers land a little low on *every* key, wherever it's drawn, and moving the keys can't fix that: they'd just walk down the screen test after test. So Crescent compares tests. It checks how far each key *really* moved since the previous test, using where it was during that test (kept in the history), not what was planned: even, mirrored keys go along with a shift, but not with a lean. If the error shrank by that much, it was reach, and it keeps correcting. If the same offset came back relative to the moved keys, it follows what you see. That part, at most 2 mm (a quarter of a key), is left to the touch targets and the keyboard holds still for it. Anything bigger moves the keys whatever its cause: a learned touch target can lean at most 0.35 of a key (half of one with even keys), and a tap deep inside a drawn key always types it, so a 5–6 mm offset lands on the neighbouring key until the keys move. If your taps later land clearly differently (a new grip), it measures again.

The AI review can also **SHIFT** a whole half (or the whole keyboard) by up to 5 mm when most of its keys share an offset, instead of nudging keys one by one. It sees each half's mean test offset measured from where the keys are now, so a fit you've just applied isn't counted twice.

**Tests build on each other.** Every typing test is kept per screen, tap by tap: the key you meant, where your tap landed, where that key was at the time, and which half it landed on. Deciding which half a split letter (T, G, B…) goes on reads your last 8 split-keyboard tests on that screen together, not just the latest one (`core/TestHistory.java`):

- **Habit wins.** If your left thumb types T, the right half costs a typo every time that thumb goes for it. Timing alone (whether you alternate thumbs faster than you stay on one) can no longer move a letter away from the thumb that types it.
- **Timing only counts when it's real.** Same-half and cross-half rhythm must differ by more than twice their measurement noise, or they count as equal.
- **No ping-pong.** A letter that just came off a half needs much clearer evidence (30% of its typing time instead of 4%) to go straight back.
- **Moving a letter doesn't move the others.** It joins the end of its row on the other half; every other key stays exactly where your typing put it, and keeps what it learned.
- **Each screen keeps its own split.** A test folded no longer moves letters on the unfolded keyboard, or the other way round. Each starts from the split you had.

**AI review of your tests.** The Gemini / Groq review now sees each key's aim, misses and spread from your recent tests (measured from where the key was during the test), which thumb types each split letter, and a line per test. It can run with test taps alone. It's also on the results screen, under **A second opinion**, with a button to make the changes it suggests. A split change against the thumb that types a letter is refused.

**Typing log.** **Updates and help**, **Export my typing log** saves everything Crescent knows about your typing to `Downloads/Crescent` as JSON and opens the share sheet, so it can be reviewed. That covers your thumb setup per screen, every layout and what it learned, the reach adjustments, and every kept test tap by tap. It never includes API keys, swipe memory or anything typed outside the test.

**Fit** shows what the typing tests have adjusted on each screen, under **Every screen**. **Put reach and position back** puts the setup profiles back, and the keys with them; key width and height stay as set. A new thumb setup also starts the adjustments over.
