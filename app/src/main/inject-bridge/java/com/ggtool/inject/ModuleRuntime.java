package com.ggtool.inject;

/** One generic native loader for all GGtool module libraries in this process. */
final class ModuleRuntime {
    private ModuleRuntime() {}

    static {
        System.loadLibrary("ggtool_runtime");
    }

    static native String invoke(String absoluteLibraryPath, String input);

    /** Cancel and discard host-search handles when the user stops the overlay session. */
    static native void revokeHostSearch();

    /** Final runtime search teardown; process exit otherwise reclaims it with the process. */
    static native void shutdownHostSearch();
}
