package mituran.gglua.tool;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;

import static org.junit.Assert.*;

public class LuaDocumentTest {
    @Rule public TemporaryFolder dir = new TemporaryFolder();

    private LuaDocument document() throws IOException {
        File file = dir.newFile("code.lua");
        LuaDocument.write(file, "变量\r\n");
        return new LuaDocument(file, dir.getRoot());
    }

    @Test public void unchangedTextAndExternalEditsArePreserved() throws IOException {
        LuaDocument doc = document();
        assertFalse(doc.save("变量\r\n"));
        assertTrue(doc.save("next"));
        assertFalse(doc.dirty("next"));
        LuaDocument.write(doc.source, "external");
        try {
            doc.save("lost");
            fail();
        } catch (IOException expected) {
            assertEquals("external", LuaDocument.read(doc.source));
        }
    }

    @Test public void onlyAutomaticBackupsArePruned() throws IOException {
        LuaDocument doc = document();
        File manual = doc.backup("original", true);
        assertNull(doc.backup("original", false));
        for (int i = 0; i < 24; i++) doc.backup("v" + i, false);
        assertEquals(21, doc.history().length);
        assertTrue(manual.isFile());
        assertNull(doc.backup("v23", false));
        assertEquals("变量\r\n", LuaDocument.read(doc.source));
    }

    @Test public void comparisonOmitsUnchangedEnds() {
        String diff = LuaDocument.compare("ignore\nchanged\nignore", "ignore\nold\nignore");
        assertTrue(diff.contains("changed") && diff.contains("old"));
        assertFalse(diff.contains("ignore"));
    }
}
