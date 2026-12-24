package com.garrietta.crescent

import com.garrietta.crescent.data.Prefs
import android.content.Context
import android.content.pm.PackageManager
import android.view.autofill.AutofillManager
import org.xmlpull.v1.XmlPullParser

/**
 * Which autofill service (password manager) Android uses, and whether it can put its sign-ins
 * on a keyboard's toolbar. Settings shows this beside what happened at recent sign-in fields,
 * so it's clear whether a missing chip is the keyboard's doing or the service's.
 */
object AutofillCheck {

    class Service(val label: String, val pkg: String, val chips: Boolean?)

    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    fun service(ctx: Context): Service? {
        val cn = try {
            ctx.getSystemService(AutofillManager::class.java)?.autofillServiceComponentName
        } catch (_: Exception) {
            null
        } ?: return null
        val pm = ctx.packageManager
        var label = if (cn.packageName == "com.google.android.gms") "Google" else cn.packageName
        var chips: Boolean? = null
        try {
            val si = pm.getServiceInfo(cn, PackageManager.GET_META_DATA)
            if (cn.packageName != "com.google.android.gms") {
                label = si.applicationInfo.loadLabel(pm).toString().ifBlank { label }
            }
            val p = si.loadXmlMetaData(pm, "android.autofill")
            if (p != null) {
                try {
                    var ev = p.eventType
                    while (ev != XmlPullParser.END_DOCUMENT) {
                        if (ev == XmlPullParser.START_TAG && p.name == "autofill-service") {
                            val res = p.getAttributeResourceValue(ANDROID_NS, "supportsInlineSuggestions", 0)
                            chips = if (res != 0) {
                                pm.getResourcesForApplication(si.applicationInfo).getBoolean(res)
                            } else {
                                p.getAttributeValue(ANDROID_NS, "supportsInlineSuggestions")?.toBoolean() ?: false
                            }
                            break
                        }
                        ev = p.next()
                    }
                } finally {
                    p.close()
                }
            }
        } catch (_: Exception) {
        }
        return Service(label, cn.packageName, chips)
    }

    /** A few lines for Settings: the service, what it can do, and the latest sign-in fields. */
    fun summary(ctx: Context, prefs: Prefs): String {
        val sb = StringBuilder()
        val s = service(ctx)
        when {
            s == null -> sb.append("No autofill service is chosen. Pick your password manager (Google, Bitwarden, Samsung Pass…) in Android's settings under Passwords & autofill.")
            s.chips == false -> sb.append("Autofill service: ${s.label}. It can't put sign-ins on a keyboard, so Android shows them in its own pop-up under the field, whichever keyboard is up.")
            else -> {
                sb.append("Autofill service: ${s.label}")
                if (s.chips == true) sb.append(", which can put sign-ins on the keyboard toolbar.") else sb.append(".")
                if (s.pkg.contains("bitwarden")) {
                    sb.append(" In Bitwarden, set Settings › Autofill › Display autofill suggestions to Inline and keep the vault unlocked.")
                }
            }
        }
        val events = prefs.autofillEvents()
        sb.append("\n\n")
        if (events.isEmpty()) {
            sb.append("No sign-in fields seen yet: tap a username or password field with Crescent up, then come back here.")
        } else {
            sb.append("Recent sign-in fields:")
            for (e in events.take(4)) sb.append("\n• ").append(e)
        }
        return sb.toString()
    }
}
