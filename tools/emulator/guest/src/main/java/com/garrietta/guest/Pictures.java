package com.garrietta.guest;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;

/** One picture, 64 by 48, that other apps may only read when they are given leave to. */
public class Pictures extends ContentProvider {
    static final Uri ONE = Uri.parse("content://com.garrietta.guest.pictures/one.png");

    @Override public boolean onCreate() {
        return true;
    }

    @Override public String getType(Uri uri) {
        return "image/png";
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = new File(getContext().getCacheDir(), "one.png");
        Bitmap b = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.rgb(255, 157, 104));
        try (FileOutputStream o = new FileOutputStream(f)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        } catch (IOException e) {
            throw new FileNotFoundException(e.toString());
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
        return null;
    }

    @Override public Uri insert(Uri uri, ContentValues v) {
        return null;
    }

    @Override public int delete(Uri uri, String where, String[] args) {
        return 0;
    }

    @Override public int update(Uri uri, ContentValues v, String where, String[] args) {
        return 0;
    }
}
