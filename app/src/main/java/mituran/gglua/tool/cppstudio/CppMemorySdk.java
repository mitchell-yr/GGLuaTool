package mituran.gglua.tool.cppstudio;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import mituran.gglua.tool.storage.SafeFileWriter;

/** Installs the in-process memory headers and two editable real-write C++ templates. */
final class CppMemorySdk {
    private CppMemorySdk() {}
    static final String SCRIPT = "ggtool.h";

    static final class UpdatePlan {
        final int previousVersion;
        final int nextVersion;
        final int addedLines;
        final int removedLines;
        final String backupName;
        UpdatePlan(int previousVersion, int nextVersion, int addedLines, int removedLines, String backupName) {
            this.previousVersion = previousVersion; this.nextVersion = nextVersion;
            this.addedLines = addedLines; this.removedLines = removedLines; this.backupName = backupName;
        }
        String summary() {
            return "项目副本 API v" + (previousVersion < 0 ? "未知" : previousVersion)
                    + " → 内置 API v" + nextVersion + "\n"
                    + "新增 " + addedLines + " 行，移除 " + removedLines + " 行\n"
                    + "更新前备份为 include/" + backupName;
        }
    }

    private static int apiVersion(byte[] data) {
        String content = new String(data, StandardCharsets.UTF_8);
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "kApiVersion\\s*=\\s*([0-9]+)").matcher(content);
        if (!matcher.find()) return -1;
        try { return Integer.parseInt(matcher.group(1)); } catch (NumberFormatException invalid) { return -1; }
    }

    /**
     * Describes an explicit SDK copy update without touching files. Existing project
     * headers are never updated implicitly; callers must show this plan and confirm.
     */
    static UpdatePlan planScriptHeaderUpdate(CppProject project, byte[] data) throws IOException {
        Path target = new File(project.includeDir, SCRIPT).toPath();
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("项目没有 ggtool.h");
        byte[] old = Files.readAllBytes(target);
        if (java.util.Arrays.equals(old, data)) throw new IOException("项目副本已是最新内置版本");
        int previous = apiVersion(old), next = apiVersion(data);
        if (next < 0) throw new IOException("内置 ggtool.h 缺少 API 版本标记");
        java.util.Set<String> oldLines = new java.util.HashSet<>(java.util.Arrays.asList(
                new String(old, StandardCharsets.UTF_8).split("\\n", -1)));
        java.util.Set<String> newLines = new java.util.HashSet<>(java.util.Arrays.asList(
                new String(data, StandardCharsets.UTF_8).split("\\n", -1)));
        int added = 0, removed = 0;
        for (String line : newLines) if (!oldLines.contains(line)) added++;
        for (String line : oldLines) if (!newLines.contains(line)) removed++;
        String backup = SCRIPT + ".v" + (previous < 0 ? "unknown" : previous) + ".bak";
        return new UpdatePlan(previous, next, added, removed, backup);
    }

    /** Backs up the previous copy, then atomically replaces only include/ggtool.h. */
    static UpdatePlan updateScriptHeader(CppProject project, byte[] data) throws IOException {
        UpdatePlan plan = planScriptHeaderUpdate(project, data);
        File old = new File(project.includeDir, SCRIPT);
        File backup = new File(project.includeDir, plan.backupName);
        if (backup.exists()) throw new IOException("备份文件 include/" + plan.backupName
                + " 已存在，请先移走它，未更新 SDK");
        byte[] previous = Files.readAllBytes(old.toPath());
        SafeFileWriter.writeAtomic(backup, previous);
        SafeFileWriter.writeAtomic(old, data);
        return plan;
    }

    static CppProject.Module addMinimal(Context context, CppProject project, String name) throws Exception {
        byte[] source = asset(context, "cpp_sdk/examples/minimal.cpp");
        return CppRecipeFiles.save(project, name, new String(source, StandardCharsets.UTF_8),
                null, null, scriptHeader(context));
    }

    static void requireScriptHeader(CppProject project) throws IOException {
        requireScriptHeader(project, 1);
    }

    static void requireScriptHeader(CppProject project, int minimumVersion) throws IOException {
        File header = new File(project.includeDir, SCRIPT);
        if (!Files.isRegularFile(header.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("缺少 ggtool.h，请先添加脚本 SDK");
        String content = CppProject.readText(header);
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "kApiVersion\\s*=\\s*([0-9]+)").matcher(content);
        if (!matcher.find()) throw new IOException("项目 ggtool.h 缺少 API 版本标记，请备份后更新 SDK 副本");
        try {
            if (Integer.parseInt(matcher.group(1)) < minimumVersion)
                throw new IOException("此配方需要 ggtool.h API v" + minimumVersion
                        + " 或更新版本，请备份后更新 SDK 副本");
        } catch (NumberFormatException error) {
            throw new IOException("项目 ggtool.h API 版本无效，请备份后更新 SDK 副本");
        }
    }
    static CppProject.Module addPreview(Context context, CppProject project, String name) throws Exception {
        requireScriptHeader(project);
        for (String header : new String[]{SCRIPT, "ggui.h"}) {
            Path path = new File(project.includeDir, header).toPath();
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) == 0)
                throw new IOException("请先检查 include/" + header);
        }
        byte[] source = asset(context, "cpp_sdk/examples/ui_preview.cpp");
        return project.addSourceModule(name, new String(source, StandardCharsets.UTF_8));
    }

    static boolean installScriptHeader(Context context, CppProject project) throws Exception {
        return installScriptHeader(project, scriptHeader(context));
    }

    static byte[] scriptHeader(Context context) throws Exception {
        return asset(context, "cpp_sdk/" + SCRIPT);
    }

    /** Explicit opt-in. Never replace a project's SDK, including edited or older copies. */
    static boolean installScriptHeader(CppProject project, byte[] data) throws IOException {
        Path target = new File(project.includeDir, SCRIPT).toPath();
        if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) return false;
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("ggtool.h 路径已被占用");
        if (!Files.isRegularFile(new File(project.includeDir, "ggui.h").toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("缺少 ggui.h，请重新打开项目");
        boolean hasSource = false;
        for (CppProject.Module module : project.modules) {
            if (!module.hasSource()) continue;
            hasSource = true;
            CppBuildInputs.pack(project, module, data);
        }
        if (!hasSource) CppBuildInputs.pack(project, null, data);
        Path temp = Files.createTempFile(project.includeDir.toPath(), "ggtool-", ".pending");
        try {
            Files.write(temp, data);
            Files.move(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
        return true;
    }

    static void ensureHeader(Context context, CppProject project) throws Exception {
        ensureHeader(context, project, "ggmemory.h");
        ensureHeader(context, project, "ggui.h");
    }

    private static void ensureHeader(Context context, CppProject project, String name) throws Exception {
        File target = new File(project.includeDir, name);
        if (target.isFile()) return;
        byte[] header = asset(context, "cpp_sdk/" + name);
        CppProject.writeText(target, new String(header, StandardCharsets.UTF_8));
    }

    static void addTemplates(Context context, CppProject project) throws Exception {
        ensureHeader(context, project);
        String sourceA = new String(asset(context, "cpp_sdk/examples/search_refine_write.cpp"), StandardCharsets.UTF_8);
        String sourceB = new String(asset(context, "cpp_sdk/examples/base_offset_write.cpp"), StandardCharsets.UTF_8);
        CppProject.Module a = project.addSourceModule("模板1 · 搜索改善修改");
        CppProject.writeText(project.source(a), sourceA);
        a.intervalMs = 0;
        CppProject.Module b = project.addSourceModule("模板2 · 基址偏移修改");
        CppProject.writeText(project.source(b), sourceB);
        b.intervalMs = 0;
        project.save();
    }

    private static byte[] asset(Context context, String name) throws Exception {
        try (InputStream input = context.getAssets().open(name)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = input.read(buffer)) != -1; ) {
                if (output.size() + n > 1024 * 1024) throw new Exception("内置 C++ SDK 文件过大");
                output.write(buffer, 0, n);
            }
            return output.toByteArray();
        }
    }
}
