package mituran.gglua.tool.cppstudio;

import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import mituran.gglua.tool.cppstudio.GgLuaCppConverter.Conversion;
import mituran.gglua.tool.cppstudio.GgLuaCppConverter.Function;
import mituran.gglua.tool.cppstudio.GgLuaCppConverter.ParseFailure;

import static mituran.gglua.tool.cppstudio.GgLuaCppConverter.convert;
import static mituran.gglua.tool.cppstudio.GgLuaCppConverter.findFunctions;
import static org.junit.Assert.*;

public final class GgLuaCppConverterTest {
    private static Conversion translate(String lua) {
        List<Function> functions = findFunctions(lua);
        assertEquals(1, functions.size());
        return convert(functions.get(0));
    }

    private static void blocked(Conversion result, String phrase) {
        assertFalse(result.runnable());
        assertEquals("", result.cppSource());
        assertTrue(result.report(), result.report().contains(phrase));
        assertFalse(result.diagnostics().isEmpty());
    }

    @Test public void originalMemoryFunctionsConvertToCompleteModules() throws Exception {
        String lua;
        try (InputStream stream = getClass().getResourceAsStream("/gglua_conversion_cases.lua")) {
            assertNotNull(stream);
            lua = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        List<Function> functions = findFunctions(lua);
        assertEquals(4, functions.size());
        int[] lines = {1, 9, 27, 35};
        for (int i = 0; i < functions.size(); i++) {
            Function f = functions.get(i);
            assertEquals(String.valueOf("abcd".charAt(i)), f.name());
            assertEquals(lines[i], f.line());
            assertTrue(f.luaSource().endsWith("end"));
            Conversion result = convert(f);
            assertTrue(result.report(), result.runnable());
            String cpp = result.cppSource();
            assertTrue(cpp, cpp.contains("#include \"ggsearch.h\""));
            assertTrue(cpp, cpp.contains("#include \"gglua_runtime.h\""));
            assertTrue(cpp, cpp.contains("gg::Result run(gg::Context& ctx)"));
            assertTrue(cpp, cpp.contains("gg::runtime::Context rt;"));
            assertTrue(cpp, cpp.contains("GG_MODULE(run)"));
            assertTrue(cpp, cpp.contains("rt.searchNumber("));
            assertTrue(cpp, cpp.contains("rt.editAll(") || cpp.contains("rt.setValues("));
            assertTrue(cpp, cpp.contains("rt.getResults("));
            assertFalse(result.canRedirectToast());
        }
        // c stores the getResults() table and writes address+8 through setValues.
        String cppC = convert(functions.get(2)).cppSource();
        assertTrue(cppC, cppC.matches("(?s).*GG_TRY\\(v\\d+, rt\\.getResults\\(.*// jg\\n.*"));
        assertTrue(cppC, cppC.contains("std::vector<gg::runtime::WriteEntry>"));
        assertTrue(cppC, cppC.contains("rt.setValues("));
        assertTrue(cppC, cppC.contains(".address + 8.0"));
        // d selects a GG range and uses it before searching.
        String cppD = convert(functions.get(3)).cppSource();
        assertTrue(cppD, cppD.contains("rt.setRanges(static_cast<std::int64_t>(2.0))"));
        assertTrue(cppD, cppD.contains("rt.notice("));
        assertTrue(cppD, cppD.contains("GG_MODULE(run)"));
    }

    @Test public void unsupportedMemoryConstructsStayAtomicAndDiagnosed() {
        blocked(translate("function f() gg.getValues({{address=0,flags=4}}) end"),
                "gg.getValues");
        blocked(translate("function f(x) gg.clearResults() end"), "参数");
        blocked(translate("function f() gg.clearResults() return 1 end"), "return");
        blocked(translate("function f() local t={{address=0,flags=4,value=1}} "
                + "gg.clearResults() gg.setValues(t) end"), "表达式");
        blocked(translate("function f() gg.searchNumber('1', gg.TYPE_DWORD) return 1 end"),
                "return");
    }

    @Test public void memoryHelpersSupportRangesAndResultCount() {
        var counted = translate("function f() gg.setRanges(gg.REGION_JAVA_HEAP) "
                + "gg.clearResults() gg.searchNumber('1',gg.TYPE_DWORD) "
                + "local n=gg.getResultsCount() if n>10 then gg.toast('many') end end");
        assertTrue(counted.report(), counted.runnable());
        assertTrue(counted.cppSource(), counted.cppSource().contains("rt.setRanges("));
        assertTrue(counted.cppSource(), counted.cppSource().contains("rt.getResultsCount()"));
        assertTrue(counted.cppSource(), counted.cppSource().contains("if ("));
    }

    @Test public void aTerminalToastRequiresAnExplicitChoiceAndAString() {
        var result = translate("function hello() local msg='你好' gg.toast(msg) end");
        blocked(result, "gg.toast");
        assertTrue(result.canRedirectToast());
        var redirected = result.redirectToast();
        assertTrue(redirected.report(), redirected.runnable());
        assertTrue(redirected.report().contains("不显示弹窗"));
        assertFalse(redirected.canRedirectToast());
        assertFalse(result.runnable());
        blocked(translate("function f() gg.toast(1) end").redirectToast(), "字符串");
        for (String source : List.of(
                "function f() gg.alert('hi') end",
                "function f() gg.toast('hi',true) end",
                "function f() gg.toast(other()) end",
                "function f() gg.toast('hi') return 1 end",
                "function f(gg) gg.toast('hi') end",
                "local gg={} function f() gg.toast('hi') end",
                "function f() gg.toast('hi') gg.toast('bye') end")) {
            var blocked = translate(source);
            assertFalse(source, blocked.canRedirectToast());
            assertThrows(IllegalStateException.class, blocked::redirectToast);
        }
    }

    @Test public void boundariesAndNamesComeFromTopLevelStatementsOnly() {
        String lua = "\ufeff--[=[ function ghost() end ]=]\r\n"
                + "\tlocal function 外层(参数) local function inner() end return 参数 end; "
                + "function M.test() return [==[function h() end]==] end\r\n"
                + "if false then function branch() end end\n"
                + "local a = function(x) return x end; b = function() return 2 end\n"
                + "function M:method(...) return 1 end\n";
        List<Function> list = findFunctions(lua);
        assertEquals(5, list.size());
        assertEquals("外层", list.get(0).name());
        assertEquals("参数", list.get(0).parameters());
        assertEquals(lua.indexOf("local function"), list.get(0).startOffset());
        assertEquals(lua.indexOf("; function"), list.get(0).endOffset());
        assertEquals(2, list.get(0).line());
        assertEquals(2, list.get(0).endLine());
        blocked(convert(list.get(0)), "inner");
        assertEquals("M.test", list.get(1).name());
        assertTrue(convert(list.get(1)).runnable());
        assertEquals("local a = function(x) return x end", list.get(2).luaSource());
        assertEquals("b", list.get(3).name());
        assertEquals("M:method", list.get(4).name());
        blocked(convert(list.get(4)), "self");
        blocked(convert(list.get(4)), "可变参数");
    }

    @Test public void twoFunctionsWithSameNameAreIndependent() {
        var list = findFunctions("error('never run')\nfunction f() return 1 end\nfunction f() return unknown end");
        assertEquals(2, list.size());
        assertTrue(convert(list.get(0)).runnable());
        blocked(convert(list.get(1)), "unknown");
    }

    @Test public void commentsAndStringsDoNotTriggerCalls() {
        var result = translate("function f() -- gg.bad()\n--[[ gg.bad() ]]\n"
                + "return '你好，gg.bad()' end");
        assertTrue(result.report(), result.runnable());
        assertTrue(result.cppSource().contains("\\344\\275\\240\\345\\245\\275"));
        assertTrue(result.cppSource().contains("gg.bad()"));
    }

    @Test public void nestedCallsAreReportedInExpressionsAndBranches() {
        Conversion result = translate("function f()\n if false then\n foo(gg.sleep(1))\n"
                + " else return obj:calculate(1) end\nend");
        blocked(result, "foo");
        blocked(result, "gg.sleep");
        blocked(result, "obj:calculate");
        assertEquals(3, result.diagnostics().size());
    }

    @Test public void simpleScalarFunctionHasTheWorkbenchEntryPoint() {
        var result = translate("function sum(n) local s=0 for i=1,n do s=s+i end return s end");
        assertTrue(result.report(), result.runnable());
        assertTrue(result.cppSource().contains("int gg_user_entry("));
        assertTrue(result.cppSource().contains("std::istringstream"));
        assertTrue(result.cppSource().contains("for (double"));
        assertFalse(result.cppSource().contains("ggtool.h"));
        assertTrue(result.diagnostics().isEmpty());
        assertTrue(result.reportForCurrentProject().contains("当前 C++ 工程"));
        assertFalse(result.reportForCurrentProject().contains("将创建一个独立"));
        assertTrue(result.report().contains("将创建一个独立"));
    }

    @Test public void incompatibleSemanticsAreRejectedBeforeExport() {
        blocked(translate("function f(x) if x then return 1 end return 2 end"), "布尔");
        blocked(translate("function f(x) if x>0 then return x end end"), "每条执行路径");
        blocked(translate("function f(x) x='text' return x end"), "类型");
        blocked(translate("function f() local x = 1 while false do x=x+1 end return x end"), "控制流");
        blocked(translate("function f() return 1,2 end"), "返回值");
        blocked(translate("function f() return 9007199254740993 end"), "精度");
        blocked(translate("function f() return {} end"), "表达式");
        blocked(translate("function f() return 2^3 end"), "运算符");
        blocked(translate("function f() return true+1 end"), "类型");
        blocked(translate("function f() return end"), "返回值");
    }

    @Test public void invalidSourceNeverYieldsAnIncompleteDeclaration() {
        assertTrue(findFunctions("").isEmpty());
        assertTrue(findFunctions("-- function fake() end").isEmpty());
        ParseFailure failure = assertThrows(ParseFailure.class, () ->
                findFunctions("function good() return 1 end\nfunction broken()\n local a="));
        assertEquals(3, failure.line());
        assertThrows(ParseFailure.class, () -> findFunctions("function f() return 'unterminated"));
        assertThrows(ParseFailure.class, () -> findFunctions("function f() return '\\999' end"));
        assertThrows(ParseFailure.class, () -> findFunctions("function f() " + " ".repeat(65536) + "end"));
    }
}
