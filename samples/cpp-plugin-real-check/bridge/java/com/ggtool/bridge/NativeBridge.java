package com.ggtool.bridge;

import android.util.Log;

/** Small fixed Java bridge used only to prove the injected JNI call chain. */
public final class NativeBridge {
    private static final String TAG = "GGToolBridge";

    static {
        System.loadLibrary("ggplugin");
        Log.i(TAG, "System.loadLibrary(ggplugin) returned");
    }

    private NativeBridge() {}

    public static native String run(String input);
}
