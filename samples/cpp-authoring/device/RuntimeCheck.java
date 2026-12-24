package com.ggtool.inject;

/** Test-only bridge in the runtime's package, keeping ModuleRuntime itself unchanged. */
public final class RuntimeCheck {
    private RuntimeCheck() {}
    public static String invoke(String path, String input) {
        return ModuleRuntime.invoke(path, input);
    }
}
