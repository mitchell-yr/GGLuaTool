package mituran.gglua.tool.cppstudio;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class CppBaseOffsetRecipeTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void defaultSourceMatchesGoldenAndIsDeterministic() throws Exception {
        CppBaseOffsetRecipe.Params params = new CppBaseOffsetRecipe.Params();
        String first = CppBaseOffsetRecipe.generate(params);
        String second = CppBaseOffsetRecipe.generate(params.copy());
        assertEquals(first, second);
        Path app = Files.isDirectory(Path.of("src/main/assets")) ? Path.of(".") : Path.of("app");
        String golden = read(app.resolve("../samples/cpp-authoring/recipe/base_offset.cpp"));
        assertEquals(golden, first);
        assertTrue(first.contains("target.patch"));
        assertTrue(first.contains("kExpectedOldValue"));
        assertFalse(first.contains("scan"));
        assertFalse(first.contains("ggui_bindings"));
        assertFalse(first.matches("(?s).*\\d{4}-\\d{2}-\\d{2}.*"));
    }

    @Test public void supportsU64AndDecimalWithoutSignOrNarrowing() throws Exception {
        CppBaseOffsetRecipe.Params params = new CppBaseOffsetRecipe.Params();
        params.type = CppBaseOffsetRecipe.Type.U64;
        params.moduleOffset = "18446744073709551614";
        params.fieldOffset = "1";
        params.newValue = "18446744073709551615";
        params.expectedValue = "0";
        String source = CppBaseOffsetRecipe.generate(params);
        assertTrue(source.contains("gg::u64"));
        assertTrue(source.contains("0xFFFFFFFFFFFFFFFEULL"));
        assertTrue(source.contains("0xFFFFFFFFFFFFFFFFULL"));
        assertTrue(source.contains("kExpectedOldValue = 0x0ULL"));
    }

    @Test public void optionalOldValueUsesOnlyVerifiedWrite() throws Exception {
        CppBaseOffsetRecipe.Params params = new CppBaseOffsetRecipe.Params();
        params.expectedEnabled = false;
        params.expectedValue = "not used";
        String source = CppBaseOffsetRecipe.generate(params);
        assertTrue(source.contains("target.writeVerified"));
        assertFalse(source.contains("target.patch"));
        assertFalse(source.contains("kExpectedOldValue"));
    }

    @Test public void fieldErrorsRetainPreciseRanges() throws Exception {
        CppBaseOffsetRecipe.Params valid = new CppBaseOffsetRecipe.Params();
        assertField(valid, CppBaseOffsetRecipe.FIELD_NAME, "name", "");
        assertField(valid, CppBaseOffsetRecipe.FIELD_NAME, "name", "bad\nname");
        assertField(valid, CppBaseOffsetRecipe.FIELD_LIBRARY, "library", " ");
        assertField(valid, CppBaseOffsetRecipe.FIELD_MODULE_OFFSET, "moduleOffset", "-1");
        assertField(valid, CppBaseOffsetRecipe.FIELD_MODULE_OFFSET, "moduleOffset", "0x");
        assertField(valid, CppBaseOffsetRecipe.FIELD_MODULE_OFFSET, "moduleOffset", "0xGG");
        assertField(valid, CppBaseOffsetRecipe.FIELD_MODULE_OFFSET, "moduleOffset", "+1");
        assertField(valid, CppBaseOffsetRecipe.FIELD_MODULE_OFFSET, "moduleOffset", "18446744073709551616");
        assertField(valid, CppBaseOffsetRecipe.FIELD_FIELD_OFFSET, "fieldOffset", "1.5");
        assertField(valid, CppBaseOffsetRecipe.FIELD_NEW_VALUE, "newValue", "4294967296");
        assertField(valid, CppBaseOffsetRecipe.FIELD_EXPECTED, "expected", "");
    }

    @Test public void rejectsCombinedOffsetOverflowAndU64ValueOverflow() throws Exception {
        CppBaseOffsetRecipe.Params params = new CppBaseOffsetRecipe.Params();
        params.moduleOffset = "0xFFFFFFFFFFFFFFFF";
        params.fieldOffset = "1";
        CppBaseOffsetRecipe.ValidationException sum = assertThrows(
                CppBaseOffsetRecipe.ValidationException.class, () -> CppBaseOffsetRecipe.generate(params));
        assertEquals(CppBaseOffsetRecipe.FIELD_FIELD_OFFSET, sum.field);
        assertTrue(sum.getMessage().contains("相加"));

        params.fieldOffset = "0";
        params.newValue = "0x10000000000000000";
        params.type = CppBaseOffsetRecipe.Type.U64;
        assertField(params, CppBaseOffsetRecipe.FIELD_NEW_VALUE, "newValue", params.newValue);
    }

    @Test public void emptyFieldOffsetMeansZeroAndStringsAreEscaped() throws Exception {
        CppBaseOffsetRecipe.Params params = new CppBaseOffsetRecipe.Params();
        params.library = "lib\"demo\\fixture.so";
        params.fieldOffset = "";
        String source = CppBaseOffsetRecipe.generate(params);
        assertTrue(source.contains("lib\\\"demo\\\\fixture.so"));
        assertTrue(source.contains("kFieldOffset = 0x0ULL"));
    }

    @Test public void generationDoesNotTouchProjectOrSchema() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        File config = new File(project.dir, "cpp_project.json");
        byte[] beforeConfig = Files.readAllBytes(config.toPath());
        byte[] beforeSource = Files.readAllBytes(project.source(project.modules.get(0)).toPath());
        CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params());
        assertArrayEquals(beforeConfig, Files.readAllBytes(config.toPath()));
        assertArrayEquals(beforeSource, Files.readAllBytes(project.source(project.modules.get(0)).toPath()));
        assertTrue(read(config.toPath()).contains("\"schema\": 1"));
        assertFalse(new File(project.includeDir, "ggtool.h").exists());
    }

    @Test public void overwriteIsAtomicAndRejectsUnsafeTargetWithoutChangingBytes() throws Exception {
        CppProject project = CppProject.open(tmp.newFolder());
        CppProject.Module module = project.modules.get(0);
        String original = CppProject.defaultSource();
        String generated = CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params());
        CppRecipeFiles.overwrite(project, module, generated);
        assertEquals(generated, read(project.source(module).toPath()));

        CppProject.writeText(project.source(module), original);
        module.source = "../outside.cpp";
        assertThrows(Exception.class, () -> CppRecipeFiles.overwrite(project, module, generated));
        module.source = "main.cpp";
        assertEquals(original, read(project.source(module).toPath()));
        File[] pending = project.srcDir.listFiles((dir, name) -> name.endsWith(".pending"));
        assertNotNull(pending);
        assertEquals(0, pending.length);
    }

    private static void assertField(CppBaseOffsetRecipe.Params original, String field,
                                    String property, String value) {
        CppBaseOffsetRecipe.Params params = original.copy();
        switch (property) {
            case "name": params.name = value; break;
            case "library": params.library = value; break;
            case "moduleOffset": params.moduleOffset = value; break;
            case "fieldOffset": params.fieldOffset = value; break;
            case "newValue": params.newValue = value; break;
            case "expected": params.expectedValue = value; break;
            default: throw new AssertionError(property);
        }
        CppBaseOffsetRecipe.ValidationException error = assertThrows(
                CppBaseOffsetRecipe.ValidationException.class, () -> CppBaseOffsetRecipe.generate(params));
        assertEquals(field, error.field);
        assertNotNull(error.getMessage());
    }

    private static String read(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
