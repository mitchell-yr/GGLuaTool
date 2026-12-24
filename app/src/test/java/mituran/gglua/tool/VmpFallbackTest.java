package mituran.gglua.tool;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.jse.JsePlatform;

/** The ordinary-build vmp shim is injected only while compiling, never saved. */
public class VmpFallbackTest {
    private static final long GAME = 0x10000000L;
    private static final int DWORD = 4;

    @Test
    public void detectsOnlyRealGlobalVmpReferences() {
        assertTrue(VmpFallback.uses("local h = vmp.searchGroup('1', gg.TYPE_DWORD); return #h"));
        assertTrue(VmpFallback.uses("local function f() return vmp.editAll end; return f"));
        assertTrue(VmpFallback.uses("return vmp['decoyTransactions']"));

        assertFalse(VmpFallback.uses("-- vmp.searchGroup('1')\nreturn 'vmp.editAll'"));
        assertFalse(VmpFallback.uses("local vmp = {}; function vmp.searchGroup() return {} end; return vmp.searchGroup"));
        assertFalse(VmpFallback.uses(
                "local t = {vmp = {editAll = function() end}}; "
                        + "local function f() return t.vmp.editAll end; return f"));
        assertFalse(VmpFallback.uses("local function f(vmp) return vmp.searchGroup end; return f"));
        assertFalse(VmpFallback.uses("return function()"));
    }

    @Test
    public void ordinarySearchFindsGroupHeadsAndEditsOnlyTheirFirstValues() throws Exception {
        Globals g = mock();
        g.load("setRealGGShape(true)").call();
        g.load("setMockRange(0x10000000, 0x10001000, 'rw-p')").call();
        sequence(g, GAME, 1121, 555, 79, 888);
        sequence(g, GAME + 0x400, 1121, 555, 79, 888);
        sequence(g, GAME + 0x800, 1100, 600, 100, 900);

        String source = """
                local hits = vmp.searchGroup("1121;555;0x4f;888", gg.TYPE_DWORD,
                    {bucketBits = 8, maxResults = 100})
                local written = vmp.editAll(hits, 777, gg.TYPE_DWORD, {candidates = 4})
                return #hits, written, hits[1].address, hits[2].address,
                    peek(hits[1].address, gg.TYPE_DWORD), peek(hits[1].address + 4, gg.TYPE_DWORD),
                    peek(hits[2].address, gg.TYPE_DWORD), peek(hits[2].address + 4, gg.TYPE_DWORD)
                """;
        String original = source;
        Varargs result = g.load(VmpFallback.apply(source), "@downgraded").invoke();

        assertEquals("#hits", 2, result.toint(1));
        assertEquals("written", 2, result.toint(2));
        assertEquals(GAME, result.arg(3).toint());
        assertEquals(GAME + 0x400, result.arg(4).toint());
        assertEquals(777, result.toint(5));
        assertEquals(555, result.toint(6));
        assertEquals(777, result.toint(7));
        assertEquals(555, result.toint(8));

        List<String> calls = calls(g);
        assertTrue(calls.contains("searchNumber(1121;555;0x4f;888,4)"));
        assertTrue(calls.stream().anyMatch(s -> s.startsWith("setValues(")));
        assertFalse(calls.stream().anyMatch(s -> s.startsWith("searchNumber(1024~")));
        assertEquals("the caller's string is left untouched", original, source);
        assertFalse(source.startsWith("vmp = (function()"));
    }

    @Test
    public void realGgShapeIsDedupedAndReadOnlyCopiesAreExcluded() throws Exception {
        Globals g = mock();
        g.load("setRealGGShape(true)").call();
        g.load("setMockRange(0x10000000, 0x10001000, 'rw-p')").call();
        g.load("setMockRange(0x20000000, 0x20001000, 'r--p')").call();
        sequence(g, GAME, 1121, 555, 79, 888);
        sequence(g, 0x20000000L, 1121, 555, 79, 888);

        Varargs result = g.load(VmpFallback.apply("""
                local hits = vmp.searchGroup("1121;555;79;888", gg.TYPE_DWORD)
                return #hits, hits[1].address
                """), "@downgraded").invoke();

        assertEquals(1, result.toint(1));
        assertEquals(GAME, result.arg(2).toint());
        assertTrue(calls(g).contains("searchNumber(1121;555;79;888,4)"));
    }

    @Test
    public void decoysAreSafeNoOpsThatPreserveTheRequestedCount() throws Exception {
        Globals g = mock();
        Varargs result = g.load(VmpFallback.apply("""
                local done = vmp.decoyTransactions(2, {type = gg.TYPE_DWORD, tokens = 3})
                return done, type(vmp), vmp.searchGroup ~= nil, vmp.editAll ~= nil
                """), "@downgraded").invoke();

        assertEquals(2, result.toint(1));
        assertEquals("table", result.arg(2).tojstring());
        assertTrue(result.toboolean(3));
        assertTrue(result.toboolean(4));
        assertTrue("the fallback must not run anti-log decoy transactions", calls(g).isEmpty());
    }

    @Test
    public void preludeDoesNotShiftTheAuthorsLineNumbers() throws Exception {
        Globals g = mock();
        LuaError error = assertThrows(LuaError.class, () -> g.load(VmpFallback.apply("""
                local x = 1
                local y = 2
                error("line-three")
                """), "@downgraded").invoke());
        assertTrue(error.getMessage(), error.getMessage().contains("@downgraded:3 "));
    }

    @Test
    public void unsupportedInputsFailClosedLikeTheVmApi() throws Exception {
        Globals g = mock();
        Varargs result = g.load(VmpFallback.apply("""
                return pcall(vmp.searchGroup, "1.07f;2", gg.TYPE_DWORD)
                """), "@downgraded").invoke();
        assertFalse(result.toboolean(1));
        assertTrue(result.arg(2).tojstring(), result.arg(2).tojstring().contains("vmp: unsupported group token"));
        assertTrue(calls(g).isEmpty());

        Varargs type = g.load(VmpFallback.apply("""
                return pcall(vmp.searchGroup, "1;2", gg.TYPE_FLOAT)
                """), "@downgraded").invoke();
        assertFalse(type.toboolean(1));
        assertTrue(type.arg(2).tojstring().contains("vmp: unsupported numeric type"));
    }

    private static Globals mock() throws IOException {
        Globals g = JsePlatform.standardGlobals();
        String text;
        try (var in = VmpFallbackTest.class.getResourceAsStream("/gg_local_vm_hardening_mock.lua")) {
            assertNotNull(in);
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        g.load(text, "@mock").call();
        return g;
    }

    private static void poke(Globals g, long address, int value) {
        g.get("poke").invoke(LuaValue.valueOf(address), LuaValue.valueOf(DWORD), LuaValue.valueOf(value));
    }

    private static void sequence(Globals g, long base, int... values) {
        for (int i = 0; i < values.length; i++) poke(g, base + 4L * i, values[i]);
    }

    private static List<String> calls(Globals g) {
        LuaValue values = g.get("calls");
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= values.length(); i++) out.add(values.get(i).tojstring());
        return out;
    }
}
