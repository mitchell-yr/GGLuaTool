package mituran.gglua.tool;

import org.junit.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.Lua;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Prototype;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.compiler.DumpState;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.EnumSet;

import static mituran.gglua.tool.LuaEncryptionModule.EncryptionOption.*;
import static org.junit.Assert.*;

public class LuaControlFlowTest {
    private static Prototype compile(String source) throws Exception {
        return LuaC.ggInstance.compile(new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)), "script");
    }

    private static byte[] dump(Prototype p) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(0, DumpState.dump(p, out, true, 0, true));
        return out.toByteArray();
    }

    private static LuaValue load(byte[] bytes, Globals env) {
        return env.load(new ByteArrayInputStream(bytes), "test", "b", env);
    }

    private static void compare(String source) throws Exception {
        Prototype p = compile(source);
        byte[] before = dump(p);
        int stack = p.maxstacksize;
        var report = LuaControlFlow.rewriteForExport(p);
        assertTrue(report.detail() + "\n" + source, report.applied());
        assertEquals(stack, p.maxstacksize);
        byte[] after = dump(p);
        assertFalse(Arrays.equals(before, after));
        Globals plain = JsePlatform.standardGlobals(), transformed = JsePlatform.standardGlobals();
        LuaValue reference = load(before, plain), actual = load(after, transformed);
        for (int n = -4; n <= 100; n++) {
            Varargs args = LuaValue.varargsOf(new LuaValue[]{LuaValue.valueOf(n), LuaValue.NIL,
                    LuaValue.valueOf("中文"), LuaValue.FALSE, LuaValue.NIL});
            Varargs expected = reference.invoke(args), result = actual.invoke(args);
            String message = "n=" + n + " " + source;
            assertEquals(message, expected.narg(), result.narg());
            for (int i = 1; i <= expected.narg(); i++) {
                assertEquals(message, expected.arg(i).type(), result.arg(i).type());
                assertEquals(message, expected.arg(i).tojstring(), result.arg(i).tojstring());
            }
            assertEquals(message, plain.get("trace"), transformed.get("trace"));
        }
    }

    @Test(timeout = 15000) public void branchesLoopsAndEarlyExit() throws Exception {
        compare("""
                local n, sum = ..., 0
                if n < 0 then return false, n end
                for i=n,1,-1 do
                    if i % 3 == 0 then sum = sum - i
                    elseif i % 2 == 0 then sum = sum + i
                    else sum = sum + 1 end
                    if sum > 80 then break end
                end
                return sum, n >= 0, n == 0, n ~= sum, n < 3
                """);
        compare("""
                local n, k = ..., 0
                while n > 0 do
                    repeat k=k+1; n=n-1 until n % 3 == 0
                    if k > 43 then break end
                end
                return k, n
                """);
        compare("""
                local n, s = ..., 0
                ::again::
                if n <= 0 then goto done end
                for i,v in ipairs({1,3,4,5}) do
                    if i == n then break end
                    s = s + v
                end
                n = n - 5
                goto again
                ::done::
                return s, n
                """);
    }

    @Test(timeout = 15000) public void shortCircuitAndSideEffects() throws Exception {
        compare("""
                local n = ...
                trace = ''
                local function tag(v) trace = trace .. tostring(v); return v end
                local a = tag(n > 5) and tag(n) or tag(false)
                local b = a or tag(n == 3)
                local t = setmetatable({}, {__index = function(_, key) return tag(key) end})
                return a, b, (n % 2 == 0 and t.even or t.odd), trace
                """);
        compare("""
                local n = ...
                local function checked(x)
                    if x < 2 then error('small',0) end
                    return x // 2, ~x, x & 3, x | 1, x ~ 5, x << 2, x >> 2
                end
                return pcall(checked, n)
                """);
    }

    @Test(timeout = 15000) public void capturedLocalsAndOpenReturnValues() throws Exception {
        compare("""
                local n, a = ..., {}
                for i=1,6 do
                    local x = n+i
                    a[i] = function() x=x+1; return x end
                    if i == 4 and n > 0 then break end
                end
                return a[1](), a[3](), a[1](), a[4]()
                """);
        compare("""
                local n = ...
                local function recurse(n, ...)
                    if n <= 0 then return nil, ... end
                    return recurse(n-1, ...)
                end
                local function many(...) return select('#',...), ... end
                local t = {n, recurse(n, ...)}
                if n < 0 then return many(...) end
                return t[1], t[2], t[3], t[5], many(recurse(n, ...))
                """);
        compare("""
                local n = ...
                local function outer()
                    local _ENV = {score = n}
                    return function(v)
                        if v > 0 then score = score + v end
                        return score
                    end
                end
                local inc = outer()
                return inc(2), inc(-3), inc(n)
                """);
    }

    @Test public void variablePassPreservesEnvironmentForNestedFunctions() throws Exception {
        String source = "local _ENV = {score=42}; local function f() "
                + "if score then return score end end; return f()";
        var selection = ExportOptions.decode("GGLUA/1:variable_obfuscate,control_flow");
        assertEquals(EnumSet.of(VARIABLE_OBFUSCATE, CONTROL_FLOW), selection);
        Prototype p = compile(LuaEncryptionModule.applyEncryption(source, selection));
        assertTrue(CONTROL_FLOW.bytecodeTransform.apply(p).applied());
        assertEquals(42, load(dump(p), JsePlatform.standardGlobals()).call().checkint());
    }

    @Test(timeout = 15000) public void simulatedMenuKeepsCallbackOrderAndCancellation() throws Exception {
        compare("""
                local n = ...
                trace = ''
                local gg = {
                    choice = function(items, default)
                        trace = trace .. 'C'
                        if default > #items then return nil end
                        return default
                    end,
                    toast = function(message) trace = trace .. message end
                }
                local names = {'首页', '预览', '退出'}
                local selected = gg.choice(names, n % 4 + 1)
                if selected == nil then return nil end
                if selected == 3 then gg.toast('bye'); return false end
                gg.toast(names[selected])
                return true, selected
                """);
    }

    @Test(timeout = 15000) public void varyingBlockBoundariesKeepEveryBranchAndOpenCall() throws Exception {
        // Vary where straight-line blocks end relative to comparisons, calls and loop exits.
        for (int length = 0; length < 24; length++) {
            compare("local n,s = ...,0; local function many(...) return ... end; "
                    + "for i=1,4 do " + "s=s+1; ".repeat(length)
                    + "if n%i == 0 then s=s-i else s=s+i end; "
                    + "if i>n then break end end; "
                    + "s=s-1; ".repeat(23 - length)
                    + "return n<0, many(s, nil, ...)");
        }
    }

    @Test public void sourceOptionsComposeBeforeBytecodeProcessing() throws Exception {
        var options = EnumSet.of(CONTROL_FLOW, STRING_ENCRYPT, VARIABLE_OBFUSCATE);
        String source = "local function label(n) if n < 0 then return '负数' end "
                + "return '正常' end return label(-1), label(0)";
        var prepared = LuaEncryptionModule.prepareSource(source, options);
        assertEquals(EnumSet.of(STRING_ENCRYPT, VARIABLE_OBFUSCATE), prepared.changed());
        Prototype p = compile(prepared.code());
        assertTrue(CONTROL_FLOW.bytecodeTransform.apply(p).applied());
        Varargs result = load(dump(p), JsePlatform.standardGlobals()).invoke();
        assertEquals("负数", result.checkjstring(1));
        assertEquals("正常", result.checkjstring(2));
    }

    @Test public void layoutIsReproducibleAndLongStraightLineCodeIsSplit() throws Exception {
        String source = "local n=...; " + "n=n+1; ".repeat(70) + "return n";
        compare(source);
        Prototype a = compile(source), b = compile(source);
        LuaControlFlow.rewriteForExport(a);
        LuaControlFlow.rewriteForExport(b);
        assertArrayEquals(dump(a), dump(b));
        assertEquals(0, a.locvars.length);
        assertEquals(0, a.lineinfo.length);
    }

    @Test(timeout = 15000) public void extraSetListWordIsDataEvenWhenItLooksLikeJump() throws Exception {
        // 535 & 63 == OP_JMP. The compiler stores 535 directly after SETLIST C=0.
        int size = 535 * Lua.LFIELDS_PER_FLUSH;
        Prototype p = compile("local t={" + "2,".repeat(size - 1) + "42}; return #t, t[" + size + "]");
        assertTrue(Arrays.stream(p.code).anyMatch(word -> word == 535));
        assertTrue(LuaControlFlow.rewriteForExport(p).applied());
        Varargs result = load(dump(p), JsePlatform.standardGlobals()).invoke();
        assertEquals(size, result.checkint(1));
        assertEquals(42, result.checkint(2));
    }

    @Test public void reportsNoOpAndSkipsOversizeWithoutTruncatingOrSkippingChildren() throws Exception {
        Prototype small = compile("return 1");
        byte[] original = dump(small);
        var skipped = LuaControlFlow.rewriteForExport(small);
        assertFalse(skipped.applied());
        assertTrue(skipped.warning());
        assertArrayEquals(original, dump(small));
        for (int length : new int[]{Lua.MAXARG_sBx, Lua.MAXARG_sBx + 1}) {
            Prototype huge = compile("local function f(n) if n then return 1 end end");
            int[] words = new int[length];
            words[length - 1] = Lua.OP_RETURN | 1 << Lua.POS_B;
            huge.code = words;
            int[] child = huge.p[0].code;
            var report = LuaControlFlow.rewriteForExport(huge);
            assertTrue(report.applied());
            assertTrue(report.warning());
            assertSame(words, huge.code);
            assertNotSame(child, huge.p[0].code);
        }
    }

    @Test public void invalidDestinationsAndBrokenInstructionPairsAbort() throws Exception {
        for (int invalid : new int[]{Lua.OP_JMP, Lua.OP_TEST, Lua.OP_TFORCALL, Lua.OP_EXTRAARG, 63}) {
            Prototype p = compile("local n=...; return n+1");
            p.code[0] = invalid;
            int[] original = p.code.clone();
            assertThrows(IllegalStateException.class, () -> LuaControlFlow.rewriteForExport(p));
            assertArrayEquals(original, p.code);
        }
    }
}
