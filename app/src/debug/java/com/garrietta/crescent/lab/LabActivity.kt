package com.garrietta.crescent.lab

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

/** One page with every kind of text field a keyboard meets. Debug builds only. */
class LabActivity : Activity() {
    val fields = LinkedHashMap<String, EditText>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        val text = InputType.TYPE_CLASS_TEXT
        add(col, "text", text or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT, EditorInfo.IME_ACTION_UNSPECIFIED)
        add(col, "multiline", text or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        add(col, "username", text, EditorInfo.IME_ACTION_NEXT).setAutofillHints(View.AUTOFILL_HINT_USERNAME)
        add(col, "password", text or InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE).setAutofillHints(View.AUTOFILL_HINT_PASSWORD)
        add(col, "email", text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, EditorInfo.IME_ACTION_NEXT)
        add(col, "url", text or InputType.TYPE_TEXT_VARIATION_URI, EditorInfo.IME_ACTION_GO)
        add(col, "search", text, EditorInfo.IME_ACTION_SEARCH)
        add(col, "send", text or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, EditorInfo.IME_ACTION_SEND)
        add(col, "number", InputType.TYPE_CLASS_NUMBER, EditorInfo.IME_ACTION_DONE)
        add(col, "decimal", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED, EditorInfo.IME_ACTION_DONE)
        add(col, "phone", InputType.TYPE_CLASS_PHONE, EditorInfo.IME_ACTION_DONE)
        add(col, "pin", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE)
        add(col, "date", InputType.TYPE_CLASS_DATETIME, EditorInfo.IME_ACTION_DONE)
        add(col, "incognito", text or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        add(col, "nosuggest", text or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, EditorInfo.IME_ACTION_DONE)
        val scroll = ScrollView(this)
        scroll.addView(col)
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        setContentView(scroll)
    }

    private fun add(col: LinearLayout, name: String, type: Int, ime: Int): EditText {
        val e = EditText(this).apply {
            hint = name
            inputType = type
            imeOptions = ime
            gravity = Gravity.START
            if (type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) minLines = 2
        }
        fields[name] = e
        col.addView(e, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return e
    }
}
