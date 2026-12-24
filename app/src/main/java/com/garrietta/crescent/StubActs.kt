package com.garrietta.crescent
import android.app.Activity
class SettingsActivity : Activity() { companion object { const val EXTRA_SHOW_UPDATE = "x"; const val EXTRA_REQUEST_MIC = "y" } }
class SetupActivity : Activity()
class TrainActivity : Activity()
object TrainingBus {
    const val MARKER = "crescent-training"
    const val CHAR = 0
    const val DELETE = 1
    class Event(val type: Int, val slot: String, val ch: Char, val x: Double, val y: Double, val strain: Double, val pRight: Double, val time: Long)
    fun interface Listener { fun onEvent(e: Event) }
    @Volatile var listener: Listener? = null
    fun post(e: Event) { listener?.onEvent(e) }
}
