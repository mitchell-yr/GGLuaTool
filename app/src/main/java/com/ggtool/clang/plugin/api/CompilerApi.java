package com.ggtool.clang.plugin.api;

/** Shared protocol and resource limits. */
public final class CompilerApi {
    private CompilerApi() {}

    public static final int PROTOCOL_VERSION = 2;
    public static final String INPUT = "zip-project-v1";
    public static final String WRAPPER = "ggplugin-jni-v1";
    public static final int MAX_ZIP_BYTES = 8 * 1024 * 1024;
    public static final int MAX_EXPANDED_BYTES = 32 * 1024 * 1024;
    public static final int MAX_ENTRIES = 128;
    public static final int MAX_UNITS = 32;
    public static final int MAX_OUTPUT_BYTES = 32 * 1024 * 1024;
    public static final String PLUGIN_PACKAGE = "com.ggtool.clang.plugin";
    public static final String ACTION_COMPILE = "com.ggtool.clang.plugin.action.COMPILE";
    public static final String PERMISSION_COMPILE = "com.ggtool.clang.plugin.permission.COMPILE";
    public static final String EXPECTED_TOOLCHAIN = "clang 21.1.8 / lld 21.1.8 / NDK r27";
    public static final String TARGET_TRIPLE = "aarch64-linux-android29";

    public static final int MAX_SOURCE_BYTES = 4 * 1024 * 1024;
    public static final int MIN_TIMEOUT_MS = 50;
    public static final int MAX_TIMEOUT_MS = 600_000;

    public static final int STAGE_QUEUED = 0;
    public static final int STAGE_PREPARING = 1;
    public static final int STAGE_COMPILING = 2;
    public static final int STAGE_LINKING = 3;
    public static final int STAGE_COPYING = 4;
    public static final int STAGE_COMPLETE = 5;

    public static final int STATUS_OK = 0;
    public static final int STATUS_INVALID_ARGUMENT = 1;
    public static final int STATUS_BUSY = 2;
    public static final int STATUS_TOOLCHAIN_ERROR = 3;
    public static final int STATUS_COMPILE_FAILED = 4;
    public static final int STATUS_LINK_FAILED = 5;
    public static final int STATUS_TIMEOUT = 6;
    public static final int STATUS_CANCELLED = 7;
    public static final int STATUS_IO_ERROR = 8;
    public static final int STATUS_OUTPUT_INVALID = 9;
    public static final int STATUS_INTERNAL_ERROR = 10;

    public static String statusName(int status) {
        switch (status) {
            case STATUS_OK: return "OK";
            case STATUS_INVALID_ARGUMENT: return "INVALID_ARGUMENT";
            case STATUS_BUSY: return "BUSY";
            case STATUS_TOOLCHAIN_ERROR: return "TOOLCHAIN_ERROR";
            case STATUS_COMPILE_FAILED: return "COMPILE_FAILED";
            case STATUS_LINK_FAILED: return "LINK_FAILED";
            case STATUS_TIMEOUT: return "TIMEOUT";
            case STATUS_CANCELLED: return "CANCELLED";
            case STATUS_IO_ERROR: return "IO_ERROR";
            case STATUS_OUTPUT_INVALID: return "OUTPUT_INVALID";
            case STATUS_INTERNAL_ERROR: return "INTERNAL_ERROR";
            default: return "UNKNOWN(" + status + ")";
        }
    }

    public static String stageName(int stage) {
        switch (stage) {
            case STAGE_QUEUED: return "QUEUED";
            case STAGE_PREPARING: return "PREPARING";
            case STAGE_COMPILING: return "COMPILING";
            case STAGE_LINKING: return "LINKING";
            case STAGE_COPYING: return "COPYING";
            case STAGE_COMPLETE: return "COMPLETE";
            default: return "UNKNOWN(" + stage + ")";
        }
    }
}
