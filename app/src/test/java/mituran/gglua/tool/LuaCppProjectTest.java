package mituran.gglua.tool;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;

import mituran.gglua.tool.cppstudio.CppProject;
import mituran.gglua.tool.cppstudio.GgLuaCppConverter;

import static org.junit.Assert.*;

public final class LuaCppProjectTest {
    @Rule public TemporaryFolder root = new TemporaryFolder();

    @Test public void eachConversionReopensAsASingleSourceModuleWithoutOverwriting() throws Exception {
        ProjectStore store = new ProjectStore(root.getRoot());
        var function = GgLuaCppConverter.findFunctions("function 平方(x) return x*x end").get(0);
        var converted = GgLuaCppConverter.convert(function);
        File first = LuaCppProject.save(store, "计算", converted);
        assertEquals("标准cpp项目", ProjectInfo.read(first).getString("type"));
        CppProject project = CppProject.open(first);
        assertEquals(1, project.modules.size());
        CppProject.Module module = project.modules.get(0);
        assertEquals("平方", module.name);
        assertEquals("main.cpp", module.source);
        assertEquals(converted.cppSource(), CppProject.readText(project.source(module)));
        CppProject.writeText(project.source(module), "edited");
        File second = LuaCppProject.save(store, "计算", converted);
        assertEquals(first.getName() + "_1", second.getName());
        assertNotEquals(ProjectStore.key(first), ProjectStore.key(second));
        assertEquals("edited", CppProject.readText(project.source(module)));
        assertEquals(converted.cppSource(), CppProject.readText(new File(second, "src/main.cpp")));
    }

    @Test public void diagnosticsNeverCreateAProject() {
        ProjectStore store = new ProjectStore(root.getRoot());
        var function = GgLuaCppConverter.findFunctions("function f() gg.alert('hello') end").get(0);
        var converted = GgLuaCppConverter.convert(function);
        assertThrows(IOException.class, () -> LuaCppProject.save(store, "blocked", converted));
        assertFalse(store.projects.exists());
    }
}
