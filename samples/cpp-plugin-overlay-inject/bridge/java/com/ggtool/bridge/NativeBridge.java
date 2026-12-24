package com.ggtool.bridge;

import android.util.Log;

/**
 * Runtime bridge for the injected JNI library. This class is loaded only when
 * the floating switch first turns on; the provider never calls run() itself.
 */
public final class NativeBridge {
    private static final String TAG = "GGToolOverlay";

    static {
        Log.i(TAG, "LIBRARY_LOAD_BEGIN ggplugin");
        System.loadLibrary("ggplugin");
        Log.i(TAG, "LIBRARY_LOAD_OK ggplugin");
    }

    private NativeBridge() {}

    public static native String run(String input);
}
