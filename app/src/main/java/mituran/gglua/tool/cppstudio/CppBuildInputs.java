package mituran.gglua.tool.cppstudio;

import com.ggtool.clang.plugin.api.CompilerApi;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** The zip and its build identifier always use the same bytes, including shared headers. */
final class CppBuildInputs {
    static final String PREFIX = "inputs-v1:";
    private static final String ENTRY = "src/plugin.cpp";
    final byte[] zip;
    final String digest;

    private CppBuildInputs(byte[] zip, String digest) {
        this.zip = zip;
        this.digest = digest;
    }

    static CppBuildInputs pack(CppProject project, CppProject.Module module) throws IOException {
        if (module == null) throw new IOException("缺少编译模块");
        return pack(project, module, null);
    }

    /** An installation dry run includes the proposed header without touching the project. */
    static CppBuildInputs pack(CppProject project, CppProject.Module module, byte[] proposedSdk)
            throws IOException {
        return pack(project, module, proposedSdk, null, null);
    }

    /**
     * A dry run may propose the script header, the separate search header, or both.
     * Missing headers are only counted here; nothing is written to the project.
     */
    static CppBuildInputs pack(CppProject project, CppProject.Module module, byte[] proposedSdk,
                               byte[] proposedSearchSdk) throws IOException {
        return pack(project, module, proposedSdk, proposedSearchSdk, null);
    }

    /**
     * A dry run may propose any combination of ggtool.h, ggsearch.h and gghost.h.
     * Missing headers are only counted here; nothing is written to the project.
     */
    static CppBuildInputs pack(CppProject project, CppProject.Module module, byte[] proposedSdk,
                               byte[] proposedSearchSdk, byte[] proposedHostSdk) throws IOException {
        File[] headers = project.headerFiles();
        checkCount(headers.length + (proposedSdk == null ? 0 : 1)
                + (proposedSearchSdk == null ? 0 : 1) + (proposedHostSdk == null ? 0 : 1));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        String digest;
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            CppBuildInputs.Writer writer = new Writer(zip);
            byte[] source = writer.source(project, module);
            byte[] shared = writer.headers(project, headers, proposedSdk, proposedSearchSdk, proposedHostSdk);
            digest = combine(shared, source);
        }
        if (bytes.size() > CompilerApi.MAX_ZIP_BYTES) throw new IOException("源码压缩包超过编译限制");
        return new CppBuildInputs(bytes.toByteArray(), digest);
    }

    static void checkCount(int headers) throws IOException {
        if (headers + 1 > CompilerApi.MAX_ENTRIES)
            throw new IOException("入口与头文件共 " + (headers + 1) + " 项，最多 " + CompilerApi.MAX_ENTRIES + " 项");
    }

    // One instance per list refresh. Never reuse the header snapshot after a refresh.
    static final class Status {
        private final File[] files;
        private byte[] shared;
        private long size;
        private boolean failed;

        Status(File[] files) { this.files = files; }

        void readHeaders(CppProject project) {
            if (shared != null || failed) return;
            Writer headers = new Writer(null);
            try {
                File[] list = files == null ? project.headerFiles() : files;
                checkCount(list.length);
                shared = headers.headers(project, list, null, null, null);
                size = headers.total;
            } catch (IOException | SecurityException e) {
                failed = true;
            }
        }

        String current(CppProject project, CppProject.Module module) throws IOException {
            readHeaders(project);
            if (failed) throw new IOException("无法校验头文件");
            Writer input = new Writer(null);
            input.total = size;
            return combine(shared, input.source(project, module));
        }
    }

    private static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static String combine(byte[] shared, byte[] source) {
        MessageDigest digest = sha();
        digest.update(shared);
        StringBuilder hex = new StringBuilder(PREFIX);
        for (byte b : digest.digest(source))
            hex.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        return hex.toString();
    }

    private static final class Writer {
        final ZipOutputStream zip; // null for a status-only calculation
        final byte[] buffer = new byte[16384];
        long total;

        Writer(ZipOutputStream zip) { this.zip = zip; }

        byte[] source(CppProject project, CppProject.Module module) throws IOException {
            MessageDigest digest = sha();
            if (module == null) {
                // Dry run for an empty or import-only project.
                add(digest, ENTRY, new ByteArrayInputStream(new byte[0]), 0);
            } else {
                if (!module.hasSource()) throw new IOException("该模块没有关联源码");
                project.validateSource(module.source);
                File source = project.source(module);
                checkInputPath(project.srcDir, source);
                if (source.length() > CompilerApi.MAX_SOURCE_BYTES) throw new IOException("入口源码过大");
                file(digest, ENTRY, source);
            }
            return digest.digest();
        }

        byte[] headers(CppProject project, File[] files, byte[] proposedSdk, byte[] proposedSearchSdk,
                       byte[] proposedHostSdk) throws IOException {
            MessageDigest digest = sha();
            Map<String, File> ordered = new TreeMap<>();
            Map<String, byte[]> proposed = new TreeMap<>();
            for (File file : files) {
                String name = checkInputPath(project.includeDir, file).toString().replace(File.separatorChar, '/');
                if (name.contains("\\") || ordered.put("include/" + name, file) != null)
                    throw new IOException("头文件路径无效：" + name);
            }
            if (proposedSdk != null) {
                String name = "include/" + CppMemorySdk.SCRIPT;
                if (ordered.containsKey(name)) throw new IOException("ggtool.h 已存在");
                ordered.put(name, null);
                proposed.put(name, proposedSdk);
            }
            if (proposedSearchSdk != null) {
                String name = "include/" + CppMemorySdk.SEARCH_SCRIPT;
                if (ordered.containsKey(name)) throw new IOException("ggsearch.h 已存在");
                ordered.put(name, null);
                proposed.put(name, proposedSearchSdk);
            }
            if (proposedHostSdk != null) {
                String name = "include/" + CppMemorySdk.HOST_SCRIPT;
                if (ordered.containsKey(name)) throw new IOException("gghost.h 已存在");
                ordered.put(name, null);
                proposed.put(name, proposedHostSdk);
            }
            for (Map.Entry<String, File> entry : ordered.entrySet()) {
                if (entry.getValue() == null) {
                    byte[] bytes = proposed.get(entry.getKey());
                    add(digest, entry.getKey(), new ByteArrayInputStream(bytes), bytes.length);
                } else file(digest, entry.getKey(), entry.getValue());
            }
            return digest.digest();
        }

        // A module or a list-refresh snapshot may outlive its original directory tree.
        private static Path checkInputPath(File directory, File file) throws IOException {
            Path root = directory.toPath();
            Path path = file.toPath();
            if (!path.startsWith(root) || path.equals(root) || !path.equals(path.normalize()))
                throw new IOException("编译输入路径无效：" + file.getName());
            for (Path parent = path.getParent(); ; parent = parent.getParent()) {
                if (Files.isSymbolicLink(parent)) throw new IOException("编译输入目录含符号链接");
                if (parent.equals(root)) break;
            }
            return root.relativize(path);
        }

        void file(MessageDigest digest, String name, File file) throws IOException {
            if (!file.isFile() || Files.isSymbolicLink(file.toPath()))
                throw new IOException("编译输入不可用：" + name);
            try (InputStream in = new FileInputStream(file)) {
                add(digest, name, in, file.length());
            }
        }

        void add(MessageDigest digest, String name, InputStream in, long size) throws IOException {
            if (size > CompilerApi.MAX_EXPANDED_BYTES - total) throw new IOException("源码与头文件超过编译包限制");
            total += size;
            byte[] path = name.getBytes(StandardCharsets.UTF_8);
            digest.update(ByteBuffer.allocate(4).putInt(path.length).array());
            digest.update(path);
            digest.update(ByteBuffer.allocate(8).putLong(size).array());
            if (zip != null) zip.putNextEntry(new ZipEntry(name));
            long read = 0;
            for (int n; (n = in.read(buffer)) != -1; ) {
                read += n;
                if (read > size) throw new IOException("读取期间文件已改变：" + name);
                digest.update(buffer, 0, n);
                if (zip != null) zip.write(buffer, 0, n);
            }
            if (read != size) throw new IOException("读取期间文件已改变：" + name);
            if (zip != null) zip.closeEntry();
        }
    }
}
