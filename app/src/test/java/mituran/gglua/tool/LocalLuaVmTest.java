package mituran.gglua.tool;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import org.luaj.vm2.*;
import org.luaj.vm2.compiler.DumpState;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipFile;

import static org.junit.Assert.*;

public class LocalLuaVmTest {
    @Rule public TemporaryFolder work = new TemporaryFolder();

    // The 73 callable entries registered on GameGuardian 101.1's gg table.
    private static final List<String> GG_CALLABLES = List.of(
            "addListItems", "alert", "allocatePage", "bytes", "choice", "clearList",
            "clearResults", "copyMemory", "copyText", "disasm", "dumpMemory", "editAll",
            "getActiveTab", "getFile", "getLine", "getListItems", "getLocale", "getRanges",
            "getRangesList", "getResultCount", "getResults", "getResultsCount", "getSelectedElements", "getSelectedListItems",
            "getSelectedPackage", "getSelectedResults", "getSpeed", "getTargetInfo", "getTargetPackage", "getValues",
            "getValuesRange", "gotoAddress", "hideUiButton", "internal1", "internal2", "internal3",
            "isClickedUiButton", "isPackageInstalled", "isProcessPaused", "isVisible", "loadList", "loadResults",
            "makeRequest", "multiChoice", "numberFromLocale", "numberToLocale", "processKill", "processPause",
            "processResume", "processToggle", "prompt", "refineAddress", "refineNumber", "removeListItems",
            "removeResults", "require", "saveList", "saveVariable", "searchAddress", "searchFuzzy",
            "searchNumber", "searchPointer", "setRanges", "setSpeed", "setValues", "setVisible",
            "showUiButton", "skipRestoreState", "sleep", "startFuzzy", "timeJump", "toast",
            "unrandomizer");

    private static byte[] compile(String source) throws Exception {
        return LocalLuaVm.compile(source, Map.of());
    }

    private static Globals globals() {
        Globals g = JsePlatform.standardGlobals();
        LuaC.installGG(g);
        g.set("assert2", g.get("assert"));
        g.load("""
                calls = {}
                gg = {VERSION="101.1", toast=function(s) table.insert(calls, s) end,
                      alert=function(s) table.insert(calls, s) return 1 end,
                      choice=function(t, i, s) table.insert(calls, t[i] .. s) return i end}
                """).call();
        return g;
    }

    private static Varargs run(Globals g, byte[] bytes, Varargs args) {
        return g.load(new ByteArrayInputStream(bytes), "@protected", "b", g).invoke(args);
    }

    private static Varargs compare(String source, LuaValue... args) throws Exception {
        return compareWith(LocalLuaVmTest::globals, source, args);
    }

    private static Varargs compareWith(java.util.function.Supplier<Globals> factory,
                                       String source, LuaValue... args) throws Exception {
        Globals original = factory.get(), host = factory.get();
        Varargs input = LuaValue.varargsOf(args);
        Varargs expected = original.load(source, "reference").invoke(input);
        Varargs actual = run(host, compile(source), input);
        assertEquals(expected.narg(), actual.narg());
        for (int i = 1; i <= expected.narg(); i++) {
            LuaValue a = expected.arg(i), b = actual.arg(i);
            assertEquals("return " + i, a.type(), b.type());
            assertTrue("return " + i + " expected " + a + ", got " + b, a.raweq(b));
        }
        assertEquals(original.get("calls").length(), host.get("calls").length());
        for (int i = 1; i <= original.get("calls").length(); i++)
            assertEquals(original.get("calls").get(i), host.get("calls").get(i));
        return actual;
    }

    private static List<String> ggInventory() throws Exception {
        List<String> names = new ArrayList<>();
        try (InputStream in = LocalLuaVmTest.class.getResourceAsStream("/gg_101_1_gg_members.txt")) {
            assertNotNull("GG 101.1 member inventory", in);
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (!line.isBlank() && !line.startsWith("#")) names.add(line.trim());
            }
        }
        return names;
    }

    /** Parses the real-device GG 101.1 environment inventory stored as a test fixture. */
    private static Map<String, Map<String, String>> luaEnvironmentInventory() throws Exception {
        Map<String, Map<String, String>> groups = new LinkedHashMap<>();
        try (InputStream in = LocalLuaVmTest.class.getResourceAsStream("/gg_101_1_lua_env.txt")) {
            assertNotNull("GG Lua environment inventory", in);
            String current = null;
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (line.isBlank()) continue;
                if ("GLOBALS".equals(line)) {
                    current = "GLOBALS";
                    groups.put(current, new LinkedHashMap<>());
                    continue;
                }
                if (line.startsWith("[") && line.contains("]")) {
                    current = line.substring(1, line.indexOf(']'));
                    groups.computeIfAbsent(current, key -> new LinkedHashMap<>());
                    continue;
                }
                if (current == null) continue;
                for (String item : line.split(",")) {
                    String[] pair = item.trim().split(":", 2);
                    if (pair.length == 2) groups.get(current).put(pair[0], pair[1]);
                }
            }
        }
        return groups;
    }

    /** Adds typed stand-ins only for members that the desktop JSE preset lacks. */
    private static Globals inventoryGlobals() {
        Globals g = globals();
        LuaValue function = g.get("type");
        LuaTable math = g.get("math").checktable();
        if (math.get("maxinteger").isnil()) math.set("maxinteger", LuaValue.valueOf(Long.MAX_VALUE));
        if (math.get("mininteger").isnil()) math.set("mininteger", LuaValue.valueOf(Long.MIN_VALUE));
        for (String name : List.of("tointeger", "type", "ult"))
            if (math.get(name).isnil()) math.set(name, function);
        LuaTable string = g.get("string").checktable();
        for (String name : List.of("pack", "packsize", "unpack"))
            if (string.get(name).isnil()) string.set(name, function);
        LuaTable table = g.get("table").checktable();
        if (table.get("move").isnil()) table.set("move", function);
        LuaTable utf8 = new LuaTable();
        for (String name : List.of("char", "codepoint", "codes", "len", "offset")) utf8.set(name, function);
        utf8.set("charpattern", LuaValue.valueOf("[\\0-\\x7F\\xC2-\\xF4][\\x80-\\xBF]*"));
        g.set("utf8", utf8);
        LuaTable debug = new LuaTable();
        for (String name : List.of("debug", "gethook", "getinfo", "getlocal", "getmetatable", "getregistry",
                "getupvalue", "getuservalue", "sethook", "setlocal", "setmetatable", "setupvalue",
                "setuservalue", "traceback", "upvalueid", "upvaluejoin")) debug.set(name, function);
        g.set("debug", debug);
        LuaTable io = g.get("io").checktable();
        for (String name : List.of("stdout", "stderr"))
            if (io.get(name).isnil()) io.set(name, io.get("tmpfile").call());
        LuaTable pkg = g.get("package").checktable();
        if (pkg.get("config").isnil()) pkg.set("config", LuaValue.valueOf("/\\n;\\n?\\n!\\n-\\n"));
        return g;
    }

    private static String luaQuote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** Every global and member the official GG 101.1 engine exposes must resolve through the VM. */
    @Test public void fullGgLuaEnvironmentMatchesRealDeviceInventory() throws Exception {
        Map<String, Map<String, String>> groups = luaEnvironmentInventory();
        assertEquals(36, groups.get("GLOBALS").size());
        assertEquals(17, groups.get("string").size());
        assertEquals(7, groups.get("table").size());
        assertEquals(34, groups.get("math").size());
        assertEquals(13, groups.get("io").size());
        assertEquals(11, groups.get("os").size());
        assertEquals(16, groups.get("debug").size());
        assertEquals(12, groups.get("bit32").size());
        assertEquals(6, groups.get("utf8").size());
        assertEquals(7, groups.get("package").size());
        StringBuilder source = new StringBuilder("local t = {}\n");
        Map<String, String> wanted = new LinkedHashMap<>();
        // utf8 is present in official GG's Android LuaJ but absent from the desktop JSE test
        // classes, so its live behavior is verified by the real-device probe.
        for (String group : List.of("GLOBALS", "string", "table", "math", "io", "os", "debug", "bit32", "package")) {
            String prefix = "GLOBALS".equals(group) ? "" : group + ".";
            for (Map.Entry<String, String> member : groups.get(group).entrySet()) {
                String key = group + ":" + member.getKey();
                source.append("t[").append(luaQuote(key)).append("] = type(")
                        .append(prefix).append(member.getKey()).append(")\n");
                wanted.put(key, member.getValue());
            }
        }
        source.append("return t");
        Globals g = inventoryGlobals();
        LuaTable actual = run(g, compile(source.toString()), LuaValue.NONE).checktable(1);
        List<String> mismatches = new ArrayList<>();
        for (Map.Entry<String, String> expected : wanted.entrySet()) {
            LuaValue value = actual.get(expected.getKey());
            if (value.isnil() || !expected.getValue().equals(value.tojstring())) {
                mismatches.add(expected.getKey() + " expected " + expected.getValue() + " got " + value);
            }
        }
        assertEquals("GG environment member types: " + mismatches, 0, mismatches.size());
    }

    @Test public void fullStandardLibrariesWorkAsFirstClassValues() throws Exception {
        String script = """
                local out = {}
                local function add(k, v) out[#out + 1] = k .. "=" .. tostring(v) end
                local S = _G.string
                local f = S.upper
                add("lib-first-class", f("abc") .. "|" .. tostring(S == _G.string))
                local keys = {}
                for k in pairs(string) do keys[#keys + 1] = k end
                table.sort(keys)
                add("string-keys", table.concat(keys, ","))
                add("string-full", ("abc"):reverse() .. ":" .. string.format("%03d", 12) .. ":" .. tostring(string.find("abc", "b")))
                math.randomseed(123)
                local r1 = math.random(1, 100000)
                math.randomseed(123)
                local r2 = math.random(1, 100000)
                add("random-seed", r1 == r2)
                add("bit32", bit32.band(240, 60) .. ":" .. bit32.bor(1, 2) .. ":" .. bit32.bxor(3, 1) .. ":" ..
                    bit32.lrotate(1, 3) .. ":" .. bit32.extract(0x1234, 4, 4) .. ":" .. bit32.replace(0, 1, 0, 1))
                local packedTable = table.pack(1, nil, 3)
                add("table-pack", packedTable.n .. ":" .. tostring(packedTable[2]) .. ":" ..
                    tostring(select("#", table.unpack(packedTable, 1, packedTable.n))))
                local raw = {x = 1}
                local meta = {__index = raw}
                local object = setmetatable({}, meta)
                add("meta-before", tostring(rawget(object, "x")) .. ":" .. tostring(object.x) .. ":" .. tostring(getmetatable(object) == meta))
                rawset(object, "y", 2)
                add("meta-after", tostring(rawget(object, "y")) .. ":" .. tostring(rawlen({1, 2, 3})) .. ":" .. tostring(rawequal(object, object)))
                add("globals", tostring(_G._G == _G) .. ":" .. tostring(type(_G) == "table") .. ":" .. _VERSION .. ":" .. type(assert2))
                vm_global_test = 88
                _G.vm_global_test2 = 99
                add("global-write", vm_global_test .. ":" .. _G.vm_global_test2)
                local name = "floor"
                add("dynamic", math[name](2.9))
                add("package", type(package.loaded) .. ":" .. tostring(package.loaded.string == string) .. ":" ..
                    type(package.searchers) .. ":" .. type(package.config))
                local tmp = os.tmpname()
                local wf = assert(io.open(tmp, "w"))
                wf:write("io-bridge-ok")
                wf:close()
                local rf = assert(io.open(tmp, "r"))
                local text = rf:read("*a")
                rf:close()
                os.remove(tmp)
                add("io", text .. ":" .. type(io.stdout) .. ":" .. io.type(io.stdout))
                add("os", tostring(os.time() > 0) .. ":" .. type(os.clock()) .. ":" .. os.difftime(5, 2) .. ":" .. type(os.date("%Y")))
                local fn, err = load("return 6*7", "chunk", "t")
                add("load", tostring(fn and fn() or err))
                return table.concat(out, "\\n")
                """;
        String result = compare(script).checkjstring(1);
        assertTrue(result.contains("lib-first-class=ABC|true"));
        assertTrue(result.contains("string-full=cba:012:2"));
        assertTrue(result.contains("global-write=88:99"));
        assertTrue(result.contains("dynamic=2.0") || result.contains("dynamic=2"));
        assertTrue(result.contains("io=io-bridge-ok:userdata:file"));
        assertTrue(result.contains("load=42"));
    }

    @Test public void unknownFieldsAndGlobalsFollowNormalLuaSemantics() throws Exception {
        compare("unknown_global_xyz = 31; return _G.unknown_global_xyz, unknown_global_xyz");
        compare("return gg.not_registered_field == nil, type(gg.searchNumber)");
        compare("local s=string; local f=s.format; return s==_G.string, f('%03d',12)");
        compare("local fn=load('return 6*7'); return fn and fn() or 'load failed'");
    }

    @Test public void bundledRequireFallsBackToStandardModulesAndDetectsCycles() throws Exception {
        Globals standard = globals();
        Varargs fromPackage = run(standard, compile("return require('string').upper('mixed')"), LuaValue.NONE);
        assertEquals("MIXED", fromPackage.checkjstring(1));

        Map<String, String> modules = Map.of("first", "return require('second')", "second", "return require('first')");
        byte[] host = LocalLuaVm.compile("return require('first')", modules);
        LuaError cycle = assertThrows(LuaError.class, () -> run(globals(), host, LuaValue.NONE));
        assertTrue(cycle.getMessage(), cycle.getMessage().contains("loop or previous error loading module 'first'"));
    }

    /** Every registered member must survive the compiler's library-field check with its value. */
    @Test public void allRegisteredGgMembersAreReadable() throws Exception {
        List<String> names = ggInventory();
        assertEquals("GameGuardian 101.1 registered gg members", 142, names.size());
        assertEquals("VM allowlist must equal the registered gg member inventory",
                new HashSet<>(names), VmImage.GG_MEMBERS);
        for (int start = 0; start < names.size(); start += 24) {
            List<String> chunk = names.subList(start, Math.min(start + 24, names.size()));
            Globals g = JsePlatform.standardGlobals();
            LuaC.installGG(g);
            LuaTable mockGg = new LuaTable();
            for (String name : names) mockGg.set(name, LuaValue.valueOf("member:" + name));
            g.set("gg", mockGg);
            StringBuilder source = new StringBuilder("return ");
            for (int i = 0; i < chunk.size(); i++) {
                if (i > 0) source.append(',');
                source.append("gg.").append(chunk.get(i));
            }
            Varargs result = run(g, compile(source.toString()), LuaValue.NONE);
            assertEquals(chunk.size(), result.narg());
            for (int i = 0; i < chunk.size(); i++)
                assertEquals("member:" + chunk.get(i), result.checkjstring(i + 1));
        }
    }

    /** Exercise the VM's call path for every callable entry, including aliases and internal names. */
    @Test public void allRegisteredGgFunctionsCanBeCalled() throws Exception {
        assertEquals(73, GG_CALLABLES.size());
        assertTrue(VmImage.GG_MEMBERS.containsAll(GG_CALLABLES));
        for (int start = 0; start < GG_CALLABLES.size(); start += 20) {
            List<String> chunk = GG_CALLABLES.subList(start, Math.min(start + 20, GG_CALLABLES.size()));
            Globals g = JsePlatform.standardGlobals();
            LuaC.installGG(g);
            LuaTable mockGg = new LuaTable();
            for (String name : GG_CALLABLES) {
                final String returned = name;
                mockGg.set(name, new VarArgFunction() {
                    @Override public Varargs invoke(Varargs args) {
                        return LuaValue.valueOf(returned);
                    }
                });
            }
            g.set("gg", mockGg);
            StringBuilder source = new StringBuilder("return ");
            for (int i = 0; i < chunk.size(); i++) {
                if (i > 0) source.append(',');
                source.append("gg.").append(chunk.get(i)).append("()");
            }
            Varargs result = run(g, compile(source.toString()), LuaValue.NONE);
            assertEquals(chunk.size(), result.narg());
            for (int i = 0; i < chunk.size(); i++)
                assertEquals(chunk.get(i), result.checkjstring(i + 1));
        }
    }

    /** A stateful GG-like mock for the search/read/edit/list workflow used by memory scripts. */
    private static Globals memoryGlobals() {
        Globals g = JsePlatform.standardGlobals();
        LuaC.installGG(g);
        g.load("""
                calls = {}
                local memory = {[0x1000]=100, [0x1004]=200, [0x1008]=300}
                local results, saved = {}, {}
                local function seen(name) calls[#calls + 1] = name end
                gg = {TYPE_DWORD=4, SIGN_EQUAL=0x20000000}
                function gg.getRanges() seen("getRanges") return 0x40000000 end
                function gg.setRanges(r) seen("setRanges") return nil end
                function gg.searchNumber(text, kind, enc, sign, from, to, limit)
                    seen("searchNumber")
                    results = {}
                    if text == "1200" then
                        results = {{address=0x1000, flags=kind, value=memory[0x1000]},
                                   {address=0x1004, flags=kind, value=memory[0x1004]}}
                        return true
                    end
                    return false
                end
                function gg.refineNumber(text, kind)
                    seen("refineNumber")
                    if text == "200" then results = {results[2]} return true end
                    return false
                end
                function gg.getResultsCount() seen("getResultsCount") return #results end
                function gg.getResults(n)
                    seen("getResults")
                    local out = {}
                    for i = 1, math.min(n, #results) do out[i] = results[i] end
                    return out
                end
                function gg.getSelectedResults()
                    seen("getSelectedResults")
                    return {results[1]}
                end
                function gg.getValues(rows)
                    seen("getValues")
                    local out = {}
                    for i = 1, #rows do
                        out[i] = {address=rows[i].address, flags=rows[i].flags, value=memory[rows[i].address] or 0}
                    end
                    return out
                end
                function gg.setValues(rows)
                    seen("setValues")
                    for i = 1, #rows do
                        local row = rows[i]
                        memory[row.address] = row.value
                        for j = 1, #results do
                            if results[j].address == row.address then results[j].value = row.value end
                        end
                    end
                    return true
                end
                function gg.addListItems(rows)
                    seen("addListItems")
                    for i = 1, #rows do
                        saved[#saved + 1] = {address=rows[i].address, flags=rows[i].flags, value=rows[i].value}
                    end
                    return true
                end
                function gg.getListItems() seen("getListItems") return saved end
                function gg.removeListItems(rows) seen("removeListItems") return true end
                function gg.clearList() seen("clearList") saved = {} return true end
                function gg.getSpeed() seen("getSpeed") return 1.5 end
                """).call();
        return g;
    }

    @Test public void memorySearchEditAndListCallsUseTheRealGgBridge() throws Exception {
        String script = """
                local ranges = gg.getRanges()
                gg.setRanges(ranges)
                local found = gg.searchNumber("1200", gg.TYPE_DWORD, false, gg.SIGN_EQUAL, 0x1000, 0x1FFF, 20)
                local count = gg.getResultsCount()
                local rows = gg.getResults(10)
                local selected = gg.getSelectedResults()
                local before = gg.getValues(rows)
                before[2].value = before[2].value + 7
                local changed = gg.setValues(before)
                local after = gg.getValues(rows)
                gg.addListItems(after)
                local listed = gg.getListItems()
                local refinedOk = gg.refineNumber("200", gg.TYPE_DWORD)
                local refined = gg.getResults(10)
                local removed = gg.removeListItems(listed)
                gg.clearList()
                return found, count, refinedOk, refined[1].value, after[2].value, changed,
                       removed, listed[2].value, selected[1].value, gg.getSpeed(), listed[2].address
                """;
        Varargs result = compareWith(LocalLuaVmTest::memoryGlobals, script);
        assertTrue(result.checkboolean(1));
        assertEquals(2, result.checkint(2));
        assertTrue(result.checkboolean(3));
        assertEquals(207, result.checkint(4));
        assertEquals(207, result.checkint(5));
        assertTrue(result.checkboolean(6));
        assertTrue(result.checkboolean(7));
        assertEquals(207, result.checkint(8));
        assertEquals(100, result.checkint(9));
        assertEquals(1.5, result.checkdouble(10), 0.0);
        assertEquals(0x1004, result.checkint(11));
    }

    @Test public void expressionsControlFlowAndNativeCalls() throws Exception {
        compare("""
                local a,b = ...
                local t = {sum=0}
                for i=8,1,-2 do t.sum = t.sum + i end
                repeat a=a+1 until a > 6
                while b > 1 do b=b-1 if b==3 then break end end
                local ok = (a>b and a>=b and a~=b) or false
                local skip = false and gg.toast("never") or 14
                if ok then gg.toast("计算" .. t.sum .. "次") end
                local ans = gg.choice({"abc","xyz"},2,"?")
                return a+b, a-b, a*b, a/b, a//b, a%b, a^b, -a, ok, not ok, skip, ans,
                       a&b, a|b, a~b, ~a, a<<b, a>>b, t.sum, b<a, b<=a, a==b, gg.VERSION
                """, LuaValue.valueOf(2), LuaValue.valueOf(5));
    }

    @Test public void varargsNilHolesAndOpenCalls() throws Exception {
        compare("""
                local function all(...) return ... end
                local function count(a, ...) return select("#",...),a,... end
                local a,b,c,d = all(1,nil,3)
                local t={0,all(4,nil,6)}
                return a,b,c,d,t[1],t[2],t[3],t[4],count("head",all(...))
                """, LuaValue.NIL, LuaValue.valueOf(5), LuaValue.NIL);
        compare("local function empty() end return empty()");
        compare("local function empty() end return select('#',empty()), empty()");
        compare("local a,b=... return ...");
    }

    @Test public void lexicalCellsCloseAtTheEndOfEachScope() throws Exception {
        compare("""
                local f={}
                for i=1,3 do
                  local x=i*10
                  f[i]=function(d) x=x+d return x,i end
                end
                local function build()
                  local a,b=1,{x=4}
                  return function(d) a=a+d b.x=b.x+d return a end,
                         function() return function() return a,b.x end end
                end
                local add,read=build()
                local iter=read()
                local x,y=f[1](1)
                return x,y,f[1](1),f[2](2),f[3](3),add(6),iter()
                """);
    }

    @Test public void gotoBreakAndConditionalClosuresKeepTheirOwnSlots() throws Exception {
        compare("""
                local f, count = {}, 0
                ::again::
                do
                    local x, y = count, count * 2
                    count = count + 1
                    f[count] = function() x=x+1 y=y-1 return x,y end
                    if count < 3 then goto again end
                end
                local x,y = f[1]()
                local a,b = f[2]()
                return x,y,a,b,f[1](),f[3]()
                """);
        compare("""
                local fn
                while true do
                    local n=42
                    fn = function() return n end
                    break
                end
                local n=0
                local ok, err=pcall(function() error("expected",0) end)
                -- Source and line prefixes are intentionally stripped from the host.
                return fn(),n,ok,string.match(err,"expected$")
                """);
    }

    @Test public void manyInputsUseTheSameCodeWithDifferentBranches() throws Exception {
        String script = """
                local n, flag = ...
                local sum = 0
                for i=1,math.abs(n) do
                    if i%3==0 then sum=sum ~ i else sum=sum+i end
                end
                local tag = flag and n<0 and "negative" or (n==0 and "zero" or false)
                if tag then gg.toast(tag) end
                return sum, tag, flag and n or nil, n // 3, n >> 2, n % 7
                """;
        Globals a = globals(), b = globals();
        LuaValue original = a.load(script, "plain");
        LuaValue protectedCode = b.load(new ByteArrayInputStream(compile(script)), "host", "b", b);
        for (int n = -32; n <= 32; n++) {
            for (boolean flag : new boolean[]{false, true}) {
                Varargs args = LuaValue.varargsOf(new LuaValue[]{LuaValue.valueOf(n), LuaValue.valueOf(flag)});
                Varargs x = original.invoke(args), y = protectedCode.invoke(args);
                assertEquals(x.narg(), y.narg());
                for (int i = 1; i <= x.narg(); i++) assertTrue(x.arg(i).raweq(y.arg(i)));
            }
        }
        assertEquals(a.get("calls").length(), b.get("calls").length());
        for (int i = 1; i <= a.get("calls").length(); i++) assertEquals(a.get("calls").get(i), b.get("calls").get(i));
    }

    @Test public void methodsGenericForAndTailRecursion() throws Exception {
        compare("""
                local obj={n=2}
                function obj:add(v) self.n=self.n+v end
                for k,v in pairs({a=2,b=3}) do obj:add(v) end
                local function rec(n,sum)
                  if n<=0 then return sum end
                  return rec(n-1,sum+n)
                end
                function total(v) return rec(v,obj.n) end
                local s = ("abc"):upper()
                local ok, value = pcall(function() return 9 end)
                return obj.n,total(800),s,ok,value,string.format("%03d",12)
                """);
    }

    @Test public void literalsAndLargeTablesSurviveTheCodec() throws Exception {
        compare("""
                local bytes="a\\000\\128\\255\\n中文"
                local high=9007199254740993
                return bytes,#bytes,high,high>>32,~high,1.25,4e-16,0xff,2147483648,0xFFFFFFFF
                """);
        compare("local t={" + "12,".repeat(128) + "9} return #t,t[1],t[50],t[129]");
        compare("local s='" + "哦a".repeat(1200) + "' return s,#s");
        compare("local t={" + java.util.stream.IntStream.range(0, 450)
                .mapToObj(Integer::toString).collect(java.util.stream.Collectors.joining(",")) +
                "} return t[1],t[320],t[450]");
    }

    @Test public void modulesUsePrivateCacheAndDoNotNeedPackageOrRequire() throws Exception {
        Map<String, String> modules = Map.of("helper", "local id=... return {name=id, n=0}",
                "acc", "local t=require('helper') t.n=t.n+1 return t");
        byte[] host = LocalLuaVm.compile("""
                local a=require('acc')
                local b=require('acc')
                return a==b,b.name,b.n
                """, modules);
        Globals g = globals();
        g.set("package", LuaValue.NIL);
        Varargs result = run(g, host, LuaValue.NONE);
        assertTrue(result.checkboolean(1));
        assertEquals("helper", result.checkjstring(2));
        assertEquals(1, result.checkint(3));
    }

    @Test public void rejectOnlyUnsupportedLanguageForms() throws Exception {
        for (String source : List.of("return _ENV", "local _ENV={} return 0")) {
            IOException failure = assertThrows(source, IOException.class, () -> compile(source));
            assertTrue(failure.getMessage(), failure.getMessage().contains("主脚本"));
        }
        IOException issue = assertThrows(IOException.class, () ->
                LocalLuaVm.compile("return 1", Map.of("broken", "local x=1\nlocal _ENV={}\nreturn 0")));
        assertTrue(issue.getMessage(), issue.getMessage().contains("模块 broken")
                && issue.getMessage().contains("自定义 _ENV"));
        assertThrows(IOException.class, () -> compile("local t={" + "1,".repeat(25600) + "}"));
        assertThrows(IOException.class, () -> compile("a".repeat(512 * 1024 + 1)));
    }

    @Test public void onlyInterpreterPrototypesAndEncodedDataInTheChunk() throws Exception {
        String input = """
                -- PRIVATE_COMMENT_cec25e
                local function businessThreshold_23f(v) return v*8675309+0.125123 end
                return "PRIVATE_TEXT_311e",businessThreshold_23f(...)
                """;
        byte[] result = compile(input);
        assertFalse(Arrays.equals(result, compile(input)));
        String content = new String(result, StandardCharsets.ISO_8859_1);
        for (String secret : List.of("PRIVATE_COMMENT_cec25e", "businessThreshold_23f", "PRIVATE_TEXT_311e",
                "8675309", "0.125123", "@input", "__LOCAL_VM_IMAGE_V1__")) assertFalse(content.contains(secret));
        Prototype source = LuaC.ggInstance.compile(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), "@ref");
        checkAbsent(source, content);
        Prototype host = LoadState.undump(new ByteArrayInputStream(result), "@vm");
        Prototype other = LoadState.undump(new ByteArrayInputStream(compile("return false")), "@vm");
        assertEquals("only the encoded image may differ", 1, compareInterpreter(host, other));
        compare(input, LuaValue.valueOf(3));
    }

    private static void checkAbsent(Prototype p, String image) throws Exception {
        ByteBuffer words = ByteBuffer.allocate(4*p.code.length).order(ByteOrder.LITTLE_ENDIAN);
        for (int word : p.code) words.putInt(word);
        assertFalse(image.contains(new String(words.array(), StandardCharsets.ISO_8859_1)));
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DumpState.dump(p, raw, true, 0, true);
        assertFalse(image.contains(raw.toString("ISO-8859-1")));
        for (Prototype f : p.p) checkAbsent(f, image);
    }

    private static int compareInterpreter(Prototype p, Prototype ref) {
        assertArrayEquals(ref.code, p.code);
        assertEquals(0, p.lineinfo.length);
        assertEquals(0, p.locvars.length);
        assertEquals(ref.p.length, p.p.length);
        assertEquals(ref.k.length, p.k.length);
        int differences = 0;
        for (int i = 0; i < p.k.length; i++) {
            LuaValue k = p.k[i];
            if (!ref.k[i].raweq(k)) {
                assertEquals(LuaValue.TSTRING, k.type());
                differences++;
            }
            if (k.type() == LuaValue.TNUMBER) {
                assertNotEquals(8675309, k.todouble(), 0);
                assertNotEquals(0.125123, k.todouble(), 0);
            }
        }
        for (int i = 0; i < p.p.length; i++) differences += compareInterpreter(p.p[i], ref.p[i]);
        return differences;
    }

    @Test public void corruptedImageStopsBeforeAnyGGCall() throws Exception {
        byte[] bytes = compile("gg.toast('must not run') return 42");
        Prototype host = LoadState.undump(new ByteArrayInputStream(bytes), "@vm");
        for (int i = 0; i < host.k.length; i++) {
            if (host.k[i] instanceof LuaString image && image.m_length > 64) {
                byte[] copy = Arrays.copyOfRange(image.m_bytes, image.m_offset, image.m_offset + image.m_length);
                copy[8] ^= 1;
                host.k[i] = LuaString.valueOf(copy);
            }
        }
        ByteArrayOutputStream changed = new ByteArrayOutputStream();
        DumpState.dump(host, changed, true, 0, true);
        Globals g = globals();
        assertThrows(LuaError.class, () -> run(g, changed.toByteArray(), LuaValue.NONE));
        assertEquals(0, g.get("calls").length());
    }

    @Test public void publishOnlyProtectedBytesNeverFallbackOrOverwrite() throws Exception {
        File dir = work.newFolder();
        String source = "return 'PRIVATE_EXPORT_4fb9'";
        File zip = LocalLuaVm.export(dir, "demo", source, true);
        try (ZipFile contents = new ZipFile(zip)) {
            assertEquals(3, contents.size());
            for (var entry : Collections.list(contents.entries())) {
                assertFalse(entry.getName().endsWith(".lua"));
                byte[] data = contents.getInputStream(entry).readAllBytes();
                assertFalse(new String(data, StandardCharsets.UTF_8).contains("PRIVATE_EXPORT_4fb9"));
                if (entry.getName().endsWith(".luac"))
                    assertEquals("PRIVATE_EXPORT_4fb9", run(globals(), data, LuaValue.NONE).checkjstring(1));
            }
        }
        byte[] before = Files.readAllBytes(zip.toPath());
        assertThrows(IOException.class, () -> LocalLuaVm.export(dir, "demo", "return 1", true));
        assertArrayEquals(before, Files.readAllBytes(zip.toPath()));
        assertThrows(IOException.class, () -> LocalLuaVm.export(dir, "bad", "return _ENV", true));
        assertThrows(IOException.class, () -> LocalLuaVm.export(dir, "bad", "local _ENV={} return 0", false));
        assertArrayEquals(new String[]{"demo.zip"}, dir.list());
    }

    @Test public void offlineGgSmokeFixture() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/gg_local_vm_probe.lua")) {
            assertNotNull(in);
            String script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(135, compare(script).checkint(2));
            File out = new File("build/reports/local-vm/gg_local_vm_probe.luac");
            Files.createDirectories(out.toPath().getParent());
            Files.write(out.toPath(), compile(script));
        }
    }
}
