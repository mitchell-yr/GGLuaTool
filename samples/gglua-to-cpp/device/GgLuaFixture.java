package mituran.gglua.tool.cppstudio;

/** Test-only native memory fixture. Loaded only by the signed device test APK. */
public final class GgLuaFixture {
    static {
        System.loadLibrary("gglua_fixture");
    }

    private GgLuaFixture() {}

    public static native void reset();
    public static native String snapshot();
    public static native String regionInfo();
    public static native String readCheck();
    public static native String probe();
    public static native void release();
}
