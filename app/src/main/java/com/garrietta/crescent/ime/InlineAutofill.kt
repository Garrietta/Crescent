package com.garrietta.crescent.ime

import android.annotation.SuppressLint
import android.graphics.drawable.Icon
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.LinearLayout
import android.widget.inline.InlinePresentationSpec
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.garrietta.crescent.R
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.design.Theme
import com.garrietta.crescent.keyboard.KeyboardDeck

/**
 * Saved logins, addresses and one-time codes from the phone's autofill service (Google, Samsung
 * Pass, 1Password...), as chips on the word line. The service draws each chip in its own process,
 * so the keyboard never sees what is in them; it only gives them a place and a style.
 */
class InlineAutofill(
    private val service: InputMethodService, private val prefs: Prefs, private val deck: () -> KeyboardDeck?,
    /** How wide a place there is for them on the word line, px, and whether it is free just now. */
    private val room: () -> Float, private val free: () -> Boolean,
    private val changed: (Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    /** Bumped on each new answer or clear, so chips still being drawn for an old one are dropped. */
    private var seq = 0
    /** An answer that came before the keyboard's views were made. */
    private var pending: List<InlineSuggestion>? = null

    /** The logins have the word line. */
    var showing = false; private set

    private fun px(v: Float) = (v * service.resources.displayMetrics.density).toInt()

    /** As wide as a login may be and still leave the next one peeping out. */
    private fun widest(): Int = room().let { (it - px(if (it < px(300f)) 14f else 28f)).toInt().coerceIn(px(120f), px(420f)) }

    /** The size and look of the chips we have room for. Null leaves Android's own pop-up under the field. */
    @SuppressLint("RestrictedApi")
    fun request(theme: Theme): InlineSuggestionsRequest? {
        if (!prefs.inlineAutofill) {
            note("logins are off in the keyboard, so Android showed its own pop-up")
            return null
        }
        val p = theme.palette
        return try {
            val bg = Icon.createWithResource(service, if (p.dark) R.drawable.chip_bg else R.drawable.chip_bg_light)
            val style = InlineSuggestionUi.newStyleBuilder()
                .setSingleIconChipStyle(ViewStyle.Builder().setBackground(bg).setPadding(px(8f), 0, px(8f), 0).build())
                .setChipStyle(ViewStyle.Builder().setBackground(bg).setPadding(px(12f), 0, px(12f), 0).build())
                .setStartIconStyle(ImageViewStyle.Builder().setLayoutMargin(0, 0, px(6f), 0).build())
                .setTitleStyle(TextViewStyle.Builder().setLayoutMargin(0, 0, px(4f), 0).setTextColor(p.legend).setTextSize(15f).build())
                .setSubtitleStyle(TextViewStyle.Builder().setLayoutMargin(0, 0, px(4f), 0).setTextColor(p.hint).setTextSize(12f).build())
                .setEndIconStyle(ImageViewStyle.Builder().setLayoutMargin(0, 0, 0, 0).build())
                .build()
            val h = px(CHIP_DP)
            val spec = InlinePresentationSpec.Builder(Size(px(48f), h), Size(widest(), h))
                .setStyle(UiVersions.newStylesBuilder().addStyle(style).build()).build()
            val r = InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(6).build()
            note("the keyboard asked for logins and none came")
            r
        } catch (e: Exception) {
            note("the keyboard couldn't ask for logins (${e.javaClass.simpleName})")
            null
        }
    }

    fun answer(response: InlineSuggestionsResponse): Boolean {
        val list = response.inlineSuggestions
        if (list.isEmpty()) {
            clear()
            return true
        }
        val my = ++seq
        val n = list.count { !it.info.isPinned }
        note(if (n == 0) "only the password manager's own button came" else if (n == 1) "one login came" else "$n logins came", replace = true)
        if (deck() == null) pending = list else show(list, my)
        return true
    }

    fun viewReady() {
        showing = false // on the keyboard before this one, if at all
        val list = pending ?: return
        pending = null
        val my = seq
        main.post { show(list, my) }
    }

    /** All chips are drawn first and shown together: saved logins first, the service's own button last. */
    private fun show(list: List<InlineSuggestion>, my: Int) {
        val h = px(CHIP_DP)
        val order = list.filter { !it.info.isPinned } + list.filter { it.info.isPinned }
        val views = arrayOfNulls<View>(order.size)
        var waiting = order.size
        var done = false
        fun attach() {
            val d = deck() ?: return
            if (done || my != seq || !free()) return
            done = true
            val got = views.filterNotNull()
            if (got.isEmpty()) {
                note("${order.size} came, but none could be drawn", replace = true)
                return
            }
            d.chipRow.removeAllViews()
            for (v in got) {
                // It comes with its size. It can't be asked for it: what is in it belongs to another app, so
                // "as wide as it needs" is nothing at all.
                val w = v.layoutParams?.width?.takeIf { it > 0 } ?: px(160f)
                d.chipRow.addView(v, LinearLayout.LayoutParams(w, h).apply { setMargins(px(3f), 0, px(3f), 0) })
            }
            d.chips.scrollTo(0, 0)
            showing = true
            d.showChips(true)
            changed(true)
        }
        for ((i, s) in order.withIndex()) try {
            s.inflate(service, Size(ViewGroup.LayoutParams.WRAP_CONTENT, h), service.mainExecutor) { v ->
                views[i] = v
                if (--waiting <= 0) attach()
            }
        } catch (_: Exception) {
            if (--waiting <= 0) attach()
        }
        // a chip the service never draws doesn't hold up the others
        main.postDelayed({ attach() }, 1500)
    }

    fun clear() {
        seq++
        pending = null
        if (showing) {
            showing = false
            deck()?.showChips(false)
            changed(false)
        }
    }

    /** One line for the autofill check in Settings: when, which app, what happened. */
    private fun note(what: String, replace: Boolean = false) {
        try {
            val pkg = service.currentInputEditorInfo?.packageName
            val pm = service.packageManager
            val app = pkg?.let { try { pm.getApplicationLabel(pm.getApplicationInfo(it, 0)).toString() } catch (_: Exception) { it } } ?: "an app"
            val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())
            prefs.noteAutofill("$time in $app: $what", replace)
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val CHIP_DP = 38f
    }
}
