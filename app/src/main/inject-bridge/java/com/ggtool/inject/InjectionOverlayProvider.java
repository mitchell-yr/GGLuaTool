package com.ggtool.inject;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.util.Log;

/** Non-exported, no data API. Its only purpose is early, automatic installation. */
public final class InjectionOverlayProvider extends ContentProvider {
    @Override public boolean onCreate() {
        Log.i("GGToolOverlay", "PROVIDER_ON_CREATE");
        InjectionOverlay.install(getContext());
        return true;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                    String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
