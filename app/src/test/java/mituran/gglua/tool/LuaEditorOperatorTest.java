package mituran.gglua.tool;

import org.junit.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.jse.JsePlatform;

import static org.junit.Assert.assertEquals;

public class LuaEditorOperatorTest {
    private String run(String expression) {
        Globals globals = JsePlatform.standardGlobals();
        LuaC.installGG(globals);
        return globals.load("local a = 6; return " + expression, "@code.lua").call().tojstring();
    }

    @Test public void integerDivisionAndRegisterForms() {
        assertEquals("16", run("33 // 2"));
        assertEquals("-3", run("-7 // 3"));
        assertEquals("2", run("a & 3"));
        assertEquals("7", run("1 | a"));
        assertEquals("5", run("a ~ 3"));
        assertEquals("-7", run("~a"));
    }

    @Test public void shiftsAndExactLargeIntegerLiterals() {
        assertEquals("4611686018427387902", run("-8 >> 2"));
        assertEquals("16", run("8 >> -1"));
        assertEquals("4", run("8 << -1"));
        assertEquals("0", run("a << 64"));
        assertEquals("255", run("0x7fffffffffffffff & 255"));
    }

    @Test(expected = LuaError.class) public void rejectsFractionalBitOperands() { run("6.5 & 3"); }
}
