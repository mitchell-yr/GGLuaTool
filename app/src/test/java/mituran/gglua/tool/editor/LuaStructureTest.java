package mituran.gglua.tool.editor;

import org.junit.Test;
import static org.junit.Assert.*;

public class LuaStructureTest {
    @Test public void allCatalogFunctionsHaveSignatures() {
        int count = 0;
        for (LuaCompletionCatalog.Entry e : LuaCompletionCatalog.ggMembers("")) {
            if (e.callable) {
                count++;
                assertNotNull(e.label, e.signature);
            }
        }
        assertEquals(68, count);
    }

    @Test public void aliasesAndFieldsFollowScope() {
        LuaStructure s = new LuaStructure("local f = require('io')\nlocal t={name='a', hp=3}\n"
                + "do local f=math; local hidden=0 end\nt.money=2\n");
        assertEquals("open", s.members("f", "op").get(0).label);
        assertEquals(3, s.members("t", "").size());
        assertEquals(-1, s.definition("hidden"));
        assertTrue(s.definition("t.money") > 0);
    }

    @Test public void callUsesTrueArgumentIndex() {
        LuaStructure s = new LuaStructure("local g=gg\ng.searchNumber(f('x,y', {1,2}), gg.");
        assertEquals("TYPE_", s.priority());
        assertTrue(s.hint().contains("2/7"));
        assertTrue(s.hint().contains("gg.TYPE_AUTO"));
        assertTrue(new LuaStructure("local function test(a,b)\nend\ntest(1, ").hint().contains("2/2"));
    }

    @Test public void longStringsAndCommentsDoNotLeakNames() {
        assertFalse(new LuaStructure("--[=[x\n gg.").inCode());
        assertFalse(new LuaStructure("s = [[\n gg.").inCode());
        LuaStructure s = new LuaStructure("--[[ \nlocal x=1\n]]\nlocal function abc(z)\nlocal inner = 0\nend\n");
        assertEquals(-1, s.definition("x"));
        assertEquals(-1, s.definition("z"));
        assertEquals(-1, s.definition("inner"));
        assertTrue(s.names("ab").get(0).callable);
        assertEquals(1, s.blocks.size());
        assertTrue(s.blocks.get(0).end > 0);
    }
}
