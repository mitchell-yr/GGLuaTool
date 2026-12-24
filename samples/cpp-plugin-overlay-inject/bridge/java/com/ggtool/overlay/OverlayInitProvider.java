package com.ggtool.overlay;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Process;
import android.util.Log;

/**
 * Added by the automatic injector. It only installs the floating test control;
 * the injected native library is loaded lazily by the switch in InjectionOverlay.
 */
public final class OverlayInitProvider extends ContentProvider {
    private static final String TAG = "GGToolOverlay";

    @Override
    public boolean onCreate() {
        Log.i(TAG, "PROVIDER_ON_CREATE pid=" + Process.myPid());
        if (getContext() != null) InjectionOverlay.install(getContext());
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) { return null; }

    @Override
    public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
