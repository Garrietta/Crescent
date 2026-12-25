package com.garrietta.guest;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.app.assist.AssistStructure;
import android.app.slice.Slice;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.CancellationSignal;
import android.service.autofill.AutofillService;
import android.service.autofill.Dataset;
import android.service.autofill.FillCallback;
import android.service.autofill.FillRequest;
import android.service.autofill.FillResponse;
import android.service.autofill.InlinePresentation;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveRequest;
import android.util.Log;
import android.view.View;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;
import android.view.inputmethod.InlineSuggestionsRequest;
import android.widget.RemoteViews;
import android.widget.inline.InlinePresentationSpec;
import androidx.autofill.inline.UiVersions;
import androidx.autofill.inline.v1.InlineSuggestionUi;
import java.util.List;

/** A password manager that knows a few made-up logins. It offers them to the keyboard if that asks for them. */
@SuppressWarnings("deprecation") // the newer calls need Android 13, the app under test 12
public class Logins extends AutofillService {
    private static final String[] WHO = {
        "anna@example.com", "work@example.com", "family@example.com", "old.account@example.com", "shop@example.com", "someone.else@example.com",
    };

    @Override public void onFillRequest(FillRequest request, CancellationSignal cancel, FillCallback callback) {
        AssistStructure page = request.getFillContexts().get(request.getFillContexts().size() - 1).getStructure();
        AutofillId[] at = new AutofillId[2];
        for (int i = 0; i < page.getWindowNodeCount(); i++) find(page.getWindowNodeAt(i).getRootViewNode(), at);
        if (at[0] == null || at[1] == null || Page.logins == 0) {
            callback.onSuccess(null);
            return;
        }
        InlineSuggestionsRequest ask = request.getInlineSuggestionsRequest();
        List<InlinePresentationSpec> room = ask == null ? List.of() : ask.getInlinePresentationSpecs();
        boolean known = !room.isEmpty() && UiVersions.getVersions(room.get(0).getStyle()).contains(UiVersions.INLINE_UI_VERSION_1);
        Log.i("GUEST", "asked by the keyboard: " + (ask != null) + ", in a style this understands: " + known);
        FillResponse.Builder all = new FillResponse.Builder();
        for (int i = 0; i < Math.min(Page.logins, WHO.length); i++) {
            RemoteViews menu = new RemoteViews(getPackageName(), android.R.layout.simple_list_item_1);
            menu.setTextViewText(android.R.id.text1, WHO[i]);
            AutofillValue user = AutofillValue.forText(WHO[i]);
            AutofillValue pass = AutofillValue.forText("secret-" + i);
            Dataset.Builder one = new Dataset.Builder();
            if (known) {
                InlinePresentation chip = chip(WHO[i], room.get(Math.min(i, room.size() - 1)));
                one.setValue(at[0], user, menu, chip);
                one.setValue(at[1], pass, menu, chip);
            } else {
                one.setValue(at[0], user, menu);
                one.setValue(at[1], pass, menu);
            }
            all.addDataset(one.build());
        }
        callback.onSuccess(all.build());
    }

    @SuppressLint("RestrictedApi")
    private InlinePresentation chip(String who, InlinePresentationSpec room) {
        PendingIntent about = PendingIntent.getActivity(this, 0, new Intent(this, Page.class), PendingIntent.FLAG_IMMUTABLE);
        Slice slice = InlineSuggestionUi.newContentBuilder(about).setTitle(who).setSubtitle("Test login").setContentDescription(who)
            .setStartIcon(Icon.createWithResource(this, android.R.drawable.ic_lock_lock)).build().getSlice();
        return new InlinePresentation(slice, room, false);
    }

    private static void find(AssistStructure.ViewNode n, AutofillId[] at) {
        String[] hints = n.getAutofillHints();
        if (hints != null) for (String h : hints) {
            if (h.equals(View.AUTOFILL_HINT_USERNAME)) at[0] = n.getAutofillId();
            if (h.equals(View.AUTOFILL_HINT_PASSWORD)) at[1] = n.getAutofillId();
        }
        for (int i = 0; i < n.getChildCount(); i++) find(n.getChildAt(i), at);
    }

    @Override public void onSaveRequest(SaveRequest request, SaveCallback callback) {
        callback.onSuccess();
    }
}
