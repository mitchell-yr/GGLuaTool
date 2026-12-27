package com.ggtool.inject;

/** Test-only bridge in the runtime's package, leaving ModuleRuntime unchanged. */
public final class RuntimeCheck {
    private RuntimeCheck() {}

    public static String invoke(String path, String input) {
        return ModuleRuntime.invoke(path, input);
    }
}
