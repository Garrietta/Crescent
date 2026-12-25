package com.garrietta.crescent.settings

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.garrietta.crescent.CrashLog
import com.garrietta.crescent.R
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.design.Hue
import com.garrietta.crescent.design.Motion
import com.garrietta.crescent.design.Theme
import com.garrietta.crescent.design.Type
import com.garrietta.crescent.layout.Screen
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * What the app's three screens share: the keyboard's own colours and type, a window that runs to
 * every edge, one background thread, a line of words at the bottom, and the back gesture.
 */
abstract class PageActivity : Activity(), Host {
    final override val activity: Activity get() = this
    final override lateinit var prefs: Prefs; private set
    final override val io: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "page") }
    protected lateinit var kit: Kit; private set
    protected lateinit var root: FrameLayout; private set
    protected val followers = ArrayList<() -> Unit>()

    override fun onCreate(state: Bundle?) {
        CrashLog.install(this)
        prefs = Prefs(this)
        val look = if (Theme.from(this, prefs).palette.dark) R.style.Theme_Crescent else R.style.Theme_Crescent_Day
        setTheme(look)
        super.onCreate(state)
        // Android shows its own window while the app starts: the next time in the right colour
        splashScreen.setSplashScreenTheme(look)
        window.setDecorFitsSystemWindows(false)
        @Suppress("DEPRECATION")
        window.navigationBarColor = 0
        @Suppress("DEPRECATION")
        window.statusBarColor = 0
        window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 33) backCallback = OnBackInvokedCallback { back() }
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    /** A fresh root in the theme as it is now. Call before building anything with [kit]. */
    protected fun freshRoot(): FrameLayout {
        val theme = Theme.from(this, prefs)
        kit = Kit(this, theme)
        window.setBackgroundDrawable(ColorDrawable(theme.palette.app))
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        root = FrameLayout(this)
        note = null
        followers.clear()
        // the controller exists once the window has its decor
        window.decorView.windowInsetsController?.setSystemBarsAppearance(if (theme.palette.dark) 0 else light, light)
        return root
    }

    protected fun heading(s: String) = kit.text(s, Type.HEAD, bold = true).apply { isAccessibilityHeading = true; maxLines = 1 }

    /** Something new on the page comes up a little and settles. */
    protected fun arrive(v: View) {
        if (!Motion.on) return
        v.alpha = 0f
        v.translationY = kit.dp(14).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(Motion.rise).start()
    }

    // ------------------------------------------------------------------ back

    private var backCallback: OnBackInvokedCallback? = null
    private var backTaken = false

    /** Whether the back gesture is this page's to handle; when not, Android shows where it leads and goes there. */
    protected fun takeBack(want: Boolean) {
        if (Build.VERSION.SDK_INT < 33) return
        val cb = backCallback ?: return
        if (want == backTaken) return
        backTaken = want
        if (want) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
        else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb)
    }

    protected open fun back() = finish()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = back()

    // ------------------------------------------------------------------ Host

    override fun screen(): Screen = Screen.of(this)
    override fun follow(update: () -> Unit) { followers.add(update) }
    override fun refresh() { followers.toList().forEach { it() } }
    override fun redraw() = recreate()
    override fun refit() = prefs.bumpErgo()
    override fun repaint() {}
    override fun open(part: Part, item: String?) {}
    override fun choose(types: Array<String>, picked: (Uri) -> Unit) {}
    override fun askForMic() {}

    private var note: View? = null

    /** How far above the bottom of the window [say] keeps clear. */
    protected open fun floor(): Int = 0

    override fun say(text: String, verb: String?, act: () -> Unit) {
        note?.let { root.removeView(it) }
        val v = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = kit.shape(kit.pal.ink, 16f)
            setPadding(kit.dp(18), kit.dp(6), kit.dp(if (verb == null) 18 else 8), kit.dp(6))
            minimumHeight = kit.dp(52)
            elevation = kit.dp(6).toFloat()
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        v.addView(kit.text(text, 16f, kit.pal.app), LinearLayout.LayoutParams(0, -2, 1f))
        if (verb != null) v.addView(kit.button(verb, Kit.Look.BARE) {
            root.removeView(v)
            act()
        }.apply {
            setTextColor(Hue.mix(kit.pal.app, kit.pal.goBottom, 0.75f))
            setPadding(kit.dp(14), 0, kit.dp(12), 0)
        }, LinearLayout.LayoutParams(-2, kit.dp(44)))
        val wide = minOf(kit.dp(440), root.width - 2 * kit.dp(16))
        root.addView(v, FrameLayout.LayoutParams(if (wide > 0) wide else -1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = floor() + kit.dp(12) })
        note = v
        if (Motion.on) {
            v.translationY = kit.dp(16).toFloat()
            v.alpha = 0f
            v.animate().translationY(0f).alpha(1f).setDuration(180).setInterpolator(Motion.rise).start()
        }
        v.postDelayed({ if (note === v) { root.removeView(v); note = null } }, if (verb == null) 3400L else 6000L)
    }

    override fun start(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: Exception) {
        false
    }

    override fun start(screen: Class<out Activity>) { start(Intent(this, screen)) }

    override fun <T> later(work: () -> T, done: (Result<T>) -> Unit) {
        try {
            io.execute {
                val r = runCatching(work)
                r.exceptionOrNull()?.let { CrashLog.note("page work failed: ${it.javaClass.simpleName} ${it.message}") }
                runOnUiThread { if (!isDestroyed) done(r) }
            }
        } catch (_: RejectedExecutionException) {
            // the page is closing
        }
    }
}
