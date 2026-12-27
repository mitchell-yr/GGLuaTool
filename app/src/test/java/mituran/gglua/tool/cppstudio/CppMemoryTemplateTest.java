package mituran.gglua.tool.cppstudio;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

public final class CppMemoryTemplateTest {
    @Rule public TemporaryFolder root = new TemporaryFolder();

    private static Path sdkDir() {
        Path app = Files.isDirectory(Path.of("src/main/assets")) ? Path.of(".") : Path.of("app");
        Path sdk = app.resolve("src/main/assets/cpp_sdk");
        assertTrue(sdk.toString(), Files.isDirectory(sdk));
        return sdk;
    }

    private static byte[] asset() throws Exception {
        return Files.readAllBytes(sdkDir().resolve("examples/memory_all_methods.cpp"));
    }

    private static byte[] header(String name) throws Exception {
        return Files.readAllBytes(sdkDir().resolve(name));
    }

    @Test public void eachModeAddsExactlyOneModuleWithItsOwnEntryStyle() throws Exception {
        CppProject project = CppProject.open(root.newFolder("project"));
        CppProject.Module original = project.modules.get(0);
        byte[] template = asset();

        CppProject.Module script = CppMemorySdk.addTemplate(project, CppMemorySdk.TemplateMode.SCRIPT,
                template, header("ggtool.h"), header("ggsearch.h"));
        assertEquals("脚本模式 · 内存操作总览", script.name);
        assertEquals(new String(template, StandardCharsets.UTF_8),
                CppProject.readText(project.source(script)));
        assertEquals(0, script.intervalMs);
        assertNull(script.authoring);
        assertEquals(2, project.modules.size());
        assertEquals(original.id, project.modules.get(0).id);

        CppProject.Module professional = CppMemorySdk.addTemplate(project,
                CppMemorySdk.TemplateMode.PROFESSIONAL, template,
                header("ggtool.h"), header("ggsearch.h"));
        assertEquals("专业模式 · 内存操作总览", professional.name);
        String source = CppProject.readText(project.source(professional));
        assertTrue(source.startsWith("#define GG_TEMPLATE_PROFESSIONAL 1\n"));
        assertEquals("#define GG_TEMPLATE_PROFESSIONAL 1\n" + new String(template, StandardCharsets.UTF_8),
                source);
        assertEquals(3, project.modules.size());
        assertTrue(project.source(original).isFile());
    }

    @Test public void templateCoversTheOperationCatalogAndIsSafeByDefault() throws Exception {
        String source = new String(asset(), StandardCharsets.UTF_8);
        assertTrue(source.contains("constexpr Action kAction = Action::Catalog;"));
        for (String operation : List.of(
                "addressPatch", "addressWriteVerified", "symbolPatch", "pointerChainPatch",
                "replaceUnique", "findUniqueNeighborPatch", "findGroupPatch", "knownSession",
                "unknownSession", "typedPattern", "bytePattern", "groupSearch")) {
            assertTrue(operation, source.contains("gg::Result " + operation + "("));
            assertTrue(operation, source.contains("return " + operation + "(library)"));
        }
        for (String api : List.of(
                "library.address<", "library.symbol<", "readPointer(", "writeVerified(",
                "target.patch(", "found.patch<", "::replaceUnique<", "::findUnique<",
                "::findGroup<", "Session::begin(", "Session::beginUnknown(",
                "Session::beginPattern(", "Session::beginBytes(", "parseGroup(",
                "Session::beginGroup(", "search.refine(", "search.page(", "search.view(",
                "search.snapshot(", "GG_MODULE(run)", "int gg_user_entry(")) {
            assertTrue(api, source.contains(api));
        }
    }

    @Test public void loadingInstallsMissingSdkHeadersAndPersistsTheModule() throws Exception {
        Path dir = root.newFolder("headers").toPath();
        CppProject project = CppProject.open(dir.toFile());
        CppMemorySdk.addTemplate(project, CppMemorySdk.TemplateMode.SCRIPT, asset(),
                header("ggtool.h"), header("ggsearch.h"));

        assertArrayEquals(header("ggtool.h"),
                Files.readAllBytes(project.includeDir.toPath().resolve("ggtool.h")));
        assertArrayEquals(header("ggsearch.h"),
                Files.readAllBytes(project.includeDir.toPath().resolve("ggsearch.h")));
        assertNotNull(project.byId(project.modules.get(1).id));
        CppProject reopened = CppProject.open(dir.toFile());
        assertEquals(2, reopened.modules.size());
        assertEquals("脚本模式 · 内存操作总览", reopened.modules.get(1).name);
    }
}
