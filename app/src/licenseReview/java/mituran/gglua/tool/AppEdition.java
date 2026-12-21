package mituran.gglua.tool;

import java.io.File;

import mituran.gglua.tool.luaTool.LuaIndent;

/** No references to the optional APK tools or the third-party formatter. */
public final class AppEdition {
    private AppEdition() {}

    public static final Class<?> MODIFIER = null;
    public static final Class<?> FUNCTION_MANAGER = null;

    static String formatLua(String source, File cacheDir) {
        return LuaIndent.format(source);
    }
}
