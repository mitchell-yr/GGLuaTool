package mituran.gglua.tool;

import java.io.*;
import java.nio.file.Files;
import java.util.zip.ZipFile;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class NewOutputTest {
    @Rule public TemporaryFolder root = new TemporaryFolder();

    @Test public void namesAndConflicts() throws Exception {
        for (String bad : new String[]{"code.lua", "../x.luac", "D:\\x.luac", "a/b.luac", ".luac", "\n"})
            assertThrows(IOException.class, () -> NewOutput.filename(bad, ".luac"));
        assertEquals("项目.luac", NewOutput.filename("项目", ".luac"));
        File old = root.newFile("old.luac");
        assertThrows(IOException.class, () -> NewOutput.publish(root.getRoot(), "old", ".luac", o -> o.write(10)));
        assertEquals(0, old.length());
        assertThrows(IOException.class, () -> NewOutput.publish(root.getRoot(), "same", ".zip", o -> {
            root.newFile("same.zip");
            o.write(1);
        }));
        assertEquals(0, new File(root.getRoot(), "same.zip").length());
    }

    @Test public void bundlesHaveOnlyIntendedEntries() throws Exception {
        for (boolean protect : new boolean[]{true, false}) {
            File file = NewOutput.publish(root.getRoot(), "pkg"+protect, ".zip",
                    out -> NewOutput.bundle(out,"a","private","info",protect ? "settings" : null, z -> z.write(1)));
            try (ZipFile zip = new ZipFile(file)) {
                assertEquals(3, zip.size());
                assertEquals(!protect, zip.getEntry("a_source.lua") != null);
                assertEquals(protect, zip.getEntry("encryption_info.txt") != null);
                assertEquals(1, zip.getEntry("a_compiled.luac").getSize());
            }
        }
    }

    @Test public void interruptedZipLeavesNoPartialOutput() throws Exception {
        assertThrows(IOException.class, () -> NewOutput.publish(root.getRoot(), "z", ".zip",
                out -> NewOutput.bundle(out, "a", "s", "i", null, z -> {
                    z.write(3);
                    throw new IOException("interrupted");
                })));
        assertEquals(0, root.getRoot().list().length);
    }
}
