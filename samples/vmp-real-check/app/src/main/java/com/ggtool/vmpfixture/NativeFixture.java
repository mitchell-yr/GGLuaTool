package com.ggtool.vmpfixture;

/**
 * Reads the native fixture without caching its values in the Java heap.
 *
 * Indexes 0..5 are the target sequence; 6..11 are a same-bucket, non-matching
 * sequence. Keeping both in .data of the loaded library gives them stable
 * addresses while the activity (or a broadcast) is running.
 */
public final class NativeFixture {
    public static final String TAG = "VmpFixture";
    public static final int COUNT = 6;
    public static final int AFTER_VALUE = 12648430; // 0x00C0FFEE

    static {
        System.loadLibrary("vmpfixture");
    }

    private NativeFixture() {
    }

    public static native int read(int index);

    public static native void reset();

    public static native long targetAddress();

    public static native long shadowAddress();

    public static String snapshot() {
        StringBuilder out = new StringBuilder("target=");
        for (int i = 0; i < COUNT; i++) {
            if (i > 0) out.append(',');
            out.append(Integer.toUnsignedString(read(i)));
        }
        out.append(" shadow=");
        for (int i = 0; i < COUNT; i++) {
            if (i > 0) out.append(',');
            out.append(Integer.toUnsignedString(read(COUNT + i)));
        }
        return out.toString();
    }
}
