package com.ggtool.bridge;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.util.Log;

/**
 * PoC startup entry. Adding this provider to the target manifest causes the
 * framework to instantiate it before the first activity; no original dex
 * instruction needs to be patched.
 */
public final class BridgeInitProvider extends ContentProvider {
    private static final String TAG = "GGToolBridge";

    @Override
    public boolean onCreate() {
        Log.i(TAG, "provider.onCreate pid=" + android.os.Process.myPid());
        try {
            String result = NativeBridge.run("provider-init");
            Log.i(TAG, "provider.call returned=" + result);
        } catch (Throwable failure) {
            Log.e(TAG, "provider.call failed", failure);
        }
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
