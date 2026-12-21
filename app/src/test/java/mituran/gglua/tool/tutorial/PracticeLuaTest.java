package mituran.gglua.tool.tutorial;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PracticeLuaTest {
    private static String success(String code) {
        PracticeLua.Result result = PracticeLua.run(code);
        assertFalse(result.text, result.error);
        return result.text;
    }

    private static String failure(String code) {
        PracticeLua.Result result = PracticeLua.run(code);
        assertTrue(result.text, result.error);
        return result.text;
    }

    @Test public void displaysPrintAndMultipleReturnValues() {
        assertEquals("练习\tA-B\n返回值  5\tnil\ttrue", success(
                "print('练习', table.concat({'A', string.upper('b')}, '-'))\n"
                        + "return math.floor(11 // 2), nil, true"));
        assertTrue(success("local x = 1").contains("没有输出"));
        assertEquals("\n第二行", success("print(); print('第二行')"));
    }

    @Test public void simulatesMessagesWithoutCallingGameGuardian() {
        assertEquals("[gg.alert] 你好\n[gg.toast] 完成\n返回值  1", success(
                "local button = gg.alert('你好', '确定')\ngg.toast('完成', true)\nreturn button"));
        assertTrue(failure("gg.unknown()").contains("不支持 gg.unknown"));
    }

    @Test public void doesNotExposeLoadersHostOrDebugFunctions() {
        assertEquals("true", success(
                "print(io == nil and os == nil and luajava == nil and package == nil "
                        + "and debug == nil and require == nil and load == nil and loadfile == nil "
                        + "and dofile == nil and coroutine == nil and string.dump == nil "
                        + "and getmetatable == nil and collectgarbage == nil)"));
    }

    @Test public void isolatesVariablesAndLibraryChangesBetweenRuns() {
        success("x = 1; string.upper = nil; gg.toast = nil");
        assertEquals("nil\tA\tA\tfunction", success(
                "print(x, string.upper('a'), ('a'):upper(), type(gg.toast))"));
    }

    @Test public void rejectsEmptyOrOversizeSourceAndExplainsErrors() {
        assertTrue(failure(" \t\n").contains("输入"));
        assertTrue(failure("a".repeat(PracticeLua.MAX_SOURCE + 1)).contains("过长"));
        assertTrue(failure("local =").contains("语法错误"));
        String text = failure("print('第一行')\nerror('出错了')");
        assertTrue(text.startsWith("第一行\n运行错误"));
        assertTrue(text.contains("出错了"));
    }

    @Test public void boundsOutputIncludingErrors() {
        String text = failure("while true do print(string.rep('a', 4096)) end");
        assertTrue(text.length() <= 8192);
        assertTrue(text.contains("输出已达上限"));
        assertTrue(failure("error(string.rep('a', 9000))").length() <= 8192);
    }

    @Test public void honorsThreadInterruption() {
        Thread.currentThread().interrupt();
        try {
            assertTrue(failure("print(123)").contains("已停止"));
        } finally {
            Thread.interrupted();
        }
    }

    @Test(timeout = 10000) public void protectedCallCannotSwallowTimeout() {
        assertTrue(failure("pcall(function() while true do end end)").contains("超时"));
    }
}
