package mituran.gglua.tool.cppstudio;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import mituran.gglua.tool.storage.SafeFileWriter;

/**
 * Per-project editor state. Drafts and backups live below the hidden .cpp-editor
 * directory, so they never become modules, headers or exported sources.
 */
final class CppEditorStorage {
    static final int MAX_AUTO_BACKUPS = 20;
    private static final long MAX_TEXT = 4L << 20;
    private static final String STATE_DIR = ".cpp-editor";

    static final class Backup {
        final File file;
        final boolean manual;
        final long time;

        Backup(File file, boolean manual, long time) {
            this.file = file;
            this.manual = manual;
            this.time = time;
        }
    }

    private final File projectDir;
    private final File source;
    private final File draftsDir;
    private final File backupsDir;
    private final String id;

    CppEditorStorage(File projectDir, File source) {
        this.projectDir = projectDir.getAbsoluteFile();
        this.source = source.getAbsoluteFile();
        File stateDir = new File(this.projectDir, STATE_DIR);
        draftsDir = new File(stateDir, "drafts");
        backupsDir = new File(stateDir, "backups");
        id = digest(this.source.getPath()).substring(0, 16);
    }

    File draftFile() {
        return new File(draftsDir, id + ".draft");
    }

    /** Returns null when there is no draft. Read failures are reported by exception. */
    String readDraft() throws IOException {
        File draft = draftFile();
        if (!draft.isFile()) return null;
        if (draft.length() > MAX_TEXT) throw new IOException("恢复草稿超过 4 MB");
        return new String(Files.readAllBytes(draft.toPath()), StandardCharsets.UTF_8);
    }

    void writeDraft(String content) throws IOException {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_TEXT) throw new IOException("内容超过 4 MB");
        SafeFileWriter.writeAtomic(draftFile(), bytes);
    }

    void deleteDraft() throws IOException {
        Files.deleteIfExists(draftFile().toPath());
    }

    File backup(String content, boolean manual) throws IOException {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_TEXT) throw new IOException("内容超过 4 MB");
        if (!backupsDir.isDirectory() && !backupsDir.mkdirs() && !backupsDir.isDirectory())
            throw new IOException("无法创建备份目录");
        String prefix = id + (manual ? "_manual_" : "_auto_");
        String suffix = source.getName().toLowerCase(Locale.ROOT).endsWith(".h") ? ".h" : ".cpp";
        long time = System.currentTimeMillis();
        File target;
        do {
            target = new File(backupsDir, prefix
                    + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(new Date(time++))
                    + suffix);
        } while (target.exists());
        SafeFileWriter.writeAtomic(target, bytes);
        if (!manual) pruneAutomaticBackups();
        return target;
    }

    private void pruneAutomaticBackups() {
        String prefix = id + "_auto_";
        List<File> automatic = new ArrayList<>();
        File[] files = backupsDir.listFiles();
        if (files == null) return;
        for (File file : files) if (file.getName().startsWith(prefix)) automatic.add(file);
        Collections.sort(automatic, (a, b) -> b.getName().compareTo(a.getName()));
        for (int i = MAX_AUTO_BACKUPS; i < automatic.size(); i++) {
            if (!automatic.get(i).delete()) automatic.get(i).deleteOnExit();
        }
    }

    /** Newest first; legacy or unrelated files in the project are never touched. */
    List<Backup> history() {
        List<Backup> result = new ArrayList<>();
        File[] files = backupsDir.listFiles();
        if (files == null) return result;
        String manualPrefix = id + "_manual_";
        String autoPrefix = id + "_auto_";
        for (File file : files) {
            if (!file.isFile()) continue;
            String name = file.getName();
            boolean manual = name.startsWith(manualPrefix);
            if (!manual && !name.startsWith(autoPrefix)) continue;
            if (!name.endsWith(".cpp") && !name.endsWith(".h")) continue;
            result.add(new Backup(file, manual, file.lastModified()));
        }
        Collections.sort(result, (a, b) -> {
            int byTime = Long.compare(b.time, a.time);
            return byTime != 0 ? byTime : b.file.getName().compareTo(a.file.getName());
        });
        return result;
    }

    /** A compact textual replacement for a full diff viewer. */
    static String compare(String current, String old) {
        return compare(current, old, "备份");
    }

    static String compareDraft(String current, String draft) {
        return compare(current, draft, "草稿");
    }

    private static String compare(String current, String old, String candidateLabel) {
        if (current.equals(old)) return "与当前内容相同";
        String[] a = current.split("\n", -1), b = old.split("\n", -1);
        int first = 0, endA = a.length, endB = b.length;
        while (first < endA && first < endB && a[first].equals(b[first])) first++;
        while (endA > first && endB > first && a[endA - 1].equals(b[endB - 1])) {
            endA--;
            endB--;
        }
        StringBuilder out = new StringBuilder("从第 ").append(first + 1).append(" 行开始变化\n");
        appendRange(out, "当前", a, first, endA);
        appendRange(out, candidateLabel, b, first, endB);
        return out.toString();
    }

    private static void appendRange(StringBuilder out, String title, String[] lines, int start, int end) {
        out.append('\n').append(title).append(" · ").append(end - start).append(" 行\n");
        for (int i = start; i < end && i < start + 60; i++) {
            out.append(i + 1).append("  ").append(lines[i]).append('\n');
        }
        if (end - start > 60) out.append("… 仅显示前 60 行\n");
    }

    private static String digest(String value) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            StringBuilder hex = new StringBuilder();
            for (byte b : sha.digest(value.getBytes(StandardCharsets.UTF_8)))
                hex.append(String.format(Locale.ROOT, "%02x", b & 255));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
