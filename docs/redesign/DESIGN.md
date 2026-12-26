# Crescent, redesigned

**Your thumbs never leave home.** Everything you reach for more than once a day is one thumb-slide from the space bar. Everything else is found by touching the part of the keyboard you want to change.

Try it before you read about it: [`design/prototype/index.html`](../../design/prototype/index.html) opens in any browser, on a phone or a desk.

## The core loop

A keyboard's loop is short: see a field, type, glance, fix, commit. It runs hundreds of times a day, one or two seconds at a time, and mostly without looking down. That gives three rules, and every decision below follows from one of them.

1. **Nothing may wait.** A key shows as pressed in the frame it is touched. No animation, solver or network call stands between a thumb and a letter.
2. **Nothing may be far.** On an unfolded Fold the old toolbar was 100 mm from where the thumbs rest. A tool that far away is a tool nobody uses while typing.
3. **Nothing may move under you.** Learned key positions, the word a space will write and the place of each tool are the same every time.

## Navigation: thumb-home

| You want to | You do | What stops it going wrong |
|---|---|---|
| Open a tool | Hold space, or flick up from it. Five tools open on an arc round your thumb; slide to one and let go | Letting go in the middle is a plain space. A space is never eaten |
| Move the cursor | Slide along space; keep going up or down for lines | Under one step of movement is still a space |
| Delete words | Slide left from delete. The words are marked in your text as you go | Slide back to spare them. Undo is offered for a few seconds after |
| Type an accent | Hold the letter, slide along the row | |
| Type the corner character | Pull the letter down | |
| One capital, one symbol | Slide off shift or 123 onto the key, let go | You are back on the letters by yourself |
| Change thumbs | In a one-thumb layout, touch one of the two keys in the empty side: over to the other thumb, or back to both | Only a touch right on them counts |
| Take a word | Touch it on the word line. The one that space will write sits in a peach crescent | Delete right after a correction brings your own word back |

The **arc** has a fixed order and voice in the middle, straight up, because a direction can be learned by the thumb and a list can't. Near the edge of the glass it leans inward so all five stay reachable. What is on it can be changed.

The **word line** is only words. Tools used to crowd it from both ends; now a small moon opens the full tray for whoever wants to look rather than slide, and the microphone keeps its corner. On the split keyboard the line comes in two halves, one over each thumb, with nothing in the middle where no thumb goes.

**Boards** for numbers, phone, date, PIN and editing are drawn by the same renderer as the letters, and digits always sit under the right thumb.

**The app** opens on the sentence "Touch the part you want to change" with your real keyboard under it, at its real size. Touch the space bar and you get what the space bar does. There are six parts and one page of housekeeping instead of eighty controls on one scroll, and a search that knows other names for things ("dark", "OLED", "backspace").

### What was rejected

| Option | Why not |
|---|---|
| A toolbar with more buttons (Gboard, SwiftKey) | It is as far from the thumbs as the glass allows, and it takes the place of words |
| A radial menu on every key | Holding a letter already means accents |
| Edge swipes | They belong to Android's back gesture, and a split keyboard has four edges |
| A composing (underlined) word, as most keyboards use | Apps disagree about composing text in ways that lose letters. The old commit-and-correct model never does, so it stayed |
| Jetpack Compose | An input method lives in another app's frame budget. Views on render nodes keep a keystroke to two recorded layers and one key |
| Settings as a list of cards | It hides eighty things behind eighty equal labels. The keyboard is a better table of contents for a keyboard |

## Visual system: Moonstone

A moonstone is a milky stone with a blue light that moves as you turn it. Each key is one. The light comes **from the thumb that types it**, so it falls as a crescent on the near side of every key, thicker the closer the key is to home. On the split keyboard the two halves are lit from two corners and show at a glance whose key is whose. Press a key and its light closes into a ring.

This keeps what made the last look good, depth you can almost feel, and gives the depth a job.

### Shape

Since build 50 no two stones have the same shape. A fit gives every key a place and a size of its own, and the stones grow from there until they meet, like pebbles that have settled in a bed: one gap between all of them, one line between two rows, soft all the way round. How that works is in [FIT.md](../FIT.md#stones-that-grow-until-they-meet). Letters stay upright whatever their stone does, on one line with the rest of their row, and the character in the corner stands in the corner that this stone has.

### Colour by role

Three colours mean something, and are used for nothing else.

| Role | Day | Night | Means |
|---|---|---|---|
| Peach | `#FF9D68`, as text `#8E3808` | `#FF9D68`, as text `#FFB78D` | What commits: Enter, the word a space will write, the picked accent |
| Blue | `#2857C8` | `#A6C0FF` | What is live: the light on the keys, voice, cursor, a swipe, a switch that is on |
| Garnet | `#B3263F` | `#FF8494` | What deletes |

Everything else is stone, canvas and ink. There are three palettes, Day, Night and New moon for OLED, and each again in **Pebble**, the finish you had, tuned as it was. `PaletteTest` holds every one of them to a contrast: letters 7:1 on their keys, the corner characters and all second text 4.5:1, Enter 7:1. The old white-on-orange Enter was 3:1.

### Type

[Atkinson Hyperlegible Next](https://www.brailleinstitute.org/freefont/) by the Braille Institute, under the OFL. Keys are read out of the corner of an eye, and this face is drawn so that `I`, `l` and `1`, or `O` and `0`, can't be mistaken there.

| Use | Size |
|---|---|
| Letter on a key | 23 dp medium |
| Number pads | 27 dp medium |
| Corner character | 11 dp medium |
| Word line | 17 dp, bold when it will be written |
| Page title, heading, body, detail | 24, 20, 17, 14.5 sp |

Keys are sized in dp so that a large system font can't push letters off them. The app is sized in sp.

### Space, surface and depth

A 4 dp grid. Every touch target in the app is 48 dp or more. There are two surfaces, the canvas and a stone on it, and no third: a panel replaces the keys rather than covering them, and pages have hairlines instead of cards. Shadows fall away from the thumb, never further than 2 dp.

### Motion

Three curves, named for what a moon does.

| Curve | Bezier | For |
|---|---|---|
| Rise | .16, 1, .3, 1 | Things arriving: the arc in 180 ms, a panel in 180, a key letting go in 140 |
| Set | .4, 0, 1, 1 | Things leaving |
| Tide | a slow sine | Voice, while it listens |

Changing layout is the one long movement, 260 ms, because the keys travel to their new places and you never lose them. With "remove animations" on, everything happens at once.

## The marks

All three are in [`design/logos`](../../design/logos), each as an icon, a one-colour glyph, and the adaptive background and foreground with the 66 dp safe zone drawn on them. They are generated by `design/logos.py`, which also writes the launcher icon.

1. **Sheen key.** One key, lit from the corner where the thumb rests. The most literal, and at 16 px it is a rounded square.
2. **Thumb arc.** Seven keys along the sweep of a thumb, drawing the moon between them. The best story, and too many parts for a status bar.
3. **Caret moon**, the one on the app. A crescent that is also a C, with the text cursor standing in its opening. It is still itself at 16 px in one colour, which is where a keyboard's icon is mostly seen.

## Accessibility

TalkBack can now read and press every key, word, tool and emoji, which it could not at all before. Every control in the app names its role and state. Nothing is told by colour alone: the word a space will write also has a crescent under it, caps lock is a filled arrow, a slip in the typing test is a ring rather than a dot. Reduced motion is followed everywhere.
