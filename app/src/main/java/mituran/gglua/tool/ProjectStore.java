package mituran.gglua.tool;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import mituran.gglua.tool.storage.SafeFileWriter;

/** Project directories, local identity, and reversible moves on the same volume. */
final class ProjectStore {
    static final String ID = ".gg-id", HISTORY = ".gg-history", OPENED = ".gg-opened";
    final File projects, trash, exports;

    ProjectStore(File home) {
        projects = new File(home, "project");
        trash = new File(home, "recycle");
        exports = new File(home, "export");
    }

    static void ensure(File dir) throws IOException {
        if ((!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) || Files.isSymbolicLink(dir.toPath()))
            throw new IOException("无法使用目录 " + dir.getName());
    }

    static File child(File parent, String name) throws IOException {
        if (name == null || name.trim().isEmpty() || name.startsWith(".") || !name.equals(name.trim())
                || name.matches("(?s).*[\\\\/:*?\"<>|\\p{Cntrl}].*")
                || name.getBytes(StandardCharsets.UTF_8).length > 255)
            throw new IOException("请使用有效的名称，不含路径或特殊符号");
        File result = new File(parent, name);
        if (Files.isSymbolicLink(result.toPath()) || !parent.getCanonicalFile().equals(result.getCanonicalFile().getParentFile()))
            throw new IOException("目标路径无效");
        return result;
    }

    static File available(File root, String name) throws IOException {
        File target = child(root, name);
        for (int i = 1; target.exists(); i++) target = child(root, name + "_" + i);
        return target;
    }

    static String key(File project) throws IOException {
        File marker = new File(project, ID);
        if (marker.isFile()) {
            if (marker.length() != 36 || Files.isSymbolicLink(marker.toPath())) throw new IOException("项目标识损坏");
            String id = LuaDocument.read(marker);
            if (!id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) throw new IOException("项目标识无效");
            return id;
        }
        // Old editor versions used the canonical entry path for drafts and cursor positions.
        String path = new File(project, "code.lua").getCanonicalPath();
        return UUID.nameUUIDFromBytes(path.getBytes(StandardCharsets.UTF_8)).toString();
    }

    static void setKey(File project, String key) throws IOException {
        SafeFileWriter.writeAtomic(new File(project, ID), key.getBytes(StandardCharsets.UTF_8));
    }

    private void checkProject(File source) throws IOException {
        if (!source.isDirectory() || !child(projects, source.getName()).equals(source))
            throw new IOException("项目目录无效，请刷新");
        if (!new File(source, ID).exists()) setKey(source, key(source));
    }

    interface Populate { void write(File staging) throws Exception; }

    File create(String name, Populate populate) throws Exception {
        ensure(projects);
        File target = child(projects, name);
        if (target.exists()) throw new IOException("同名项目已存在");
        File temp = Files.createTempDirectory(projects.toPath(), ".project-").toFile();
        try {
            populate.write(temp);
            setKey(temp, UUID.randomUUID().toString());
            Files.move(temp.toPath(), target.toPath());
            return target;
        } finally {
            cleanup(temp);
        }
    }

    File rename(File source, String name) throws IOException {
        checkProject(source);
        File dest = child(projects, name);
        if (dest.exists()) throw new IOException("同名项目已存在");
        Files.move(source.toPath(), dest.toPath());
        return dest;
    }

    File recycle(File source) throws IOException {
        checkProject(source);
        ensure(trash);
        File bucket = Files.createTempDirectory(trash.toPath(), "item-").toFile();
        File dest = new File(bucket, source.getName());
        try {
            Files.move(source.toPath(), dest.toPath());
            return dest;
        } catch (IOException e) {
            bucket.delete();
            throw e;
        }
    }

    List<File> recycled() throws IOException {
        List<File> items = new ArrayList<>();
        if (trash.exists()) {
            ensure(trash);
            for (File bucket : children(trash)) {
                if (!bucket.getName().startsWith("item-") || !bucket.isDirectory()) continue;
                for (File file : children(bucket)) if (file.isDirectory()) items.add(file);
            }
        }
        items.sort(Comparator.comparingLong((File f) -> f.getParentFile().lastModified()).reversed());
        return items;
    }

    private void checkRecycled(File source) throws IOException {
        File bucket = source.getParentFile();
        if (!trash.equals(bucket.getParentFile()) || !bucket.getName().startsWith("item-")
                || Files.isSymbolicLink(bucket.toPath()) || Files.isSymbolicLink(trash.toPath())
                || !child(bucket, source.getName()).isDirectory()) throw new IOException("回收站项目已变更");
    }

    File restore(File source) throws IOException {
        checkRecycled(source);
        ensure(projects);
        File target = available(projects, source.getName());
        Files.move(source.toPath(), target.toPath());
        source.getParentFile().delete();
        return target;
    }

    void purge(File source) throws IOException {
        checkRecycled(source);
        removeTree(source);
        source.getParentFile().delete();
    }

    static File[] children(File dir) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) throw new IOException("无法读取 " + dir.getName());
        for (File file : files) if (Files.isSymbolicLink(file.toPath()))
            throw new IOException("项目含符号链接 " + file.getName());
        return files;
    }

    static void cleanup(File file) {
        try { removeTree(file); } catch (IOException ignored) { /* best effort for private staging */ }
    }

    static void removeTree(File file) throws IOException {
        if (!Files.isSymbolicLink(file.toPath()) && file.isDirectory())
            for (File child : children(file)) removeTree(child);
        Files.deleteIfExists(file.toPath());
    }
}
