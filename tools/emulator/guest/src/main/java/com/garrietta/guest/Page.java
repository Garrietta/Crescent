package com.garrietta.guest;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.style.SuggestionSpan;
import android.view.ContentInfo;
import android.view.View;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.InputStream;

/**
 * A page as any app might have one: somewhere to sign in and somewhere to write. It says in plain
 * text what it was given: the login, a picture, and the words Android's spell checker has marked.
 * am start --ei logins 6 --es message "I saw teh dog" --ez copy true
 */
public class Page extends Activity {
    /** How many logins the password manager knows for this page. */
    static int logins = 0;
    private EditText user, pass, message;
    private TextView filled, picture, marked;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        logins = getIntent().getIntExtra("logins", 0);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        user = field(col, "Email", InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        user.setAutofillHints(View.AUTOFILL_HINT_USERNAME);
        pass = field(col, "Password", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pass.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
        message = field(col, "Message", InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        message.setOnReceiveContentListener(new String[] {"image/*"}, this::take);
        filled = line(col);
        picture = line(col);
        picture.setText("picture: none");
        marked = line(col);
        col.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            v.setPadding(bars.left + 48, bars.top + 24, bars.right + 48, bars.bottom);
            return insets;
        });
        setContentView(col);
        String text = getIntent().getStringExtra("message");
        if (text != null) {
            // A text field finds out which language to check once somebody writes in it, and checks a
            // sentence when the writing has moved past it.
            message.setText(text);
            message.postDelayed(() -> message.append(" a"), 2500);
            message.postDelayed(() -> message.append(" lot. "), 4000);
        }
        if (getIntent().getBooleanExtra("copy", false))
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newUri(getContentResolver(), "picture", Pictures.ONE));
        look();
    }

    private EditText field(LinearLayout col, String name, int more) {
        EditText e = new EditText(this);
        e.setHint(name);
        e.setInputType(InputType.TYPE_CLASS_TEXT | more);
        col.addView(e, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private TextView line(LinearLayout col) {
        TextView t = new TextView(this);
        col.addView(t);
        return t;
    }

    private ContentInfo take(View v, ContentInfo given) {
        Uri u = given.getClip().getItemAt(0).getUri();
        if (u == null) return given; // text goes its usual way
        try (InputStream in = getContentResolver().openInputStream(u)) {
            Bitmap b = BitmapFactory.decodeStream(in);
            picture.setText("picture: " + b.getWidth() + " x " + b.getHeight() + " " + getContentResolver().getType(u));
        } catch (Exception e) {
            picture.setText("picture: " + e);
        }
        return null;
    }

    private void look() {
        filled.setText("filled: " + user.getText() + " / " + pass.getText());
        StringBuilder s = new StringBuilder();
        Editable t = message.getText();
        for (SuggestionSpan span : t.getSpans(0, t.length(), SuggestionSpan.class)) {
            if ((span.getFlags() & SuggestionSpan.FLAG_MISSPELLED) == 0) continue;
            s.append(s.length() == 0 ? "" : "; ").append(t.subSequence(t.getSpanStart(span), t.getSpanEnd(span))).append(" > ").append(String.join(", ", span.getSuggestions()));
        }
        marked.setText("marked: " + (s.length() == 0 ? "nothing" : s));
        message.postDelayed(this::look, 300);
    }
}
