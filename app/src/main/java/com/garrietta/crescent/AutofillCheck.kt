package com.garrietta.crescent

import com.garrietta.crescent.data.Prefs
import android.content.Context
import android.content.pm.PackageManager
import android.view.autofill.AutofillManager
import org.xmlpull.v1.XmlPullParser

/**
 * Which autofill service (password manager) Android uses, and whether it can put its logins on a
 * keyboard. Settings shows this with what happened at the last sign-in field, so it's clear
 * whether a missing login is the keyboard's doing or the service's.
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

    /** For Settings: the service, whether it can put logins on a keyboard, and what came of the last sign-in field. */
    fun summary(ctx: Context, prefs: Prefs): String {
        val s = service(ctx)
        val who = when {
            s == null -> "None chosen. Pick yours: Google, Samsung Pass, Bitwarden"
            s.chips == false -> "${s.label}. It can't put logins on a keyboard, so Android shows them under the field"
            s.pkg.contains("bitwarden") -> "${s.label}. In its settings, set autofill suggestions to Inline, and keep it unlocked"
            s.chips == true -> "${s.label}. It can put logins above the keys"
            else -> s.label
        }
        val last = prefs.autofillEvents().firstOrNull() ?: return who
        return "$who\nLast sign-in field, $last"
    }
}
