# Crescent

An Android keyboard shaped around **your** thumbs, made for the Galaxy Z Fold 8: curved on the cover screen, split and fanned when unfolded, and one-thumb layouts for both. It learns from how you type and slowly moves its keys to where your thumbs land.

Everything you reach for more than once a day is one thumb-slide from the space bar.

| Do this | To |
|---|---|
| Hold space, or flick up from it | Open five tools on an arc round your thumb: clipboard, emoji, voice, edit, layout. Slide to one and let go |
| Slide along space | Move the cursor; keep going up or down to change lines |
| Slide left from delete | Pick whole words to delete, marked as you go, with undo after |
| Hold a letter | Choose an accent or symbol |
| Pull a letter down | Type the character in its corner |
| Slide off shift or 123 onto a key | One capital or one symbol, and straight back |
| Slide from letter to letter | Swipe a word |
| Touch a key in the empty side of a one-thumb layout | Move the keys to the other thumb, or go back to both |
| Hold a suggestion | Keep it as your word, or never see it again |

## Install

Every push to `main` builds a signed APK.

- **On your phone:** open **Releases**, then **latest**, download `Crescent-N.apk` and install it. New builds install over old ones and keep everything.
- **After that** it updates itself: **Updates and help** in the app looks at the latest release, says what is new, downloads it, checks it and hands it to Android's installer. (The updater reads the public release, so the repository has to stay public.)
- Then open **Crescent** and follow the one step it shows you at a time.

## The app

It opens on your own keyboard. **Touch the part you want to change:** the space bar for what the space bar does, a key for keys and look, the microphone for voice. Or search; it knows other names for things.

How the keys get to where they are, what a typing test measures, and what the AI review is told: [docs/FIT.md](docs/FIT.md).

## Voice

Flick up from space, or touch the microphone. Touch it again to finish, or hold it while you speak.

| Who listens | What it does | Needs |
|---|---|---|
| **Gemini** | Sound goes straight to Gemini, which returns clean text: no fillers or false starts, corrections applied ("scratch that"), spoken lists laid out. It is told the text before the cursor, the app, and your own names | A free key from aistudio.google.com/apikey |
| **Whisper** | Any server that speaks OpenAI's language (Groq to begin with), and a chat model to tidy it | A Groq or OpenAI key |
| **The phone** | Android's recogniser, on the phone when it can, with words as you say them. Gemini can polish them | Nothing |
| **Gboard's voice typing** | Hands over to it, and it hands back | Gboard |

**Change text by talking:** select some, then say what to do with it: "make this friendlier", "in Spanish", "as a list". If a call fails, what you said is kept, and one touch sends it again.

## What stays on the phone

Everything it learns: words, phrases, swipes, where your thumbs land. Three things leave it, only when you use them: your voice with the text around the cursor, to the service you chose; numbers about your taps, for an AI review; and a look for a new build. Password and private fields teach it nothing. API keys and the clipboard stay out of cloud backups.

## Building it

Java 17 and the Android SDK (35): `./gradlew assembleRelease`. The tests that need no phone: `./gradlew testDebugUnitTest`. The ones that use a real keyboard by touch need an emulator: `bash tools/emulator/run.sh`.

```
app/src/main/java/com/garrietta/crescent/
  CrescentIME.kt        the keyboard service: only who talks to whom
  keyboard/             scenes, touch, drawing, the word line, the arc
  input/                the typing rules, the text field, learning, feedback
  suggest/              one thread of language: dictionary, corrections, next words, swipes
  layout/               postures, the fit engine, keyboards made ready in the background
  panels/  ime/         emoji, clipboard, layouts; autofill, clipboard watch, upkeep
  design/               palettes, type, motion, icons, how a stone is drawn
  data/                 settings, clips, files that are never half written, backup
  dictation/  spell/    voice; Android's spell checker
  settings/  studio/    the app's pages; the typing test and thumb measuring
  core/                 plain Java, no Android: thumb fitting, the solver, the shape of the stones, learning, words
design/                 the prototype to click through, the marks, and what makes them
docs/redesign/          the audit, the design, and how to check it
```

The five classes in the root package keep their names because Android knows the keyboard by them.

The APK is signed with `app/crescent-debug.keystore`, whose password is public. That lets builds install over each other, and it also means anyone could sign one. [Make a key of your own](docs/redesign/VERIFY.md#rotating-the-signing-key) and every build after that is signed with both.

## Credits

Word frequencies from [wordfreq](https://github.com/rspeer/wordfreq) (CC BY-SA 4.0). Next words from Google Books Ngram lists by [orgtre](https://github.com/orgtre/google-books-ngram-frequency) (CC BY 3.0). Emoji names from [gemoji](https://github.com/github/gemoji) (MIT). [Atkinson Hyperlegible Next](https://www.brailleinstitute.org/freefont/) by the Braille Institute (SIL OFL 1.1). Inspired by the Japanese iOS keyboard FLKB.
