package com.garrietta.crescent.keyboard

import android.graphics.Rect
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider

/**
 * The drawn keys as real buttons for TalkBack and switch access: explore by touch reads the key
 * under the finger, and lifting (or a double tap) types it.
 */
class KeyNodes(private val view: KeyboardView, private val press: (SceneKey) -> Unit) : AccessibilityNodeProvider() {
    private var hovered = -1
    private var focused = -1

    private fun key(id: Int): SceneKey? = view.scene?.keys?.getOrNull(id)

    override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
        if (id == View.NO_ID) {
            val n = AccessibilityNodeInfo(view)
            view.onInitializeAccessibilityNodeInfo(n)
            if (!view.covered) view.scene?.keys?.indices?.forEach { n.addChild(view, it) }
            return n
        }
        val k = key(id) ?: return null
        val n = AccessibilityNodeInfo(view, id)
        n.packageName = view.context.packageName
        n.className = "android.widget.Button"
        n.contentDescription = view.describe(k)
        n.setParent(view)
        n.isEnabled = true
        n.isVisibleToUser = !view.covered && view.isShown
        n.isClickable = true
        n.isFocusable = true
        n.isTextEntryKey = k.cap.kind == KeyKind.CHAR || k.cap.kind == KeyKind.SPACE || k.cap.kind == KeyKind.DELETE
        n.isAccessibilityFocused = focused == id
        n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
        n.addAction(if (focused == id) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val r = Rect((k.cx - k.hw).toInt(), (k.cy - k.hh).toInt(), (k.cx + k.hw).toInt(), (k.cy + k.hh).toInt())
        r.offset(loc[0], loc[1])
        n.setBoundsInScreen(r)
        return n
    }

    override fun performAction(id: Int, action: Int, args: Bundle?): Boolean {
        if (id == View.NO_ID) return view.performAccessibilityAction(action, args)
        val k = key(id) ?: return false
        when (action) {
            AccessibilityNodeInfo.ACTION_CLICK -> {
                press(k)
                send(id, AccessibilityEvent.TYPE_VIEW_CLICKED)
            }
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                if (focused == id) return false
                focused = id
                send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            }
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                if (focused != id) return false
                focused = -1
                send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
            }
            else -> return false
        }
        return true
    }

    /** Explore by touch: announce the key under the finger; type it when the finger lifts there. */
    fun hover(e: MotionEvent): Boolean {
        val am = view.context.getSystemService(AccessibilityManager::class.java)
        if (am?.isTouchExplorationEnabled != true) return false
        val s = view.scene ?: return false
        val k = if (view.covered) null else s.literal(e.x, e.y, 24 * view.resources.displayMetrics.density)
        val id = if (k == null) -1 else s.keys.indexOf(k)
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> if (id != hovered) {
                if (hovered >= 0) send(hovered, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
                hovered = id
                if (id >= 0) send(id, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                if (hovered >= 0) send(hovered, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
                if (k != null && id == hovered) press(k)
                hovered = -1
            }
        }
        return true
    }

    fun changed() {
        hovered = -1
        val am = view.context.getSystemService(AccessibilityManager::class.java)
        if (am?.isEnabled != true) return
        val e = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        e.contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
        e.setSource(view)
        e.packageName = view.context.packageName
        view.parent?.requestSendAccessibilityEvent(view, e)
    }

    private fun send(id: Int, type: Int) {
        val am = view.context.getSystemService(AccessibilityManager::class.java)
        if (am?.isEnabled != true) return
        val e = AccessibilityEvent(type)
        e.setSource(view, id)
        e.packageName = view.context.packageName
        e.className = "android.widget.Button"
        key(id)?.let { e.contentDescription = view.describe(it) }
        view.parent?.requestSendAccessibilityEvent(view, e)
    }

    companion object {
        /** Marks a screen reader would skip or mumble, by name. */
        fun spoken(s: String): String = when (s) {
            "." -> "full stop"; "," -> "comma"; "?" -> "question mark"; "!" -> "exclamation mark"; "'" -> "apostrophe"; "\"" -> "quote"
            ":" -> "colon"; ";" -> "semicolon"; "-" -> "hyphen"; "_" -> "underscore"; "(" -> "open bracket"; ")" -> "close bracket"
            "/" -> "slash"; "\\" -> "backslash"; "@" -> "at"; "#" -> "hash"; "&" -> "and"; "*" -> "star"; "+" -> "plus"; "=" -> "equals"
            "[" -> "open square bracket"; "]" -> "close square bracket"; "{" -> "open curly bracket"; "}" -> "close curly bracket"
            "<" -> "less than"; ">" -> "greater than"; "|" -> "bar"; "~" -> "tilde"; "`" -> "backtick"; "^" -> "caret"; "%" -> "percent"
            "$" -> "dollar"; "•" -> "bullet"; " " -> "space"
            else -> s
        }
    }
}
