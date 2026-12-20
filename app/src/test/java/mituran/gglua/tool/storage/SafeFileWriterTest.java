package mituran.gglua.tool.storage;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SafeFileWriterTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void atomicallyReplacesExistingContent() throws Exception {
        File target = new File(temporaryFolder.getRoot(), "code.lua");
        Files.write(target.toPath(), "old content".getBytes(StandardCharsets.UTF_8));

        SafeFileWriter.writeAtomic(target, "new complete content".getBytes(StandardCharsets.UTF_8));

        assertEquals("new complete content", new String(Files.readAllBytes(target.toPath()),
                StandardCharsets.UTF_8));
        File[] leftovers = temporaryFolder.getRoot().listFiles(
                (dir, name) -> name.endsWith(".pending"));
        assertTrue(leftovers == null || leftovers.length == 0);
    }

    @Test
    public void copyFailureLeavesExistingTargetUntouched() throws Exception {
        File target = new File(temporaryFolder.getRoot(), "project.json");
        Files.write(target.toPath(), "keep this".getBytes(StandardCharsets.UTF_8));

        try {
            SafeFileWriter.copyAtomic(new File(temporaryFolder.getRoot(), "missing.json"), target);
            fail("copyAtomic should reject a missing source");
        } catch (IOException expected) {
            assertEquals("keep this", new String(Files.readAllBytes(target.toPath()),
                    StandardCharsets.UTF_8));
        }
    }

    @Test
    public void atomicallyCopiesBackupOverExistingTarget() throws Exception {
        File source = new File(temporaryFolder.getRoot(), "source.json");
        File target = new File(temporaryFolder.getRoot(), "backup.json");
        Files.write(source.toPath(), "new backup".getBytes(StandardCharsets.UTF_8));
        Files.write(target.toPath(), "old backup".getBytes(StandardCharsets.UTF_8));

        SafeFileWriter.copyAtomic(source, target);

        assertEquals("new backup", new String(Files.readAllBytes(target.toPath()),
                StandardCharsets.UTF_8));
    }

    @Test
    public void writesIntoParentDirectoryWhenItDoesNotExist() throws Exception {
        File target = new File(new File(temporaryFolder.getRoot(), "nested"), "code.cpp");

        SafeFileWriter.writeAtomic(target, "int main() {}".getBytes(StandardCharsets.UTF_8));

        assertTrue(target.isFile());
        assertEquals("int main() {}", new String(Files.readAllBytes(target.toPath()),
                StandardCharsets.UTF_8));
    }

    @Test
    public void streamsWithinLimitAndAtomicallyReplacesExistingContent() throws Exception {
        File target = new File(temporaryFolder.getRoot(), "header.h");
        Files.write(target.toPath(), "old header".getBytes(StandardCharsets.UTF_8));

        long written = SafeFileWriter.writeAtomic(target,
                new ByteArrayInputStream("new header".getBytes(StandardCharsets.UTF_8)), 32);

        assertEquals(10L, written);
        assertEquals("new header", new String(Files.readAllBytes(target.toPath()),
                StandardCharsets.UTF_8));
    }

    @Test
    public void streamOverLimitLeavesExistingTargetUntouched() throws Exception {
        File target = new File(temporaryFolder.getRoot(), "archive.zip");
        Files.write(target.toPath(), "keep original".getBytes(StandardCharsets.UTF_8));

        try {
            SafeFileWriter.writeAtomic(target,
                    new ByteArrayInputStream("too large".getBytes(StandardCharsets.UTF_8)), 4);
            fail("writeAtomic should reject a stream above its size limit");
        } catch (IOException expected) {
            assertEquals("keep original", new String(Files.readAllBytes(target.toPath()),
                    StandardCharsets.UTF_8));
        }
    }
}
