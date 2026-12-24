package com.ggtool.inject;

/** One generic native loader for all GGtool module libraries in this process. */
final class ModuleRuntime {
    private ModuleRuntime() {}

    static {
        System.loadLibrary("ggtool_runtime");
    }

    static native String invoke(String absoluteLibraryPath, String input);
}
