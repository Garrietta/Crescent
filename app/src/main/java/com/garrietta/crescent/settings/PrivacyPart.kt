package com.garrietta.crescent.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.garrietta.crescent.AutofillCheck
import com.garrietta.crescent.data.Clips
import com.garrietta.crescent.layout.LayoutStore
import com.garrietta.crescent.layout.Posture
import com.garrietta.crescent.suggest.Language

/** What it keeps, and how to make it let go. */
internal fun privacyPart(h: Host): List<Group> {
    val p = h.prefs
    return listOf(
        Group("Clipboard",
            Item("Keep what I copy", "clipboard history") { k ->
                k.toggle("Keep what I copy", "So you can paste more than the last thing", { p.clipboardHistory }) { p.clipboardHistory = it }
            },
            Item("Keep clips for", "clipboard expire delete time") { k ->
                k.choice("Keep clips for", "Pinned ones always stay", listOf("60" to "1 hour", "1440" to "1 day", "0" to "Until full"), { nearestKeep(p.clipKeepMinutes) }) { p.clipKeepMinutes = it.toInt() }
            },
            Item("Hide copied passwords", "sensitive clipboard dots") { k ->
                k.toggle("Hide copied passwords", "Shown as dots, and never kept", { p.hideSensitive }) { p.hideSensitive = it }
            },
            Item("Clear the clipboard history", "delete clips") { k ->
                k.confirm("Clear the clipboard history", null, "Clear", "Delete every clip, pinned ones too?") {
                    Clips.of(h.activity, p).clearAll()
                    h.say("Clipboard history cleared")
                }
            },
        ),
        Group("Passwords",
            Item("Sign in from the keyboard", "autofill password manager inline suggestions chips login") { k ->
                k.toggle("Sign in from the keyboard", "Your password manager's logins, above the keys. Off, they pop up under the field", { p.inlineAutofill }) { p.inlineAutofill = it }
            },
            Item("Password manager", "autofill service google bitwarden samsung pass choose") { k ->
                val line = k.action("Password manager", null, "Choose") {
                    if (!h.start(Intent("android.settings.CREDENTIAL_PROVIDER").setData(Uri.parse("package:" + h.activity.packageName))) &&
                        !h.start(Intent("android.settings.CREDENTIAL_PROVIDER"))) h.start(Intent(Settings.ACTION_SETTINGS))
                }
                h.follow { h.later({ AutofillCheck.summary(h.activity, p) }) { r -> line.say(r.getOrDefault("")) } }
                line
            },
            Item("Forget saved email addresses", "delete emails sign-in") { k ->
                val box = k.confirm("Forget saved email addresses", "Ones you typed into sign-in fields, offered again next time", "Forget", "Forget every address it offers?") {
                    p.forgetEmails()
                    h.say("Addresses forgotten")
                }
                box
            },
        ),
        Group("What it knows",
            Item("Where things go", "privacy data network internet") { k ->
                Kit.Line(k, "Where things go", "What it learns stays on this phone. Three things leave it, only when you use them: your voice with the text around the cursor, to the service you chose; numbers about your taps, for an AI review; and a look for a new build. Password and private fields teach it nothing and send nothing")
            },
            Item("Delete everything it has learned", "reset erase wipe privacy forget all") { k ->
                k.confirm("Delete everything it has learned", "Words, phrases, swipes, addresses, clips and where your thumbs land", "Delete",
                    "Delete it all? Your settings, thumb measurements and typing tests stay") {
                    p.clearPersonalWords()
                    p.unblockWords()
                    p.forgetPhrases = true
                    p.forgetEmails()
                    p.emojiRecent = ""
                    p.swipeMemoryVersion = p.swipeMemoryVersion + 1
                    Clips.of(h.activity, p).clearAll()
                    h.later({
                        Language.SWIPE_CLASSES.forEach { Language.swipeFile(h.activity, it).delete() }
                        val s = LayoutStore(h.activity)
                        for (q in Posture.ALL) s.forgetLearning(q.id)
                        p.bumpErgo()
                    }) {
                        h.say("Everything it learned is gone")
                        h.refit()
                        h.refresh()
                    }
                }
            },
        ),
    )
}

/** Older values that aren't one of the choices show as the nearest one. */
private fun nearestKeep(minutes: Int) = when {
    minutes <= 0 -> "0"
    minutes <= 360 -> "60"
    else -> "1440"
}
