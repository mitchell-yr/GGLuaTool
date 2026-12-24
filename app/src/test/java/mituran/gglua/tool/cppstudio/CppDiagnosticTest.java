package mituran.gglua.tool.cppstudio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

public class CppDiagnosticTest {
    @Test public void selectsFirstProjectErrorAndSkipsWarnings() {
        CppDiagnostic error = CppDiagnostic.first("src/plugin.cpp:3:14: warning: unused variable\n"
                + "src/plugin.cpp:18:3: error: expected expression\n"
                + "src/plugin.cpp:25:5: error: missing token\n");
        assertNotNull(error);
        assertNull(error.header);
        assertEquals(18, error.line);
    }

    @Test public void recognizesNestedHeaderAndFatalDiagnostic() {
        CppDiagnostic error = CppDiagnostic.first("In file included from src/plugin.cpp:1:\r\n"
                + "include/utils/color.hpp:42:1: fatal error: header missing\r\n");
        assertNotNull(error);
        assertEquals("utils/color.hpp", error.header);
        assertEquals(42, error.line);
    }

    @Test public void ignoresOtherPathsAndInvalidLineNumbers() {
        for (String path : new String[]{"include/../outside.hpp", "include//file.h", "/tmp/plugin.cpp",
                "src/other.cpp", "/system/include/file.h"}) {
            assertNull(CppDiagnostic.first(path + ":2:1: error: message"));
        }
        assertNull(CppDiagnostic.first("src/plugin.cpp:0:1: error: message"));
        assertNull(CppDiagnostic.first("src/plugin.cpp:21474836470:1: error: message"));
        assertNull(CppDiagnostic.first("ld.lld: error: undefined symbol"));
    }

    @Test public void collectsMultipleErrorsWithColumnsAndRejectsUnsafeHeaders() throws Exception {
        File dir = Files.createTempDirectory("cpp-diagnostics").toFile();
        CppProject project = CppProject.open(dir);
        CppProject.Module module = project.modules.get(0);
        project.createHeader("utils/color.hpp");
        String output = "include/utils/color.hpp:42:8: error: bad type\n"
                + "src/plugin.cpp:18:3: error: expected expression\n"
                + "include/../outside.hpp:2:1: error: escape\n"
                + "ld.lld: error: undefined symbol\n";
        List<CppDiagnostic> all = CppDiagnostic.all(output, project, module);
        assertEquals(2, all.size());
        assertEquals("utils/color.hpp", all.get(0).path);
        assertEquals(42, all.get(0).line);
        assertEquals(8, all.get(0).column);
        assertEquals(module.source, all.get(1).path);
        assertEquals(3, all.get(1).column);
    }

    @Test public void sdkTemplateErrorUsesClangUserCallNoteWhenAvailable() throws Exception {
        File dir = Files.createTempDirectory("cpp-sdk-note").toFile();
        CppProject project = CppProject.open(dir);
        CppProject.Module module = project.modules.get(0);
        project.createHeader("ggtool.h");
        String output = "include/ggtool.h:80:5: error: no matching function for call\n"
                + "src/plugin.cpp:12:9: note: in instantiation requested here\n";
        List<CppDiagnostic> all = CppDiagnostic.all(output, project, module);
        assertEquals(1, all.size());
        assertEquals(module.source, all.get(0).path);
        assertEquals(12, all.get(0).line);
        assertEquals(9, all.get(0).column);
    }
}
