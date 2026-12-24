package mituran.gglua.tool.cppstudio;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;
import static mituran.gglua.tool.cppstudio.CppBaseOffsetRecipe.*;
import static org.junit.Assert.*;

public class CppAddressRecipeTest {
    private final CppAddressRecipe symbol = new CppAddressRecipe(false);
    private final CppAddressRecipe chain = new CppAddressRecipe(true);

    @Test public void generatedSourcesMatchCompiledSamples() throws Exception {
        Path dir = Files.isDirectory(Path.of("samples")) ? Path.of(".") : Path.of("..");
        for (CppAddressRecipe a : new CppAddressRecipe[]{symbol, chain}) {
            for (boolean write : new boolean[]{false, true}) {
                a.write = write;
                String name = (a.chain ? "pointer_chain" : "symbol") + (write ? "_write.cpp" : ".cpp");
                byte[] sample = Files.readAllBytes(dir.resolve("samples/cpp-authoring/recipe/" + name));
                String code = a.generate();
                assertEquals(new String(sample, StandardCharsets.UTF_8).replace("\r\n", "\n"), code);
                assertEquals(code, a.generate());
                assertEquals(write, code.contains("target.patch("));
                assertEquals(!write, code.contains("target.read()"));
            }
        }
    }

    @Test public void defaultReadOnlyOmitsAllWriteInputsEvenIfInvalid() throws Exception {
        for (CppAddressRecipe a : new CppAddressRecipe[]{symbol, chain}) {
            String original = a.generate();
            a.data.newValue = "-1";
            a.data.expectedValue = "invalid";
            assertEquals(original, a.generate());
            for (String forbidden : new String[]{"kExpected", "kNewValue", "patch(", "write", "updated"})
                assertFalse(original.contains(forbidden));
            a.write = true;
            fails(a, FIELD_NEW_VALUE);
            a.data.newValue = "42";
            fails(a, FIELD_EXPECTED);
            a.data.expectedEnabled = false;
            assertTrue(a.generate().contains("target.writeVerified(recipe::kNewValue)"));
        }
    }

    @Test public void exactQwordIndexAndByteOffsetCheckedBeforeGeneration() throws Exception {
        symbol.data.type = Type.U64;
        symbol.index = "0x1FFFFFFFFFFFFFFF";
        symbol.data.fieldOffset = "7";
        symbol.write = true;
        symbol.data.newValue = "18446744073709551615";
        String code = symbol.generate();
        assertTrue(code.contains("kIndex * sizeof(gg::u64)"));
        assertTrue(code.contains("kNewValue = 0xFFFFFFFFFFFFFFFFULL"));
        symbol.data.fieldOffset = "8";
        fails(symbol, FIELD_FIELD_OFFSET);
        symbol.index = "0x2000000000000000";
        fails(symbol, CppAddressRecipe.INDEX);
        symbol.index = " ";
        symbol.data.fieldOffset = "";
        assertTrue(symbol.generate().contains("kIndex = 0x0ULL"));
    }

    @Test public void symbolErrorsDoNotFallBackToAddressGuessing() throws Exception {
        symbol.symbol = " ";
        fails(symbol, CppAddressRecipe.SYMBOL);
        symbol.symbol = "bad\nx";
        fails(symbol, CppAddressRecipe.SYMBOL);
        symbol.symbol = "a\"b\\c";
        String source = symbol.generate();
        assertTrue(source.contains("a\\\"b\\\\c"));
        assertTrue(source.contains("check exported data symbol"));
        assertFalse(source.contains("library.address"));
    }

    @Test public void chainHasAtMostSixteenStepsAndReportsBadItem() throws Exception {
        for (String s : new String[]{"", "1,,2", "1,", "-1", "0x10000000000000000", "1,".repeat(16)+"2", "0".repeat(385)}) {
            chain.offsets = s;
            fails(chain, CppAddressRecipe.OFFSETS);
        }
        chain.offsets = "0x10，".repeat(15) + "8";
        assertTrue(chain.generate().contains("slot15.readPointer(16)"));
        assertTrue(chain.generate().contains("slot16.as<gg::u32>()"));
    }

    @Test public void offsetRootAndDeferredFirstReadUseExplicitNumberedLayers() throws Exception {
        chain.bySymbol = false;
        chain.symbol = "";
        fails(chain, FIELD_MODULE_OFFSET);
        chain.data.moduleOffset = "0xFFFFFFFFFFFFFFFF";
        chain.readFirst = false;
        chain.offsets = "1,8";
        fails(chain, CppAddressRecipe.OFFSETS);
        chain.offsets = "0";
        fails(chain, CppAddressRecipe.OFFSETS);
        chain.data.moduleOffset = "0x10";
        chain.offsets = "8,16,24";
        String code = chain.generate();
        assertTrue(code.contains("library.address<std::uintptr_t>"));
        assertFalse(code.contains("kSymbol"));
        assertFalse(code.contains("root.readPointer"));
        assertTrue(code.contains("slot1.readPointer(1)"));
        assertTrue(code.contains("slot2.readPointer(2)"));
        assertFalse(code.contains("readPointer(3)"));
    }

    private static void fails(CppAddressRecipe a, String field) {
        assertEquals(field, assertThrows(ValidationException.class, a::generate).field);
    }
}
