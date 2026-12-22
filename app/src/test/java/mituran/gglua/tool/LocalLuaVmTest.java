package mituran.gglua.tool;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import org.luaj.vm2.*;
import org.luaj.vm2.compiler.DumpState;
import org.luaj.vm2.compiler.LuaC;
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

    private static byte[] compile(String source) throws Exception {
        return LocalLuaVm.compile(source, Map.of());
    }

    private static Globals globals() {
        Globals g = JsePlatform.standardGlobals();
        LuaC.installGG(g);
        g.load("""
                calls = {}
                gg = {VERSION="101.1", toast=function(s) table.insert(calls, s) end,
                      alert=function(s) table.insert(calls, s) return 1 end,
                      choice=function(t, i, s) table.insert(calls, t[i] .. s) return i end}
                """).call();
        for (String name : List.of("load", "loadstring", "loadfile", "dofile", "require"))
            g.set(name, LuaValue.NIL);
        g.get("string").set("dump", LuaValue.NIL);
        return g;
    }

    private static Varargs run(Globals g, byte[] bytes, Varargs args) {
        return g.load(new ByteArrayInputStream(bytes), "@protected", "b", g).invoke(args);
    }

    private static Varargs compare(String source, LuaValue... args) throws Exception {
        Globals original = globals(), host = globals();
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

    @Test public void rejectUnsupportedAccessEvenInsideUnusedFunctionsAndModules() throws Exception {
        for (String source : List.of("return load('return 1')", "return debug.getinfo(1)",
                "return string.dump(function() end)", "return _G", "return _ENV",
                "local _ENV={} return 0", "local g=gg return g", "return gg.unknown(1)",
                "return io.open('a')", "return require(...)", "return require('missing')",
                "local function unused() return loadfile('x') end", "gg = {}", "return gg[...]")) {
            IOException failure = assertThrows(source, IOException.class, () -> compile(source));
            assertTrue(failure.getMessage(), failure.getMessage().contains("主脚本"));
        }
        IOException issue = assertThrows(IOException.class, () ->
                LocalLuaVm.compile("return 1", Map.of("broken", "local x=1\nreturn dofile('a')")));
        assertTrue(issue.getMessage(), issue.getMessage().contains("模块 broken，第 2 行"));
        assertThrows(IOException.class, () -> LocalLuaVm.compile("return 1", Map.of(
                "first", "return require('second')", "second", "return require('first')")));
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
            if (k.type() == LuaValue.TSTRING)
                assertFalse(Set.of("load","loadstring","loadfile","dofile","dump").contains(k.tojstring()));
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
        assertThrows(IOException.class, () -> LocalLuaVm.export(dir, "bad", "return load(...)", true));
        assertThrows(IOException.class, () -> LocalLuaVm.export(dir, "bad", "return debug", false));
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
