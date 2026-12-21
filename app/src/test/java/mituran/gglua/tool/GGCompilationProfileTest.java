package mituran.gglua.tool;

import org.junit.Test;
import org.luaj.vm2.Lua;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaInteger64;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Prototype;
import org.luaj.vm2.compiler.DumpState;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;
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
    public void ggProfilePreservesBitwiseAndShiftPrecedence() throws Exception {
        Prototype bitwiseAndBeforeOr = compile(LuaC.ggInstance,
                "return function(a, b, c) return a | b & c end").p[0];
        Prototype additionBeforeShift = compile(LuaC.ggInstance,
                "return function(a, b, c) return a + b << c end").p[0];
        Prototype andBeforeXorBeforeOr = compile(LuaC.ggInstance,
                "return function(a, b, c) return a | b ~ c & a end").p[0];

        assertTrue(findOpcodeIndex(bitwiseAndBeforeOr, Lua.OP_BAND)
                < findOpcodeIndex(bitwiseAndBeforeOr, Lua.OP_BOR));
        assertTrue(findOpcodeIndex(additionBeforeShift, Lua.OP_ADD)
                < findOpcodeIndex(additionBeforeShift, Lua.OP_SHL));
        assertTrue(findOpcodeIndex(andBeforeXorBeforeOr, Lua.OP_BAND)
                < findOpcodeIndex(andBeforeXorBeforeOr, Lua.OP_BXOR));
        assertTrue(findOpcodeIndex(andBeforeXorBeforeOr, Lua.OP_BXOR)
                < findOpcodeIndex(andBeforeXorBeforeOr, Lua.OP_BOR));
    }

    @Test
    public void ggProfileCompilesExtendedOperatorsInsideControlFlowAndClosures() throws Exception {
        Prototype prototype = compile(LuaC.ggInstance,
                "return function(seed) "
                        + "local captured = seed "
                        + "local function mix(value) "
                        + "local mask = value & 7 "
                        + "if ((value << 1) | mask) ~= 0 then "
                        + "for step = 1, 2 do mask = mask ~ (step >> 1) end "
                        + "end "
                        + "while mask > 8 do mask = mask >> 1 end "
                        + "return captured // 2, ~mask "
                        + "end "
                        + "return mix(seed) "
                        + "end");
        Set<Integer> opcodes = collectOpcodes(prototype);

        assertTrue(opcodes.contains(Lua.OP_IDIV));
        assertTrue(opcodes.contains(Lua.OP_BNOT));
        assertTrue(opcodes.contains(Lua.OP_BAND));
        assertTrue(opcodes.contains(Lua.OP_BOR));
        assertTrue(opcodes.contains(Lua.OP_BXOR));
        assertTrue(opcodes.contains(Lua.OP_SHL));
        assertTrue(opcodes.contains(Lua.OP_SHR));
        assertTrue("The nested closure should be emitted", prototype.p[0].p.length > 0);
    }

    @Test
    public void ggProfileParsesDecimalHexadecimalAndBoundaryOperands() throws Exception {
        Prototype prototype = compile(LuaC.ggInstance,
                "return function(value) "
                        + "return value & 0x7, value << 0, value >> 63, value // -2, 1e3 + value "
                        + "end").p[0];
        Set<Integer> opcodes = collectOpcodes(prototype);

        assertTrue(opcodes.contains(Lua.OP_BAND));
        assertTrue(opcodes.contains(Lua.OP_SHL));
        assertTrue(opcodes.contains(Lua.OP_SHR));
        assertTrue(opcodes.contains(Lua.OP_IDIV));
        assertTrue(opcodes.contains(Lua.OP_ADD));
    }

    @Test
    public void ggProfileLowersLargeIntegerLiteralsToSupportedBitwiseInstructions() throws Exception {
        Prototype prototype = compile(LuaC.ggInstance,
                "return 9007199254740993, 0x7fffffffffffffff, "
                        + "0x8000000000000000, 0xffffffffffffffff");

        assertTrue("The three values outside Lua's 32-bit integer range must be built with a shift, emitted "
                        + countOpcode(prototype, Lua.OP_SHL),
                countOpcode(prototype, Lua.OP_SHL) == 3);
        assertTrue("The three values outside Lua's 32-bit integer range must be combined with bitwise OR, emitted "
                        + countOpcode(prototype, Lua.OP_BOR),
                countOpcode(prototype, Lua.OP_BOR) == 3);
        for (LuaValue constant : prototype.k) {
            assertFalse("GG chunks must not contain unsupported 64-bit constants",
                    constant instanceof LuaInteger64);
        }
        assertHasNumberConstant(prototype, 2097152.0d);
        assertHasNumberConstant(prototype, 1.0d);
        assertHasNumberConstant(prototype, 2147483647.0d);
        assertHasNumberConstant(prototype, 4294967295.0d);
        assertHasNumberConstant(prototype, 2147483648.0d);

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DumpState.dump(prototype, output, true, 0, true);
        byte[] chunk = output.toByteArray();
        assertEquals("The serialized chunk must keep the Lua 5.2 header", 0x52, chunk[4] & 0xff);
    }

    @Test
    public void ggProfileKeepsUnaryMinusExactForLargeIntegerLiterals() throws Exception {
        Prototype prototype = compile(LuaC.ggInstance,
                "return -9007199254740993, -0x8000000000000000");

        assertEquals(2, countOpcode(prototype, Lua.OP_SHL));
        assertEquals(2, countOpcode(prototype, Lua.OP_BOR));
        for (LuaValue constant : prototype.k) {
            assertFalse("GG chunks must not contain unsupported 64-bit constants",
                    constant instanceof LuaInteger64);
        }
    }

    @Test
    public void standardLuaProfileKeepsItsLua52NumberRepresentation() throws Exception {
        Prototype prototype = compile(LuaC.instance, "return 9007199254740993");
        boolean foundInteger64 = false;
        for (LuaValue constant : prototype.k) {
            foundInteger64 |= constant instanceof LuaInteger64;
        }
        assertFalse("The Lua 5.2 compiler profile must keep its existing number representation",
                foundInteger64);
    }

    @Test
    public void expandedAppProbeSourceCompilesWithGgProfile() throws Exception {
        java.nio.file.Path sourcePath = Paths.get("..", "tools", "gg_lua_app_compiler_probe_source.lua");
        byte[] sourceBytes = Files.readAllBytes(sourcePath);
        Prototype prototype = compile(LuaC.ggInstance,
                new String(sourceBytes, StandardCharsets.UTF_8));

        assertTrue("The probe should emit the returned function table", prototype.p.length > 0);
        Set<Integer> opcodes = collectOpcodes(prototype);
        assertTrue(opcodes.contains(Lua.OP_IDIV));
        assertTrue(opcodes.contains(Lua.OP_BAND));
        assertTrue(opcodes.contains(Lua.OP_BOR));
        assertTrue(opcodes.contains(Lua.OP_BXOR));
        assertTrue(opcodes.contains(Lua.OP_SHL));
        assertTrue(opcodes.contains(Lua.OP_SHR));

        byte[] generatedChunk = GGProbeFixture.compile(sourcePath);
        byte[] checkedInChunk = Files.readAllBytes(Paths.get("..", "tools", "gg_lua_app_compiler_probe.luac"));
        assertArrayEquals("The fixture must match the current app compiler source", generatedChunk, checkedInChunk);
    }

    @Test
    public void expandedProbeRunnersCompileWithGgProfile() throws Exception {
        String[] probeFiles = {
                "gg_lua_app_compiler_probe.lua",
                "gg_lua_compat_probe.lua",
        };
        for (String probeFile : probeFiles) {
            byte[] sourceBytes = Files.readAllBytes(Paths.get("..", "tools", probeFile));
            Prototype prototype = compile(LuaC.ggInstance,
                    new String(sourceBytes, StandardCharsets.UTF_8));
            assertTrue(probeFile + " should compile to a non-empty chunk", prototype.code.length > 0);
        }
    }

    @Test
    public void expandedProbeCaseNamesStayInSync() throws Exception {
        String source = new String(Files.readAllBytes(
                Paths.get("..", "tools", "gg_lua_app_compiler_probe_source.lua")), StandardCharsets.UTF_8);
        String runner = new String(Files.readAllBytes(
                Paths.get("..", "tools", "gg_lua_app_compiler_probe.lua")), StandardCharsets.UTF_8);
        String oracle = new String(Files.readAllBytes(
                Paths.get("..", "tools", "gg_lua_compat_probe.lua")), StandardCharsets.UTF_8);

        Set<String> sourceNames = extractCaseNames(source,
                Pattern.compile("^\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*function", Pattern.MULTILINE));
        Set<String> runnerNames = extractCaseNames(runner,
                Pattern.compile("\\{\\s*name\\s*=\\s*\"([^\"]+)\""));
        Set<String> oracleNames = extractCaseNames(oracle,
                Pattern.compile("\\{\\s*name\\s*=\\s*\"([^\"]+)\""));

        assertEquals(55, sourceNames.size());
        assertEquals(sourceNames, runnerNames);
        assertEquals(sourceNames, oracleNames);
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

    private static void assertHasNumberConstant(Prototype prototype, double expected) {
        for (LuaValue constant : prototype.k) {
            if (constant.isnumber() && constant.todouble() == expected) {
                return;
            }
        }
        throw new AssertionError("Missing exact 32-bit word constant " + expected);
    }

    private static int countOpcode(Prototype prototype, int opcode) {
        int count = 0;
        for (int instruction : prototype.code) {
            if (Lua.GET_OPCODE(instruction) == opcode) {
                count++;
            }
        }
        for (Prototype child : prototype.p) {
            count += countOpcode(child, opcode);
        }
        return count;
    }

    private static int findOpcodeIndex(Prototype prototype, int opcode) {
        for (int index = 0; index < prototype.code.length; index++) {
            if (Lua.GET_OPCODE(prototype.code[index]) == opcode) {
                return index;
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

    private static Set<String> extractCaseNames(String source, Pattern pattern) {
        Set<String> names = new HashSet<>();
        Matcher matcher = pattern.matcher(source);
        while (matcher.find()) {
            assertTrue("Duplicate probe case " + matcher.group(1), names.add(matcher.group(1)));
        }
        return names;
    }
}
