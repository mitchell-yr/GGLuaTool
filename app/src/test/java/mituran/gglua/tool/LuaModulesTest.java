package mituran.gglua.tool;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import java.io.*;
import org.luaj.vm2.Globals;
import org.luaj.vm2.lib.jse.JsePlatform;
import org.luaj.vm2.compiler.LuaC;

public class LuaModulesTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void modulesResolveInMemoryAndInSingleFile() throws Exception {
        File p = temp.newFolder();
        LuaDocument.write(LuaModules.create(p,"answer"),"return {n=42} -- end");
        LuaDocument.write(LuaModules.create(p,"helper"),"return require('answer').n + 1");
        String source = "return require('helper')";
        Globals g = JsePlatform.standardGlobals();
        LuaC.installGG(g);
        LuaModules.install(g,p);
        assertEquals(43,g.load(source).call().toint());
        Globals exported = JsePlatform.standardGlobals();
        LuaC.installGG(exported);
        assertEquals(43,exported.load(LuaModules.bundle(p,source)).call().toint());
        for (String bad : new String[]{"answer","gg","and","../p","a/b","3bad","lib.lua"})
            assertThrows(IOException.class, () -> LuaModules.create(p,bad));
    }

    @Test public void entryAndModulesHaveIndependentDraftsAndHistory() throws Exception {
        File p = temp.newFolder();
        File root = temp.newFolder();
        File file = new File(p,"code.lua");
        LuaDocument.write(file,"return 0");
        LuaDocument entry = new LuaDocument(file,root);
        LuaDocument a = new LuaDocument(LuaModules.create(p,"a"),root);
        LuaDocument b = new LuaDocument(LuaModules.create(p,"b"),root);
        a.backup("a",true);
        assertEquals(1,a.history().length);
        assertEquals(0,b.history().length);
        assertEquals(0,entry.history().length);
        assertNotEquals(a.key,entry.key);
        assertNotEquals(a.key,b.key);
        assertEquals(2,LuaModules.list(p).size());
    }
}
