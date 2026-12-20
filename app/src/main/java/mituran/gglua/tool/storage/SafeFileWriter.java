package mituran.gglua.tool.storage;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.nio.file.Files;

/** Writes a complete sibling temp file before atomically replacing the destination. */
public final class SafeFileWriter {
    private SafeFileWriter() {}

    public static void writeAtomic(File target, byte[] content) throws IOException {
        if (target == null || content == null) throw new IOException("目标文件或内容为空");
        writeAtomic(target, new java.io.ByteArrayInputStream(content), content.length);
    }

    /**
     * Streams into a sibling temp file, enforcing a size limit before replacing the target.
     * The caller retains ownership of the input stream.
     */
    public static long writeAtomic(File target, InputStream content, long maxBytes) throws IOException {
        if (target == null || content == null) throw new IOException("目标文件或内容为空");
        if (maxBytes < 0) throw new IOException("文件大小限制无效");
        File absoluteTarget = target.getAbsoluteFile();
        File parent = absoluteTarget.getParentFile();
        if (parent == null) throw new IOException("目标文件没有父目录");
        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("无法创建目标目录");
        }

        File temp = File.createTempFile("." + safePrefix(absoluteTarget.getName()),
                ".pending", parent);
        boolean replaced = false;
        long bytesWritten = 0;
        try {
            try (FileOutputStream output = new FileOutputStream(temp)) {
                byte[] buffer = new byte[16 * 1024];
                int length;
                while ((length = content.read(buffer)) != -1) {
                    if (bytesWritten > maxBytes - length) {
                        throw new IOException("文件超过允许大小");
                    }
                    output.write(buffer, 0, length);
                    bytesWritten += length;
                }
                output.flush();
                output.getFD().sync();
            }
            moveAtomic(temp, absoluteTarget);
            replaced = true;
        } finally {
            if (!replaced && temp.exists() && !temp.delete()) {
                temp.deleteOnExit();
            }
        }
        return bytesWritten;
    }

    public static void copyAtomic(File source, File target) throws IOException {
        if (target == null) throw new IOException("目标文件为空");
        if (source == null || !source.isFile()) throw new IOException("源文件不存在");
        File absoluteTarget = target.getAbsoluteFile();
        File parent = absoluteTarget.getParentFile();
        if (parent == null) throw new IOException("目标文件没有父目录");
        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("无法创建目标目录");
        }

        File temp = File.createTempFile("." + safePrefix(absoluteTarget.getName()),
                ".pending", parent);
        boolean replaced = false;
        try {
            try (FileInputStream input = new FileInputStream(source);
                 FileOutputStream output = new FileOutputStream(temp)) {
                byte[] buffer = new byte[16 * 1024];
                int length;
                while ((length = input.read(buffer)) != -1) {
                    output.write(buffer, 0, length);
                }
                output.flush();
                output.getFD().sync();
            }
            moveAtomic(temp, absoluteTarget);
            replaced = true;
        } finally {
            if (!replaced && temp.exists() && !temp.delete()) {
                temp.deleteOnExit();
            }
        }
    }

    private static void moveAtomic(File temp, File target) throws IOException {
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException error) {
            throw new IOException("存储不支持安全替换，原文件保持不变", error);
        }
    }

    private static String safePrefix(String name) {
        String prefix = name == null ? "file" : name.replaceAll("[^A-Za-z0-9._-]", "_");
        while (prefix.length() < 3) prefix += "_";
        return prefix;
    }
}
