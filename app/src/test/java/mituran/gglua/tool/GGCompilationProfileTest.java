package mituran.gglua.tool;

import org.junit.Test;
import org.luaj.vm2.Lua;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.Prototype;
import org.luaj.vm2.compiler.DumpState;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class GGCompilationProfileTest {

    @Test
    public void ggProfileCompilesLua53OperatorsToExtendedOpcodes() throws Exception {
        Prototype prototype = compile(LuaC.ggInstance,
                "return function(a, b) return a // b, ~a, a & b, a | b, a ~ b, a << b, a >> b end");
        Set<Integer> opcodes = collectOpcodes(prototype.p[0]);

        assertEquals(40, Lua.OP_IDIV);
        assertEquals(41, Lua.OP_BNOT);
        assertEquals(42, Lua.OP_BAND);
        assertEquals(43, Lua.OP_BOR);
        assertEquals(44, Lua.OP_BXOR);
        assertEquals(45, Lua.OP_SHL);
        assertEquals(46, Lua.OP_SHR);
        assertTrue(opcodes.contains(Lua.OP_IDIV));
        assertTrue(opcodes.contains(Lua.OP_BNOT));
        assertTrue(opcodes.contains(Lua.OP_BAND));
        assertTrue(opcodes.contains(Lua.OP_BOR));
        assertTrue(opcodes.contains(Lua.OP_BXOR));
        assertTrue(opcodes.contains(Lua.OP_SHL));
        assertTrue(opcodes.contains(Lua.OP_SHR));
    }

    @Test
    public void ggProfileKeepsRegisterAndConstantOperandOrder() throws Exception {
        assertRegisterThenConstant("return function(a) return a & 3 end", Lua.OP_BAND);
        assertConstantThenRegister("return function(a) return 3 & a end", Lua.OP_BAND);
        assertRegisterThenConstant("return function(a) return a << 2 end", Lua.OP_SHL);
        assertConstantThenRegister("return function(a) return 2 << a end", Lua.OP_SHL);
        assertRegisterThenConstant("return function(a) return a >> 2 end", Lua.OP_SHR);
        assertConstantThenRegister("return function(a) return 32 >> a end", Lua.OP_SHR);
    }

    @Test
    public void ggDivisionRemainsAnInstructionAndDumpsLua52ChunkHeader() throws Exception {
        Prototype prototype = compile(LuaC.ggInstance, "return 3 / 2.0");
        assertTrue(collectOpcodes(prototype).contains(Lua.OP_DIV));

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DumpState.dump(prototype, output, true, 0, true);
        byte[] chunk = output.toByteArray();
        assertEquals(0x1b, chunk[0] & 0xff);
        assertEquals('L', chunk[1]);
        assertEquals(0x52, chunk[4] & 0xff);
    }

    @Test
    public void standardLuaProfileDoesNotAcceptGgOnlyOperators() throws Exception {
        try {
            compile(LuaC.instance, "return function(a, b) return a & b end");
            fail("The standard Lua 5.2 profile must reject GG-only operators");
        } catch (LuaError expected) {
            assertFalse(expected.getMessage().isEmpty());
        }
    }

    @Test
    public void ggInstallUsesGgCompilerForSyntaxChecks() {
        org.luaj.vm2.Globals globals = JsePlatform.standardGlobals();
        LuaC.installGG(globals);
        globals.load("return function(a, b) return (a + b) << 2 end", "gg-syntax-check");
    }

    private static Prototype compile(LuaC compiler, String source) throws Exception {
        return compiler.compile(
                new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)), "gg-profile-test");
    }

    private static void assertRegisterThenConstant(String source, int opcode) throws Exception {
        int instruction = findOpcode(compile(LuaC.ggInstance, source).p[0], opcode);
        assertEquals(0, Lua.GETARG_B(instruction));
        assertTrue(Lua.ISK(Lua.GETARG_C(instruction)));
        assertEquals(0, Lua.INDEXK(Lua.GETARG_C(instruction)));
    }

    private static void assertConstantThenRegister(String source, int opcode) throws Exception {
        int instruction = findOpcode(compile(LuaC.ggInstance, source).p[0], opcode);
        assertTrue(Lua.ISK(Lua.GETARG_B(instruction)));
        assertEquals(0, Lua.INDEXK(Lua.GETARG_B(instruction)));
        assertEquals(0, Lua.GETARG_C(instruction));
    }

    private static int findOpcode(Prototype prototype, int opcode) {
        for (int instruction : prototype.code) {
            if (Lua.GET_OPCODE(instruction) == opcode) {
                return instruction;
            }
        }
        throw new AssertionError("Opcode " + opcode + " was not emitted");
    }

    private static Set<Integer> collectOpcodes(Prototype prototype) {
        Set<Integer> opcodes = new HashSet<>();
        for (int instruction : prototype.code) {
            opcodes.add(Lua.GET_OPCODE(instruction));
        }
        for (Prototype child : prototype.p) {
            opcodes.addAll(collectOpcodes(child));
        }
        return opcodes;
    }
}
