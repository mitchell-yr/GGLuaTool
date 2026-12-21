package mituran.gglua.tool;

import java.io.File;
import java.io.IOException;

import mituran.gglua.tool.apktools.FunctionManagerActivity;
import mituran.gglua.tool.apktools.ModifierActivity;
import mituran.gglua.tool.luaTool.LuaFormatterWrapper;

/** Integrations included in the original build. */
public final class AppEdition {
    private AppEdition() {}

    public static final Class<?> MODIFIER = ModifierActivity.class;
    public static final Class<?> FUNCTION_MANAGER = FunctionManagerActivity.class;

    static String formatLua(String source, File cacheDir) throws IOException {
        File temp = File.createTempFile("lua-format-", ".lua", cacheDir);
        try {
            LuaDocument.write(temp, source);
            if (!LuaFormatterWrapper.formatLuaFile(temp.getPath(), "UTF-8", true)) {
                throw new IOException("Lua formatter failed");
            }
            return LuaDocument.read(temp);
        } finally {
            temp.delete();
        }
    }
}
