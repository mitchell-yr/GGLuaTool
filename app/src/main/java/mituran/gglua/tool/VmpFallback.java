package mituran.gglua.tool;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.luaj.vm2.Lua;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Prototype;
import org.luaj.vm2.compiler.LuaC;

/**
 * Compile-time downgrade for scripts that use the local-VM-only vmp table.
 * The fallback is prepended to the in-memory compilation input only. It is
 * never written back to the user's source document or project module files.
 */
final class VmpFallback {
    private static final String PRELUDE = loadPrelude();

    private VmpFallback() {}

    /** Reads the same bundled input as an ordinary export, including modules. */
    static boolean uses(java.io.File project, String mainSource) throws IOException {
        return uses(LuaModules.bundle(project, mainSource));
    }

    /**
     * Uses the Lua compiler's own scope resolution instead of searching text:
     * comments, strings and local tables named vmp are not false positives.
     */
    static boolean uses(String source) {
        try {
            return scans(LuaC.ggInstance.compile(
                    new java.io.ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)), "@vmp-check"));
        } catch (Exception | StackOverflowError failure) {
            // The real compile stage reports syntax errors. Do not show a vmp
            // prompt for a source that cannot be compiled.
            return false;
        }
    }

    /** Adds the ordinary-GG implementation in front of this compilation input. */
    static String apply(String source) {
        return source.startsWith("\uFEFF") ? "\uFEFF" + PRELUDE + source.substring(1) : PRELUDE + source;
    }

    private static boolean scans(Prototype prototype) {
        for (int pc = 0; pc < prototype.code.length; pc++) {
            int instruction = prototype.code[pc];
            if ((instruction & 0x3f) == Lua.OP_GETTABUP) {
                int upvalue = (instruction >>> 23) & 0x1ff;
                if (isEnvironment(prototype, upvalue) && "vmp".equals(constantName(prototype, instruction))) {
                    return true;
                }
            }
        }
        for (Prototype child : prototype.p) {
            if (scans(child)) return true;
        }
        return false;
    }

    private static boolean isEnvironment(Prototype prototype, int index) {
        return index >= 0 && index < prototype.upvalues.length
                && prototype.upvalues[index].name != null
                && "_ENV".equals(prototype.upvalues[index].name.tojstring());
    }

    private static String constantName(Prototype prototype, int instruction) {
        int operand = (instruction >>> 14) & 0x1ff;
        int index = operand & 0xff;
        if ((operand & 0x100) == 0 || index >= prototype.k.length) return null;
        LuaValue value = prototype.k[index];
        return value != null && value.isstring() ? value.tojstring() : null;
    }

    private static String loadPrelude() {
        try (InputStream in = VmpFallback.class.getResourceAsStream(
                "/mituran/gglua/tool/vmp_fallback.lua")) {
            if (in == null) throw new IOException("缺少 vmp 普通降级运行时");
            // Keep original line numbers intact. The resource therefore uses
            // only block comments and no multi-line string literals.
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int read; (read = in.read(buffer)) != -1; ) bytes.write(buffer, 0, read);
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8)
                    .replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ') + " ";
        } catch (IOException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }
}
