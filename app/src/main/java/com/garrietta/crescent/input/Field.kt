package com.garrietta.crescent.input

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.garrietta.crescent.R
import com.garrietta.crescent.TrainingBus
import com.garrietta.crescent.keyboard.Board

/** What kind of field is being typed into, and what that allows. Worked out once, when it opens. */
class Field(
    val board: Board,
    /** Which bottom row the letters have. */
    val address: Address,
    val password: Boolean,
    /** The app asked not to learn from it (incognito tabs), or it is a password. */
    val secret: Boolean,
    val training: Boolean,
    /** Dictionary words are welcome: suggestions, autocorrect. */
    val words: Boolean,
    val autoCap: Boolean,
    /** Asks for an email address or a sign-in name. */
    val wantsEmail: Boolean,
    val multiline: Boolean,
    val enterText: String?,
    val enterIcon: Int,
    /** Words the app shows in the empty field, 3 letters or more. */
    val hintWords: List<String>,
    val packageName: String,
    val hint: String,
    /** Kinds of picture the app accepts ("image/png", "image/&#42;"). */
    val pictures: Array<String>,
) {
    enum class Address { NONE, EMAIL, URL }

    companion object {
        val NONE = Field(Board.LETTERS, Address.NONE, false, true, false, false, false, false, false, null, R.drawable.ic_enter, emptyList(), "", "", emptyArray())

        private val SIGN_IN = listOf("email", "e-mail", "username", "user name", "sign in", "login", "log in", "account")

        fun of(info: EditorInfo, ownPackage: String): Field {
            val cls = info.inputType and InputType.TYPE_MASK_CLASS
            val v = info.inputType and InputType.TYPE_MASK_VARIATION
            val flags = info.inputType and InputType.TYPE_MASK_FLAGS
            val text = cls == InputType.TYPE_CLASS_TEXT
            val pin = cls == InputType.TYPE_CLASS_NUMBER && v == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            val password = pin || text && (v == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
            val email = text && (v == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || v == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
            val url = text && v == InputType.TYPE_TEXT_VARIATION_URI
            val quiet = (flags and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0 || email || url || v == InputType.TYPE_TEXT_VARIATION_FILTER
            val training = info.packageName == ownPackage && info.privateImeOptions == TrainingBus.MARKER
            val hint = info.hintText?.toString() ?: ""
            val label = (hint + " " + (info.fieldName ?: "")).lowercase()
            val (enterText, enterIcon) = enter(info)
            return Field(
                board = when (cls) {
                    InputType.TYPE_CLASS_NUMBER -> if (pin) Board.PIN else Board.NUMBER
                    InputType.TYPE_CLASS_PHONE -> Board.PHONE
                    InputType.TYPE_CLASS_DATETIME -> Board.DATETIME
                    else -> Board.LETTERS
                },
                address = if (email) Address.EMAIL else if (url) Address.URL else Address.NONE,
                password = password,
                secret = password || (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0,
                training = training,
                words = text && !password && !quiet && !training,
                autoCap = text && !password && !quiet,
                wantsEmail = text && !password && (email || SIGN_IN.any { label.contains(it) }),
                multiline = text && (flags and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0,
                enterText = enterText,
                enterIcon = enterIcon,
                hintWords = hint.split(Regex("\\W+")).filter { it.length >= 3 }.map { it.lowercase() },
                packageName = info.packageName ?: "",
                hint = hint,
                pictures = info.contentMimeTypes ?: emptyArray(),
            )
        }

        /** What Enter says. The app's own word for it wins, if it is short enough for a key. */
        private fun enter(info: EditorInfo): Pair<String?, Int> {
            val own = info.actionLabel?.toString()?.trim()
            if (!own.isNullOrEmpty() && own.length <= 7 && info.actionId != 0) return Pair(own, 0)
            if ((info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) return Pair(null, R.drawable.ic_enter)
            return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_GO -> Pair("Go", 0)
                EditorInfo.IME_ACTION_SEARCH -> Pair("Search", 0)
                EditorInfo.IME_ACTION_SEND -> Pair("Send", 0)
                EditorInfo.IME_ACTION_NEXT -> Pair("Next", 0)
                EditorInfo.IME_ACTION_DONE -> Pair("Done", 0)
                EditorInfo.IME_ACTION_PREVIOUS -> Pair("Back", 0)
                else -> Pair(null, R.drawable.ic_enter)
            }
        }
    }
}
