package mituran.gglua.tool;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

import mituran.gglua.tool.storage.SafeFileWriter;

/** Project source, private crash recovery and user-visible backups have separate lifetimes. */
final class LuaDocument {
    static final int AUTO_LIMIT = 20;
    final File source;
    final File draft;
    final String key;
    private String saved;
    private String lastBackup;

    LuaDocument(File source, File privateDir) throws IOException {
        this.source = source;
        key = UUID.nameUUIDFromBytes(source.getCanonicalPath().getBytes(StandardCharsets.UTF_8)).toString();
        draft = new File(privateDir, "lua-drafts/" + key + ".lua");
        saved = read(source);
    }

    static String read(File file) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().decode(
                java.nio.ByteBuffer.wrap(Files.readAllBytes(file.toPath()))).toString();
    }

    String saved() {
        return saved;
    }

    boolean dirty(CharSequence content) {
        return !saved.contentEquals(content);
    }

    boolean save(String content) throws IOException {
        if (!dirty(content)) return false;
        if (!saved.equals(read(source))) throw new IOException("磁盘上的脚本已更改，请先另存为副本");
        write(source, content);
        saved = content;
        return true;
    }

    static void write(File file, String text) throws IOException {
        SafeFileWriter.writeAtomic(file, text.getBytes(StandardCharsets.UTF_8));
    }

    File[] history() {
        File[] entries = source.getParentFile().listFiles(file -> file.isFile()
                && file.getName().matches("code_(auto|backup)_\\d{8}_\\d{6}_\\d{3}\\.lua"));
        if (entries == null) return new File[0];
        Arrays.sort(entries, Comparator.comparingLong(File::lastModified).reversed());
        return entries;
    }

    File backup(String text, boolean manual) throws IOException {
        if (!manual && text.equals(lastBackup)) return null;
        File[] files = history();
        if (!manual && files.length > 0 && text.equals(read(files[0]))) {
            lastBackup = text;
            return null;
        }
        String prefix = manual ? "code_backup_" : "code_auto_";
        SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT);
        long time = System.currentTimeMillis();
        File file;
        do {
            file = new File(source.getParent(), prefix + format.format(new Date(time++)) + ".lua");
        } while (file.exists());
        write(file, text);
        lastBackup = text;
        int kept = 0;
        if (!manual) {
            for (File older : files) {
                if (older.getName().startsWith("code_auto_") && ++kept >= AUTO_LIMIT) {
                    Files.deleteIfExists(older.toPath());
                }
            }
        }
        return file;
    }

    static String compare(String current, String old) {
        if (current.equals(old)) return "与当前内容相同";
        String[] a = current.split("\n", -1), b = old.split("\n", -1);
        int first = 0, endA = a.length, endB = b.length;
        while (first < endA && first < endB && a[first].equals(b[first])) first++;
        while (endA > first && endB > first && a[endA - 1].equals(b[endB - 1])) {
            endA--;
            endB--;
        }
        StringBuilder out = new StringBuilder("从第 " + (first + 1) + " 行开始变化\n");
        appendRange(out, "当前", a, first, endA);
        appendRange(out, "历史版本", b, first, endB);
        return out.toString();
    }

    private static void appendRange(StringBuilder out, String title, String[] lines, int start, int end) {
        out.append('\n').append(title).append(" · ").append(end - start).append(" 行\n");
        for (int i = start; i < end && i < start + 80; i++) {
            out.append(i + 1).append("  ").append(lines[i]).append('\n');
        }
        if (end > start + 80) out.append("… 仅显示前 80 行\n");
    }
}
