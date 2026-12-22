package mituran.gglua.tool;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.jse.JsePlatform;

/** Semantic tests for opt-in vmp.* helpers against a small GG-shaped mock. */
public class LocalVmHardeningTest {
    private static final long GAME = 0x10000000L;
    private static final long ARENA = 0x50000000L;
    private static final int DWORD = 4;

    private static Globals globals() throws Exception {
        Globals g = JsePlatform.standardGlobals();
        String mock;
        try (var in = LocalVmHardeningTest.class.getResourceAsStream("/gg_local_vm_hardening_mock.lua")) {
            assertNotNull(in);
            mock = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        g.load(mock, "@mock").call();
        return g;
    }

    private static void poke(Globals g, long address, int flags, long value) {
        g.get("poke").invoke(LuaValue.valueOf(address), LuaValue.valueOf(flags), LuaValue.valueOf(value));
    }

    private static long peek(Globals g, long address) {
        return g.get("peek").invoke(LuaValue.valueOf(address), LuaValue.valueOf(DWORD)).arg1().toint();
    }

    private static long peekUnsigned(Globals g, long address) {
        return (long) g.get("peek").invoke(LuaValue.valueOf(address), LuaValue.valueOf(DWORD)).arg1().todouble();
    }

    private static void sequence(Globals g, long base, int... values) {
        for (int i = 0; i < values.length; i++) poke(g, base + 4L * i, DWORD, values[i]);
    }

    private static Varargs run(Globals g, String source) throws Exception {
        byte[] bytes = LocalLuaVm.compile(source, Map.of());
        return g.load(new ByteArrayInputStream(bytes), "@protected", "b", g).invoke();
    }

    private static List<String> calls(Globals g) {
        LuaValue calls = g.get("calls");
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= calls.length(); i++) out.add(calls.get(i).tojstring());
        return out;
    }

    private static long count(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).count();
    }

    @Test
    public void coarseGroupSearchLogsOnlyRangesAndFiltersInsideVm() throws Exception {
        Globals g = globals();
        sequence(g, GAME, 1121, 555, 0x4f, 888);             // real match
        sequence(g, GAME + 0x100, 1100, 600, 100, 900);      // same coarse buckets, wrong values
        sequence(g, GAME + 0x200, 1121, 555, 0x4f, 888);     // second real match
        String source = """
                local hits = vmp.searchGroup("1121;555;0x4f;888", gg.TYPE_DWORD,
                    {bucketBits = 8, maxResults = 100})
                return #hits, hits[1].address, hits[2].address
                """;
        Varargs result = run(g, source);
        assertEquals(2, result.toint(1));
        assertEquals(GAME, result.arg(2).toint());
        assertEquals(GAME + 0x200, result.arg(3).toint());
        List<String> lines = calls(g);
        String coarse = lines.stream().filter(s -> s.startsWith("searchNumber(")).findFirst().orElseThrow();
        assertEquals("searchNumber(1024~1279;512~767;0~255;768~1023,4)", coarse);
        assertFalse(lines.stream().anyMatch(s -> s.contains("1121;555")));
        assertFalse(lines.stream().anyMatch(s -> s.contains("0x4f;888")));
        assertTrue(count(lines, "getValues(") > 0);
    }

    @Test
    public void coarseSearchFailsClosedInsteadOfDroppingCandidates() throws Exception {
        Globals g = globals();
        sequence(g, GAME, 1121, 555, 0x4f, 888);
        sequence(g, GAME + 0x100, 1100, 600, 100, 900);
        String source = """
                return #vmp.searchGroup("1121;555;0x4f;888", gg.TYPE_DWORD,
                    {bucketBits = 8, maxResults = 2})
                """;
        LuaError error = assertThrows(LuaError.class, () -> run(g, source));
        assertTrue(error.getMessage(), error.getMessage().contains("coarse candidates reached maxResults"));
        assertFalse(calls(g).stream().anyMatch(s -> s.startsWith("setValues(") || s.startsWith("copyMemory(")));
    }

    @Test
    public void editAllUsesOnlyPrivateHitsAndValueFreeCopyMemoryOnTargets() throws Exception {
        Globals g = globals();
        long hit1 = GAME, hit2 = GAME + 0x200, decoy = GAME + 0x100;
        sequence(g, hit1, 1121, 555, 0x4f, 888);
        sequence(g, decoy, 1100, 600, 100, 900);
        sequence(g, hit2, 1121, 555, 0x4f, 888);
        poke(g, decoy, DWORD, 424242);
        String source = """
                local hits = vmp.searchGroup("1121;555;0x4f;888", gg.TYPE_DWORD,
                    {bucketBits = 8, maxResults = 100})
                local written = vmp.editAll(hits, 777, gg.TYPE_DWORD, {candidates = 4})
                return #hits, written
                """;
        Varargs result = run(g, source);
        assertEquals(2, result.toint(1));
        assertEquals(2, result.toint(2));
        assertEquals(777, peek(g, hit1));
        assertEquals(777, peek(g, hit2));
        assertEquals(424242, peek(g, decoy));
        List<String> lines = calls(g);
        assertEquals(2, count(lines, "copyMemory("));
        assertEquals(0, count(lines, "editAll("));
        List<String> copies = lines.stream().filter(s -> s.startsWith("copyMemory(")).toList();
        assertEquals(2, copies.size());
        Matcher copy = Pattern.compile("^copyMemory\\((\\d+),(\\d+),4\\)$").matcher("");
        boolean hit1Seen = false, hit2Seen = false;
        for (String line : copies) {
            assertTrue(line, copy.reset(line).matches());
            long copySource = Long.parseLong(copy.group(1));
            long destination = Long.parseLong(copy.group(2));
            assertTrue("copy source must be in arena", copySource >= ARENA && copySource < ARENA + 0x1000);
            assertTrue(destination == hit1 || destination == hit2);
            hit1Seen |= destination == hit1;
            hit2Seen |= destination == hit2;
        }
        assertTrue(hit1Seen && hit2Seen);
        Matcher writes = Pattern.compile("^setValues\\((\\d+):").matcher(
                lines.stream().filter(s -> s.startsWith("setValues(")).findFirst().orElseThrow());
        assertTrue(writes.find());
        long firstStagedAddress = Long.parseLong(writes.group(1));
        assertTrue(firstStagedAddress >= ARENA);
        assertFalse(lines.stream().anyMatch(s -> s.contains("=" + 777)));
    }

    @Test
    public void decoyTransactionsReallyEditOnlyArenaAndNeverTheGame() throws Exception {
        Globals g = globals();
        sequence(g, GAME, 1121, 555, 0x4f, 888);
        String source = """
                local done = vmp.decoyTransactions(3, {type = gg.TYPE_DWORD, tokens = 3})
                return done
                """;
        assertEquals(3, run(g, source).toint(1));
        assertEquals(1121, peek(g, GAME));
        assertEquals(555, peek(g, GAME + 4));
        assertEquals(0x4f, peek(g, GAME + 8));
        assertEquals(888, peek(g, GAME + 12));
        List<String> lines = calls(g);
        assertEquals(3, count(lines, "editAll("));
        assertEquals(1, count(lines, "allocatePage("));
        List<String> searches = lines.stream().filter(s -> s.startsWith("searchNumber(")).toList();
        assertEquals(3, searches.size());
        assertTrue(searches.stream().noneMatch(s -> s.contains("1121;555")));
    }

    @Test
    public void decoyTransactionsDoNotDestroyPrivateSearchResultsBeforeCopyWrite() throws Exception {
        Globals g = globals();
        long hit = GAME, guard = GAME + 0x100;
        sequence(g, hit, 1121, 555, 0x4f, 888);
        sequence(g, guard, 1100, 600, 100, 900);
        String source = """
                local hits = vmp.searchGroup("1121;555;0x4f;888", gg.TYPE_DWORD,
                    {bucketBits = 8, maxResults = 100})
                local decoys = vmp.decoyTransactions(2, {type = gg.TYPE_DWORD, tokens = 3})
                local written = vmp.editAll(hits, 999, gg.TYPE_DWORD, {candidates = 3})
                return #hits, decoys, written
                """;
        Varargs result = run(g, source);
        assertEquals(1, result.toint(1));
        assertEquals(2, result.toint(2));
        assertEquals(1, result.toint(3));
        assertEquals(999, peek(g, hit));
        assertEquals(1100, peek(g, guard));
        List<String> lines = calls(g);
        assertEquals(2, count(lines, "editAll("));
        assertEquals(1, count(lines, "copyMemory("));
    }

    @Test
    public void privateRngDoesNotAdvanceTheGuestRandomSequence() throws Exception {
        String baseline = """
                math.randomseed(424242)
                local a = math.random()
                local b = math.random()
                return a, b
                """;
        String withVmp = """
                math.randomseed(424242)
                local a = math.random()
                local hits = vmp.searchGroup("1121;555;0x4f;888", gg.TYPE_DWORD,
                    {bucketBits = 8, maxResults = 100})
                vmp.decoyTransactions(2, {type = gg.TYPE_DWORD, tokens = 3})
                vmp.editAll(hits, 321, gg.TYPE_DWORD, {candidates = 4})
                local b = math.random()
                return a, b
                """;
        Varargs plain = run(globals(), baseline);
        Globals g = globals();
        sequence(g, GAME, 1121, 555, 0x4f, 888);
        Varargs mixed = run(g, withVmp);
        assertTrue(plain.arg(1).raweq(mixed.arg(1)));
        assertTrue(plain.arg(2).raweq(mixed.arg(2)));
    }

    @Test
    public void realGgScalarResultRecordsAndReadOnlyFileCopiesAreHandled() throws Exception {
        Globals g = globals();
        long ro = 0x20000000L, rx = 0x21000000L, rw = GAME, guard = GAME + 0x100;
        g.get("setMockRange").invoke(LuaValue.valueOf(ro), LuaValue.valueOf(ro + 0x1000), LuaValue.valueOf("r--p"));
        g.get("setMockRange").invoke(LuaValue.valueOf(rx), LuaValue.valueOf(rx + 0x1000), LuaValue.valueOf("r-xp"));
        g.get("setMockRange").invoke(LuaValue.valueOf(rw), LuaValue.valueOf(rw + 0x1000), LuaValue.valueOf("rw-p"));
        sequence(g, ro, 1121, 555, 0x4f, 888);
        sequence(g, rx, 1121, 555, 0x4f, 888);
        sequence(g, rw, 1121, 555, 0x4f, 888);
        sequence(g, guard, 1100, 600, 100, 900);
        g.get("setRealGGShape").invoke(LuaValue.TRUE);
        String source = """
                local hits = vmp.searchGroup("1121;555;0x4f;888", gg.TYPE_DWORD,
                    {bucketBits = 8, maxResults = 1000})
                local written = vmp.editAll(hits, 777, gg.TYPE_DWORD, {candidates = 1})
                return #hits, written, hits[1].address
                """;
        Varargs result = run(g, source);
        assertEquals(1, result.toint(1));
        assertEquals(1, result.toint(2));
        assertEquals(rw, result.arg(3).tolong());
        assertEquals(777, peek(g, rw));
        assertEquals(1121, peek(g, ro));
        assertEquals(1121, peek(g, rx));
        assertEquals(1100, peek(g, guard));
        List<String> lines = calls(g);
        assertEquals("searchNumber(1024~1279;512~767;0~255;768~1023,4)",
                lines.stream().filter(s -> s.startsWith("searchNumber(")).findFirst().orElseThrow());
        assertEquals(1, count(lines, "copyMemory("));
        assertEquals(0, count(lines, "editAll("));
    }

    @Test
    public void realGgScalarResultRecordsWorkForDecoysAndUsePlainIntegers() throws Exception {
        Globals g = globals();
        sequence(g, GAME, 1121, 555, 0x4f, 888);
        g.get("setRealGGShape").invoke(LuaValue.TRUE);
        String source = """
                local hits = vmp.searchGroup("1121;555;0x4f;888", gg.TYPE_DWORD,
                    {bucketBits = 8, maxResults = 1000})
                local done = vmp.decoyTransactions(2, {type = gg.TYPE_DWORD, tokens = 3})
                return #hits, done
                """;
        Varargs result = run(g, source);
        assertEquals(1, result.toint(1));
        assertEquals(2, result.toint(2));
        assertEquals(1121, peek(g, GAME));
        assertEquals(555, peek(g, GAME + 4));
        assertEquals(0x4f, peek(g, GAME + 8));
        assertEquals(888, peek(g, GAME + 12));
        List<String> lines = calls(g);
        List<String> searches = lines.stream().filter(s -> s.startsWith("searchNumber(")).toList();
        assertEquals(3, searches.size());
        for (String fake : searches.subList(1, 3)) {
            assertFalse("private RNG must not collapse to a zero-like decoy: " + fake,
                    fake.matches("^searchNumber\\((1;)+1,4\\)$"));
        }
        assertEquals(2, count(lines, "editAll("));
        for (String line : lines) {
            if (line.startsWith("searchNumber(") || line.startsWith("editAll(")) {
                assertTrue("real GG requires plain integer arguments: " + line,
                        line.matches("^(searchNumber|editAll)\\([0-9;~,]+\\)$"));
            }
        }
    }

    @Test
    public void unsignedDwordBoundariesFormatAsPlainIntegersOnEveryHost() throws Exception {
        Globals g = globals();
        poke(g, GAME, DWORD, 4294967295L);
        poke(g, GAME + 4, DWORD, 4294967294L);
        String source = """
                local hits = vmp.searchGroup("4294967295;4294967294", gg.TYPE_DWORD,
                    {bucketBits = 8, maxResults = 100})
                local written = vmp.editAll(hits, 4000000000, gg.TYPE_DWORD, {candidates = 1})
                return #hits, written
                """;
        Varargs result = run(g, source);
        assertEquals(1, result.toint(1));
        assertEquals(1, result.toint(2));
        assertEquals(4000000000L, peekUnsigned(g, GAME));
        assertEquals(4294967294L, peekUnsigned(g, GAME + 4));
        assertEquals("searchNumber(4294967040~4294967295;4294967040~4294967295,4)",
                calls(g).stream().filter(s -> s.startsWith("searchNumber(")).findFirst().orElseThrow());
    }
}
