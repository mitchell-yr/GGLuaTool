package com.ggtool.vmpfixture;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Explicit test hook: DUMP logs state, RESET restores both native arrays. */
public final class FixtureReceiver extends BroadcastReceiver {
    public static final String ACTION_RESET = "com.ggtool.vmpfixture.RESET";
    public static final String ACTION_DUMP = "com.ggtool.vmpfixture.DUMP";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_RESET.equals(action)) {
            NativeFixture.reset();
            Log.i(NativeFixture.TAG, "RESET " + NativeFixture.snapshot());
        } else if (ACTION_DUMP.equals(action)) {
            Log.i(NativeFixture.TAG, "DUMP " + NativeFixture.snapshot());
        }
    }
}
