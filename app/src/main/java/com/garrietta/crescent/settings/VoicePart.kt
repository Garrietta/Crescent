package com.garrietta.crescent.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import com.garrietta.crescent.data.Prefs

/** Who listens, and how it is written down. The group of whoever is chosen comes first. */
internal fun voicePart(h: Host): List<Group> {
    val p = h.prefs
    val gemini = Group("Gemini",
        Item("Gemini API key", "google ai key token") { k ->
            k.field("Gemini API key", "Paste your key", p.geminiKey, Kit.Entry.SECRET) { p.geminiKey = it }
        },
        Item("Get a free Gemini key", "google ai studio") { k ->
            k.action("Get a free Gemini key", "Keys stay on this phone and out of its backups", "Open") { h.start(web("https://aistudio.google.com/apikey")) }
        },
        Item("Gemini model", "flash lite smart fast") { k ->
            val f = k.field("Gemini model", Prefs.DEFAULT_GEMINI_MODEL, p.geminiModel, Kit.Entry.CODE) { p.geminiModel = it.ifBlank { Prefs.DEFAULT_GEMINI_MODEL } }
            f.addView(k.note("gemini-3.5-flash-lite is the fastest, gemini-3.8-flash the more careful"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = k.dp(6) })
            f
        },
    )
    val whisper = Group("Whisper",
        Item("Whisper service", "groq openai compatible server base url") { k -> whisperService(k, h) },
        Item("Whisper API key", "groq openai key token") { k ->
            k.field("Whisper API key", "Paste your key", p.oaiKey, Kit.Entry.SECRET) { p.oaiKey = it }
        },
        Item("Get a free Groq key", "whisper") { k ->
            k.action("Get a free Groq key", null, "Open") { h.start(web("https://console.groq.com/keys")) }
        },
        Item("Tidy what Whisper heard", "clean up transcript filler um punctuation") { k ->
            k.toggle("Tidy what Whisper heard", "Takes out “um” and false starts. Needs a clean-up model", { p.oaiCleanup }) { p.oaiCleanup = it }
        },
    )
    val phone = Group("The phone's own",
        Item("Listen on the phone", "on-device offline private google speech") { k ->
            k.toggle("Listen on the phone", "Private and works offline, once its language pack is there", { p.googleOnDevice }) { p.googleOnDevice = it }
        },
        Item("Polish with Gemini", "clean up google speech") { k ->
            k.toggle("Polish with Gemini", "Sends the words, not the sound. Needs a Gemini key", { p.googlePolish }) { p.googlePolish = it }
        },
    )
    val own = when (p.dictEngine) {
        "gemini" -> listOf(gemini, whisper, phone)
        "whisper" -> listOf(whisper, gemini, phone)
        else -> listOf(phone, gemini, whisper)
    }
    val mic = h.activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    return listOf(
        Group("Who listens",
            if (mic) null else Item("Allow the microphone", "permission record audio") { k ->
                k.action("Allow the microphone", "Only used while you are talking to it", "Allow", Kit.Look.GO) { h.askForMic() }
            },
            Item("Who listens", "dictation engine speech recognition gemini whisper google gboard") { k ->
                k.options(listOf(
                    Triple("gemini", "Gemini", "Writes clean text as you would have typed it. Needs a key"),
                    Triple("whisper", "Whisper", "Through Groq, OpenAI or your own server. Needs a key"),
                    Triple("google", "The phone", "Free, and can work offline"),
                    Triple("gboard", "Gboard's voice typing", "Hands over to Gboard, which hands back when done"),
                ), { p.dictEngine }) { p.dictEngine = it; h.redraw() }
            },
        ),
        Group("How it is written",
            Item("How it is written", "style clean verbatim word for word") { k ->
                k.choice("How it is written", null, listOf("clean" to "Tidied up", "verbatim" to "Word for word"), { p.dictStyle }) { p.dictStyle = it }
            },
            Item("Stop when I pause", "auto stop silence") { k ->
                k.toggle("Stop when I pause", null, { p.autoStop }) { p.autoStop = it }
            },
            Item("Names it should know", "dictionary jargon brands spelling vocabulary") { k ->
                k.field("Names it should know", "People, brands, jargon, with commas between", p.dictionary, Kit.Entry.SEVERAL) { p.dictionary = it }
            },
            Item("Change text by talking", "command edit rewrite translate selection") { k ->
                Kit.Line(k, "Change text by talking", "Select some text, tap the microphone and say what to do: “make this friendlier”, “in Spanish”")
            },
        ),
    ) + own
}

internal fun web(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url))

private fun whisperService(k: Kit, h: Host): View {
    val p = h.prefs
    val box = k.column()
    lateinit var server: EditText
    lateinit var hears: EditText
    lateinit var tidies: EditText
    fun now() = when (p.oaiBase) { Prefs.GROQ_BASE -> "groq"; Prefs.OPENAI_BASE -> "openai"; else -> "own" }
    val own = k.column()
    val pick = k.choice("Whisper service", null, listOf("groq" to "Groq", "openai" to "OpenAI", "own" to "Another"), ::now) {
        when (it) {
            "groq" -> { server.setText(Prefs.GROQ_BASE); hears.setText("whisper-large-v3-turbo"); tidies.setText("openai/gpt-oss-20b") }
            "openai" -> { server.setText(Prefs.OPENAI_BASE); hears.setText("gpt-transcribe"); tidies.setText("") }
            else -> { server.setText(""); server.requestFocus() }
        }
    }
    val f1 = k.field("Server", "https://…/v1", p.oaiBase, Kit.Entry.CODE) { p.oaiBase = it }
    val f2 = k.field("Model that listens", "whisper-large-v3-turbo", p.oaiSttModel, Kit.Entry.CODE) { p.oaiSttModel = it }
    val f3 = k.field("Model that tidies", "None", p.oaiChatModel, Kit.Entry.CODE) { p.oaiChatModel = it }
    server = f1.input
    hears = f2.input
    tidies = f3.input
    box.addView(pick)
    for (f in listOf(f1, f2, f3)) own.addView(f.apply { setPadding(0, 0, 0, k.dp(12)) })
    box.addView(own)
    return box
}
