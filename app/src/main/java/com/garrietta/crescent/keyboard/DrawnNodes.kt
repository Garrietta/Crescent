package com.garrietta.crescent.keyboard

import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityNodeProvider

/**
 * What a view draws itself, keys, words or emoji, as real buttons for TalkBack and switch access.
 * An id is a place in the list of what there is to press just now. From a key to a word a finger
 * crosses from one view to another, so there the deck follows it (KeyboardDeck.dispatchHoverEvent);
 * a view by itself passes on its hover events to [hover].
 */
abstract class DrawnNodes(private val view: View) : AccessibilityNodeProvider() {
    private var focused = -1

    abstract val count: Int
    abstract fun name(id: Int): String
    /** In the view, px. */
    abstract fun place(id: Int): RectF
    /** The one under a finger, or -1. */
    abstract fun at(x: Float, y: Float): Int
    abstract fun press(id: Int)
    open fun canHold(id: Int) = false
    open fun hold(id: Int) {}
    /** Whether it puts a character in the text, which TalkBack reads out in its own way. */
    open fun types(id: Int) = false

    override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
        if (id == View.NO_ID) {
            val n = AccessibilityNodeInfo(view)
            view.onInitializeAccessibilityNodeInfo(n)
            for (i in 0 until count) n.addChild(view, i)
            return n
        }
        if (id !in 0 until count) return null
        val n = AccessibilityNodeInfo(view, id)
        n.packageName = view.context.packageName
        n.className = BUTTON
        n.contentDescription = name(id)
        n.setParent(view)
        n.isEnabled = true
        n.isVisibleToUser = view.isShown
        n.isClickable = true
        n.isLongClickable = canHold(id)
        n.isFocusable = true
        n.isTextEntryKey = types(id)
        n.isAccessibilityFocused = focused == id
        n.addAction(AccessibilityAction.ACTION_CLICK)
        if (canHold(id)) n.addAction(AccessibilityAction.ACTION_LONG_CLICK)
        n.addAction(if (focused == id) AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS else AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
        val r = Rect()
        place(id).roundOut(r)
        val at = IntArray(2)
        view.getLocationOnScreen(at)
        r.offset(at[0], at[1])
        n.setBoundsInScreen(r)
        return n
    }

    override fun performAction(id: Int, action: Int, args: Bundle?): Boolean {
        if (id == View.NO_ID) return view.performAccessibilityAction(action, args)
        if (id !in 0 until count) return false
        when (action) {
            AccessibilityNodeInfo.ACTION_CLICK -> {
                send(id, AccessibilityEvent.TYPE_VIEW_CLICKED)
                once(id, false)
            }
            AccessibilityNodeInfo.ACTION_LONG_CLICK -> {
                if (!canHold(id)) return false
                hold(id)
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

    private var last = -1
    private var lastAt = 0L
    private var lastLifted = false

    /** The finger that was reading it out left the glass there. */
    fun lift(id: Int) = once(id, true)

    /** TalkBack may press what a finger was lifted from by itself as well; between the two it is pressed once. */
    private fun once(id: Int, lifted: Boolean) {
        val now = SystemClock.uptimeMillis()
        val same = id == last && lifted != lastLifted && now - lastAt < 400
        last = if (same) -1 else id
        lastAt = now
        lastLifted = lifted
        if (!same) press(id)
    }

    private var over = -1

    /** Exploring by touch inside this view: names the one under the finger. A double tap presses it. */
    fun hover(e: MotionEvent): Boolean {
        if (view.context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true) return false
        val id = if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) -1 else at(e.x, e.y)
        if (id != over) {
            if (over >= 0) send(over, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
            over = id
            if (id >= 0) send(id, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        }
        return true
    }

    /** There are others now, or in other places. */
    fun changed() {
        if (!listening()) return
        val e = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        e.contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
        e.setSource(view)
        e.packageName = view.context.packageName
        view.parent?.requestSendAccessibilityEvent(view, e)
    }

    fun send(id: Int, type: Int) {
        if (!listening()) return
        val e = AccessibilityEvent(type)
        e.setSource(view, id)
        e.packageName = view.context.packageName
        e.className = BUTTON
        if (id in 0 until count) e.contentDescription = name(id)
        view.parent?.requestSendAccessibilityEvent(view, e)
    }

    private fun listening() = view.context.getSystemService(AccessibilityManager::class.java)?.isEnabled == true

    companion object {
        private const val BUTTON = "android.widget.Button"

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
