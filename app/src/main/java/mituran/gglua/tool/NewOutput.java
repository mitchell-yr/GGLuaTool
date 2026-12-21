package mituran.gglua.tool;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Complete in a sibling file, then publish without replacing existing work. */
final class NewOutput {
    interface Writer { void write(OutputStream out) throws IOException; }

    static String filename(String input, String suffix) throws IOException {
        String name = input.trim();
        if (name.isEmpty() || name.startsWith(".") || name.matches("(?s).*[\\\\/:*?\"<>|\\p{Cntrl}].*"))
            throw new IOException("请填写有效文件名，不含路径和特殊符号");
        if (!name.contains(".")) name += suffix;
        if (!name.toLowerCase(Locale.ROOT).endsWith(suffix))
            throw new IOException("文件名需以 " + suffix + " 结尾");
        if (name.getBytes(StandardCharsets.UTF_8).length > 255) throw new IOException("文件名过长");
        return name;
    }

    static File publish(File directory, String name, String suffix, Writer writer) throws IOException {
        return publish(directory, name, suffix, Long.MAX_VALUE, writer);
    }

    static File publish(File directory, String name, String suffix, long limit, Writer writer) throws IOException {
        File target = new File(directory, filename(name, suffix));
        if (!directory.isDirectory()) throw new IOException("输出目录不存在");
        if (target.exists()) throw new IOException("同名文件已存在，请更改文件名");
        File temp = File.createTempFile(".publish-", ".pending", directory);
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                writer.write(new FilterOutputStream(out) {
                    @Override public void write(byte[] b, int off, int len) throws IOException {
                        out.write(b, off, len);
                    }
                    @Override public void close() throws IOException { flush(); }
                });
                out.getFD().sync();
            }
            if (temp.length() == 0) throw new IOException("没有生成文件内容");
            if (temp.length() > limit) throw new IOException("压缩包超出可导入大小");
            Files.move(temp.toPath(), target.toPath());
            return target;
        } finally {
            Files.deleteIfExists(temp.toPath());
        }
    }

    static void bundle(OutputStream out, String base, String source, String info, String settings,
                       Writer bytecode) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry(base + "_compiled.luac"));
            bytecode.write(zip);
            zip.closeEntry();
            if (settings == null) entry(zip, base + "_source.lua", source);
            else entry(zip, "encryption_info.txt", settings);
            entry(zip, "README.txt", info);
        }
    }

    private static void entry(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
