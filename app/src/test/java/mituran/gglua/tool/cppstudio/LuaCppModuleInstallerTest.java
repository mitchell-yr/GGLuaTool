package mituran.gglua.tool.cppstudio;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import mituran.gglua.tool.cppstudio.GgLuaCppConverter.Conversion;

import static org.junit.Assert.*;

public final class LuaCppModuleInstallerTest {
    @Rule public TemporaryFolder root = new TemporaryFolder();

    private static Conversion memoryConversion() throws Exception {
        try (InputStream input = LuaCppModuleInstallerTest.class.getResourceAsStream(
                "/gglua_conversion_cases.lua")) {
            assertNotNull(input);
            List<GgLuaCppConverter.Function> functions = GgLuaCppConverter.findFunctions(
                    new String(input.readAllBytes(), StandardCharsets.UTF_8));
            Conversion result = GgLuaCppConverter.convert(functions.get(0));
            assertTrue(result.report(), result.runnable());
            return result;
        }
    }

    private static Path sdkDir() throws Exception {
        Path app = Files.isDirectory(Path.of("src/main/assets")) ? Path.of(".") : Path.of("app");
        Path sdk = app.resolve("src/main/assets/cpp_sdk");
        assertTrue(sdk.toString(), Files.isDirectory(sdk));
        return sdk;
    }

    private static byte[] bundledHeader(String name) throws Exception {
        return Files.readAllBytes(sdkDir().resolve(name));
    }

    @Test public void addsMemoryConversionAndInstallsOnlyMissingHeaders() throws Exception {
        File dir = root.newFolder("project");
        CppProject project = CppProject.open(dir);
        CppProject.Module original = project.modules.get(0);
        String originalSource = CppProject.readText(project.source(original));
        Conversion converted = memoryConversion();
        List<String> requested = new ArrayList<>();

        CppProject.Module added = LuaCppModuleInstaller.add(project, converted, name -> {
            requested.add(name);
            return bundledHeader(name);
        });

        assertEquals(List.of("ggtool.h", "ggsearch.h", "gglua_runtime.h"), requested);
        assertEquals("a", added.name);
        assertNotEquals("main.cpp", added.source);
        assertEquals("none", added.origin);
        assertEquals(converted.cppSource(), CppProject.readText(project.source(added)));
        assertEquals(originalSource, CppProject.readText(project.source(original)));
        for (String name : requested) {
            assertArrayEquals(name, bundledHeader(name),
                    Files.readAllBytes(project.includeDir.toPath().resolve(name)));
        }

        CppProject reopened = CppProject.open(dir);
        assertEquals(2, reopened.modules.size());
        CppProject.Module saved = reopened.byId(added.id);
        assertNotNull(saved);
        assertEquals(converted.cppSource(), CppProject.readText(reopened.source(saved)));
    }

    @Test public void keepsExistingHeadersAndOnlyAddsTheMissingRuntime() throws Exception {
        File dir = root.newFolder("existing");
        CppProject project = CppProject.open(dir);
        writeText(project.includeDir.toPath().resolve("ggtool.h"), "// project ggtool\n");
        writeText(project.includeDir.toPath().resolve("ggsearch.h"), "// project ggsearch\n");
        List<String> requested = new ArrayList<>();

        CppProject.Module added = LuaCppModuleInstaller.add(project, memoryConversion(), name -> {
            requested.add(name);
            return bundledHeader(name);
        });

        assertEquals(List.of("gglua_runtime.h"), requested);
        assertEquals("// project ggtool\n",
                readText(project.includeDir.toPath().resolve("ggtool.h")));
        assertEquals("// project ggsearch\n",
                readText(project.includeDir.toPath().resolve("ggsearch.h")));
        assertArrayEquals(bundledHeader("gglua_runtime.h"),
                Files.readAllBytes(project.includeDir.toPath().resolve("gglua_runtime.h")));
        assertEquals("a", added.name);
    }

    @Test public void doesNotReplaceAnyExistingHeaderWhenAllArePresent() throws Exception {
        File dir = root.newFolder("complete");
        CppProject project = CppProject.open(dir);
        for (String name : new String[]{"ggtool.h", "ggsearch.h", "gglua_runtime.h"}) {
            writeText(project.includeDir.toPath().resolve(name), "// custom " + name + "\n");
        }

        LuaCppModuleInstaller.add(project, memoryConversion(), name -> {
            throw new AssertionError("现有头文件不应被读取或覆盖：" + name);
        });

        for (String name : new String[]{"ggtool.h", "ggsearch.h", "gglua_runtime.h"}) {
            assertEquals("// custom " + name + "\n",
                    readText(project.includeDir.toPath().resolve(name)));
        }
    }

    @Test public void pureCalculationNeedsNoHeaders() throws Exception {
        CppProject project = CppProject.open(root.newFolder("calculation"));
        Conversion converted = GgLuaCppConverter.convert(GgLuaCppConverter.findFunctions(
                "function square(x) return x*x end").get(0));
        assertTrue(converted.report(), converted.runnable());

        CppProject.Module added = LuaCppModuleInstaller.add(project, converted, name -> {
            throw new AssertionError("纯计算模块不应安装 SDK 头文件：" + name);
        });

        assertEquals("square", added.name);
        assertEquals(converted.cppSource(), CppProject.readText(project.source(added)));
        assertEquals(0, project.headerFiles().length);
        assertEquals(2, project.modules.size());
    }

    @Test public void nonRunnableConversionLeavesProjectUntouched() throws Exception {
        CppProject project = CppProject.open(root.newFolder("blocked"));
        Conversion converted = GgLuaCppConverter.convert(GgLuaCppConverter.findFunctions(
                "function f() gg.alert('hello') end").get(0));
        assertFalse(converted.runnable());

        IOException failure = assertThrows(IOException.class,
                () -> LuaCppModuleInstaller.add(project, converted, name -> {
                    throw new AssertionError("诊断失败时不应安装头文件：" + name);
                }));

        assertTrue(failure.getMessage(), failure.getMessage().contains("没有可保存"));
        assertEquals(1, project.modules.size());
        assertEquals(0, project.headerFiles().length);
    }

    @Test public void removesHeadersCreatedByAFailedInstall() throws Exception {
        CppProject project = CppProject.open(root.newFolder("partial"));
        IOException failure = assertThrows(IOException.class,
                () -> LuaCppModuleInstaller.add(project, memoryConversion(), name -> {
                    if (name.equals("ggtool.h")) return bundledHeader(name);
                    throw new IOException("模拟缺失 " + name);
                }));

        assertTrue(failure.getMessage(), failure.getMessage().contains("模拟缺失 ggsearch.h"));
        assertFalse(Files.exists(project.includeDir.toPath().resolve("ggtool.h")));
        assertEquals(1, project.modules.size());
    }

    private static void writeText(Path path, String value) throws IOException {
        Files.write(path, value.getBytes(StandardCharsets.UTF_8));
    }

    private static String readText(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }
}
