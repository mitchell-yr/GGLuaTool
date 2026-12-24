package mituran.gglua.tool;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import mituran.gglua.tool.storage.SafeFileWriter;

/** One project per ZIP. Staging and editor-local identity never cross the import boundary. */
final class ProjectArchive {
    static final long MAX_ZIP = 256L << 20, MAX_UNPACKED = 1024L << 20;
    static final int MAX_ENTRIES = 10000;
    enum Mode { BACKUP, SHARE, SNAPSHOT }

    static boolean backup(String name) {
        return name.matches("code_(backup|auto)_.*\\.(lua|cpp|json)");
    }

    static boolean include(String path, Mode mode) {
        String name = new File(path).getName();
        if (name.equals(ProjectStore.ID) || name.equals(ProjectStore.OPENED)
                || name.endsWith(".pending") || name.equals("temp_compiled.luac")) return false;
        if (mode == Mode.BACKUP) return true;
        if (backup(name) || name.equals(ProjectStore.HISTORY) || name.equals(".module-backups")) return false;
        if (mode == Mode.SNAPSHOT) return true;
        return path.equals("project_info.json") || path.equals("code.lua") || path.equals("code.cpp")
                || path.equals("code.json") || path.equals("modules")
                || path.equals("cpp_project.json") || path.equals("src") || path.startsWith("src/")
                || path.equals("include") || path.startsWith("include/")
                || path.equals("artifacts") || path.startsWith("artifacts/")
                || (path.startsWith("modules/") && name.endsWith(".lua") && !name.startsWith("."));
    }

    interface Visit { void accept(File file, String relative) throws IOException; }

    static void walk(File source, Mode mode, Visit visit) throws IOException {
        walk(source, mode, "", visit, 0);
    }

    private static void walk(File dir, Mode mode, String prefix, Visit visit, int depth) throws IOException {
        if (depth > 128) throw new IOException("项目目录层级过深");
        for (File child : ProjectStore.children(dir)) {
             if (mode == Mode.SHARE && child.isHidden()) continue;
            String path = prefix + child.getName();
            if (!include(path, mode)) continue;
            visit.accept(child, path);
            if (child.isDirectory()) walk(child, mode, path + "/", visit, depth + 1);
        }
    }

    static void copy(File project, File dest, Mode mode) throws IOException {
        walk(project, mode, (file, relative) -> {
            File output = new File(dest, relative);
            if (file.isDirectory()) ProjectStore.ensure(output);
            else SafeFileWriter.copyAtomic(file, output);
        });
    }

    static File pack(File project, File folder, Mode mode) throws IOException {
        ProjectStore.ensure(folder);
        String stem = project.getName() + (mode == Mode.SHARE ? "_分享_" : "_备份_");
        String name = stem + System.currentTimeMillis() + ".zip";
        if (!new File(project,"project_info.json").isFile()) throw new IOException("项目信息丢失");
        return NewOutput.publish(folder, name, ".zip", MAX_ZIP, out -> {
            int[] count = {0};
            long[] size = {0};
            try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(out))) {
                walk(project, mode, (file, path) -> {
                    String entry = project.getName() + "/" + path + (file.isDirectory() ? "/" : "");
                    if (++count[0] > MAX_ENTRIES || entry.length() > 4096 || entry.contains("\\"))
                        throw new IOException("项目条目数量或路径超出导入限制");
                    zip.putNextEntry(new ZipEntry(entry));
                    if (file.isFile()) {
                        size[0] += Files.copy(file.toPath(), zip);
                        if (size[0] > MAX_UNPACKED) throw new IOException("项目超过解压限制");
                    }
                    zip.closeEntry();
                });
            }

        });
    }

    static File extract(File archive, File dest) throws IOException {
        if (archive.length() > MAX_ZIP) throw new IOException("压缩包超过 256 MiB");
        int count = 0;
        long total = 0;
        String root = dest.getCanonicalPath() + File.separator;
        Set<String> seen = new HashSet<>();
        try (ZipFile zip = new ZipFile(archive)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            byte[] buffer = new byte[16384];
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String path = entry.getName();
                if (++count > MAX_ENTRIES) throw new IOException("项目文件数量超过限制");
                if (path.isEmpty() || path.length() > 4096 || path.startsWith("/") || path.contains("\\")
                        || path.indexOf('\0') >= 0 || path.matches("^[A-Za-z]:.*"))
                    throw new IOException("压缩包包含无效路径");
                String[] parts = path.split("/");
                if (parts.length > 129) throw new IOException("层级过深");
                for (String part : parts)
                    if (part.isEmpty() || part.equals(".") || part.equals("..")) throw new IOException("无效的目录层级");
                File file = new File(dest, path);
                String canonical = file.getCanonicalPath();
                if (!canonical.startsWith(root) || !seen.add(canonical)) throw new IOException("无效或重复路径");
                if (entry.isDirectory()) {
                    if (entry.getSize() != 0) throw new IOException("无效目录");
                    ProjectStore.ensure(file);
                    continue;
                }
                ProjectStore.ensure(file.getParentFile());
                if (!file.createNewFile()) throw new IOException("同名文件冲突");
                CRC32 crc = new CRC32();
                long size = 0;
                try (InputStream in = zip.getInputStream(entry); FileOutputStream output = new FileOutputStream(file)) {
                    for (int n; (n = in.read(buffer)) != -1;) {
                        if ((total += n) > MAX_UNPACKED) throw new IOException("解压超过 1 GiB");
                        size += n;
                        crc.update(buffer, 0, n);
                        output.write(buffer, 0, n);
                    }
                }
                if (size != entry.getSize() || crc.getValue() != entry.getCrc()) throw new IOException("项目文件损坏");
            }
        }
        File[] roots = ProjectStore.children(dest);
        if (roots.length != 1 || !roots[0].isDirectory() || !new File(roots[0],"project_info.json").isFile())
            throw new IOException("请选择包含单个项目的 ZIP");
        return roots[0];
    }
}
