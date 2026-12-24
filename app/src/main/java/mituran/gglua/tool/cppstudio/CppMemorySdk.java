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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import mituran.gglua.tool.storage.SafeFileWriter;

/** Installs the in-process memory headers and two editable real-write C++ templates. */
final class CppMemorySdk {
    private CppMemorySdk() {}
    static final String SCRIPT = "ggtool.h";
    static final String SEARCH_SCRIPT = "ggsearch.h";
    static final String HOST_SCRIPT = "gghost.h";
    private static final Pattern SEARCH_INCLUDE = Pattern.compile(
            "#\\s*include\\s*[\"<]\\s*ggsearch\\.h\\s*[\">]");
    private static final Pattern HOST_INCLUDE = Pattern.compile(
            "#\\s*include\\s*[\"<]\\s*gghost\\.h\\s*[\">]");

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

    /** One file in an explicit SDK copy update; a null backupName means a new file. */
    static final class HeaderUpdate {
        final String name;
        final int previousVersion;
        final int nextVersion;
        final int addedLines;
        final int removedLines;
        final String backupName;
        HeaderUpdate(String name, int previousVersion, int nextVersion,
                     int addedLines, int removedLines, String backupName) {
            this.name = name; this.previousVersion = previousVersion; this.nextVersion = nextVersion;
            this.addedLines = addedLines; this.removedLines = removedLines;
            this.backupName = backupName;
        }
        boolean isNewFile() { return backupName == null; }
        String summary() {
            if (backupName == null)
                return "新建 include/" + name + "（内置 API v" + nextVersion + "）\n"
                        + "新增 " + addedLines + " 行";
            return "更新 include/" + name + "：项目副本 API v"
                    + (previousVersion < 0 ? "未知" : previousVersion)
                    + " → 内置 API v" + nextVersion + "\n"
                    + "新增 " + addedLines + " 行，移除 " + removedLines + " 行\n"
                    + "更新前备份为 include/" + backupName;
        }
    }

    /** Per-file plan for updating the script header and/or the separate search header. */
    static final class SdkUpdatePlan {
        final HeaderUpdate script;
        final HeaderUpdate search;
        final HeaderUpdate host;
        final List<HeaderUpdate> updates;
        SdkUpdatePlan(HeaderUpdate script, HeaderUpdate search, HeaderUpdate host,
                      List<HeaderUpdate> updates) {
            this.script = script;
            this.search = search;
            this.host = host;
            this.updates = Collections.unmodifiableList(new ArrayList<>(updates));
        }
        boolean isEmpty() { return updates.isEmpty(); }
        String summary() {
            if (updates.isEmpty()) return "项目 SDK 副本已是最新内置版本";
            StringBuilder result = new StringBuilder();
            for (HeaderUpdate update : updates) {
                if (result.length() > 0) result.append("\n\n");
                result.append(update.summary());
            }
            return result.toString();
        }
    }

    /**
     * Receipt for headers installed by one recipe save. Rollback removes only files
     * written by that save whose bytes are still exactly the installed copy.
     */
    static final class InstalledHeaders {
        private final CppProject project;
        private final byte[] scriptSdk;
        private final byte[] searchSdk;
        private final byte[] hostSdk;
        final boolean scriptInstalled;
        final boolean searchInstalled;
        final boolean hostInstalled;
        InstalledHeaders(CppProject project, byte[] scriptSdk, byte[] searchSdk, byte[] hostSdk,
                         boolean scriptInstalled, boolean searchInstalled, boolean hostInstalled) {
            this.project = project; this.scriptSdk = scriptSdk; this.searchSdk = searchSdk;
            this.hostSdk = hostSdk;
            this.scriptInstalled = scriptInstalled; this.searchInstalled = searchInstalled;
            this.hostInstalled = hostInstalled;
        }
        void rollback(Exception failure) {
            if (scriptInstalled) removeIfUnchanged(project, SCRIPT, scriptSdk, failure);
            if (searchInstalled) removeIfUnchanged(project, SEARCH_SCRIPT, searchSdk, failure);
            if (hostInstalled) removeIfUnchanged(project, HOST_SCRIPT, hostSdk, failure);
        }
        private static void removeIfUnchanged(CppProject project, String name, byte[] data,
                                              Exception failure) {
            Path file = new File(project.includeDir, name).toPath();
            try {
                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) == data.length
                        && Arrays.equals(data, Files.readAllBytes(file)))
                    Files.delete(file);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
        }
    }

    private static int version(byte[] data, String marker) {
        if (data == null) return -1;
        String content = new String(data, StandardCharsets.UTF_8);
        Matcher matcher = Pattern.compile("\\b" + marker + "\\s*=\\s*([0-9]+)").matcher(content);
        if (!matcher.find()) return -1;
        try { return Integer.parseInt(matcher.group(1)); } catch (NumberFormatException invalid) { return -1; }
    }

    private static int apiVersion(byte[] data) {
        return version(data, "kApiVersion");
    }

    static int searchApiVersion(byte[] data) {
        return version(data, "kSearchApiVersion");
    }

    static int hostApiVersion(byte[] data) {
        return version(data, "kHostApiVersion");
    }

    private static String marker(String name) {
        if (SEARCH_SCRIPT.equals(name)) return "kSearchApiVersion";
        if (HOST_SCRIPT.equals(name)) return "kHostApiVersion";
        return "kApiVersion";
    }

    private static int headerVersion(String name, byte[] data) {
        return version(data, marker(name));
    }

    /** True when generated source explicitly opts in to the separate search header. */
    static boolean requiresSearchApi(String source) {
        if (source == null) return false;
        return SEARCH_INCLUDE.matcher(source).find() || source.contains("ggtool::search");
    }

    /** True when generated source explicitly opts in to the host session header. */
    static boolean requiresHostApi(String source) {
        if (source == null) return false;
        return HOST_INCLUDE.matcher(source).find() || source.contains("ggtool::host");
    }

    private static int[] changedLines(byte[] old, byte[] data) {
        Set<String> oldLines = new HashSet<>(Arrays.asList(
                new String(old, StandardCharsets.UTF_8).split("\\n", -1)));
        Set<String> newLines = new HashSet<>(Arrays.asList(
                new String(data, StandardCharsets.UTF_8).split("\\n", -1)));
        int added = 0, removed = 0;
        for (String line : newLines) if (!oldLines.contains(line)) added++;
        for (String line : oldLines) if (!newLines.contains(line)) removed++;
        return new int[]{added, removed};
    }

    /**
     * Describes an explicit SDK copy update without touching files. Existing project
     * headers are never updated implicitly; callers must show this plan and confirm.
     */
    static UpdatePlan planScriptHeaderUpdate(CppProject project, byte[] data) throws IOException {
        Path target = new File(project.includeDir, SCRIPT).toPath();
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("项目没有 ggtool.h");
        byte[] old = Files.readAllBytes(target);
        if (Arrays.equals(old, data)) throw new IOException("项目副本已是最新内置版本");
        int previous = apiVersion(old), next = apiVersion(data);
        if (next < 0) throw new IOException("内置 ggtool.h 缺少 API 版本标记");
        int[] changed = changedLines(old, data);
        String backup = SCRIPT + ".v" + (previous < 0 ? "unknown" : previous) + ".bak";
        return new UpdatePlan(previous, next, changed[0], changed[1], backup);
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

    /**
     * Plans an explicit header update without touching files. A null argument leaves
     * that header alone. Missing ggsearch.h / gghost.h are planned as new files; a
     * differing existing copy always gets its own backup name. All preconditions
     * (version markers, occupied backups) are checked before any write.
     */
    static SdkUpdatePlan planHeaderUpdates(CppProject project, byte[] scriptSdk, byte[] searchSdk)
            throws IOException {
        return planHeaderUpdates(project, scriptSdk, searchSdk, null);
    }

    static SdkUpdatePlan planHeaderUpdates(CppProject project, byte[] scriptSdk, byte[] searchSdk,
                                           byte[] hostSdk) throws IOException {
        if (scriptSdk == null && searchSdk == null && hostSdk == null)
            throw new IOException("缺少内置 SDK 头文件");
        List<HeaderUpdate> updates = new ArrayList<>();
        HeaderUpdate script = scriptSdk == null ? null
                : planHeaderUpdate(project, SCRIPT, scriptSdk, false);
        if (script != null) updates.add(script);
        HeaderUpdate search = searchSdk == null ? null
                : planHeaderUpdate(project, SEARCH_SCRIPT, searchSdk, true);
        if (search != null) updates.add(search);
        HeaderUpdate host = hostSdk == null ? null
                : planHeaderUpdate(project, HOST_SCRIPT, hostSdk, true);
        if (host != null) updates.add(host);
        return new SdkUpdatePlan(script, search, host, updates);
    }

    private static HeaderUpdate planHeaderUpdate(CppProject project, String name, byte[] data,
                                                 boolean mayInstall) throws IOException {
        Path target = new File(project.includeDir, name).toPath();
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (!mayInstall) throw new IOException("项目没有 " + name);
            int next = requireBuiltinVersion(name, data);
            int[] added = changedLines(new byte[0], data);
            return new HeaderUpdate(name, -1, next, added[0], added[1], null);
        }
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS))
            throw new IOException(name + " 路径已被占用");
        byte[] old = Files.readAllBytes(target);
        if (Arrays.equals(old, data)) return null;
        int next = requireBuiltinVersion(name, data);
        int previous = headerVersion(name, old);
        int[] changed = changedLines(old, data);
        String backupName = name + ".v" + (previous < 0 ? "unknown" : previous) + ".bak";
        if (Files.exists(new File(project.includeDir, backupName).toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("备份文件 include/" + backupName + " 已存在，请先移走它，未更新 SDK");
        return new HeaderUpdate(name, previous, next, changed[0], changed[1], backupName);
    }

    private static int requireBuiltinVersion(String name, byte[] data) throws IOException {
        int next = headerVersion(name, data);
        if (next >= 0) return next;
        if (HOST_SCRIPT.equals(name)) throw new IOException("内置 gghost.h 缺少主机 API 版本标记");
        if (SEARCH_SCRIPT.equals(name)) throw new IOException("内置 ggsearch.h 缺少搜索 API 版本标记");
        throw new IOException("内置 ggtool.h 缺少 API 版本标记");
    }

    /**
     * Applies a fresh {@link #planHeaderUpdates} plan: backs up every replaced file,
     * installs missing files only when they do not exist, and restores already replaced
     * headers (removing only backups it wrote) if a later write fails.
     */
    static SdkUpdatePlan updateHeaders(CppProject project, byte[] scriptSdk, byte[] searchSdk)
            throws IOException {
        return updateHeaders(project, scriptSdk, searchSdk, null);
    }

    static SdkUpdatePlan updateHeaders(CppProject project, byte[] scriptSdk, byte[] searchSdk,
                                       byte[] hostSdk) throws IOException {
        SdkUpdatePlan plan = planHeaderUpdates(project, scriptSdk, searchSdk, hostSdk);
        if (plan.isEmpty()) return plan;
        List<File> targets = new ArrayList<>();
        List<File> backups = new ArrayList<>();
        List<byte[]> previous = new ArrayList<>();
        List<byte[]> next = new ArrayList<>();
        for (HeaderUpdate update : plan.updates) {
            byte[] proposed = SCRIPT.equals(update.name) ? scriptSdk
                    : SEARCH_SCRIPT.equals(update.name) ? searchSdk : hostSdk;
            if (proposed == null) throw new IOException("缺少内置 " + update.name);
            File target = new File(project.includeDir, update.name);
            File backup = update.backupName == null ? null : new File(project.includeDir, update.backupName);
            if (backup == null) {
                if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS))
                    throw new IOException(update.name + " 路径已被占用");
            } else {
                if (!Files.isRegularFile(target.toPath(), LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("include/" + update.name + " 已变化，请重新打开更新");
                if (Files.exists(backup.toPath(), LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("备份文件 include/" + update.backupName
                            + " 已存在，请先移走它，未更新 SDK");
            }
            targets.add(target);
            backups.add(backup);
            previous.add(backup == null ? null : Files.readAllBytes(target.toPath()));
            next.add(proposed);
        }
        List<File> writtenBackups = new ArrayList<>();
        List<Integer> replaced = new ArrayList<>();
        try {
            for (int i = 0; i < targets.size(); i++) {
                if (backups.get(i) == null) continue;
                SafeFileWriter.writeAtomic(backups.get(i), previous.get(i));
                writtenBackups.add(backups.get(i));
            }
            for (int i = 0; i < targets.size(); i++) {
                if (previous.get(i) == null) writeNewHeader(targets.get(i), next.get(i));
                else SafeFileWriter.writeAtomic(targets.get(i), next.get(i));
                replaced.add(i);
            }
        } catch (IOException | RuntimeException failure) {
            for (int i = replaced.size() - 1; i >= 0; i--) {
                int index = replaced.get(i);
                try {
                    if (previous.get(index) == null) Files.deleteIfExists(targets.get(index).toPath());
                    else SafeFileWriter.writeAtomic(targets.get(index), previous.get(index));
                } catch (IOException restore) {
                    failure.addSuppressed(restore);
                }
            }
            for (File written : writtenBackups) {
                try { Files.deleteIfExists(written.toPath()); }
                catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
        return plan;
    }

    private static void writeNewHeader(File target, byte[] data) throws IOException {
        Path temp = Files.createTempFile(target.getParentFile().toPath(), "sdk-", ".pending");
        try {
            Files.write(temp, data);
            Files.move(temp, target.toPath());
        } finally {
            Files.deleteIfExists(temp);
        }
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

    static void requireSearchHeader(CppProject project) throws IOException {
        requireSearchHeader(project, 1);
    }

    static void requireSearchHeader(CppProject project, int minimumVersion) throws IOException {
        File header = new File(project.includeDir, SEARCH_SCRIPT);
        if (!Files.isRegularFile(header.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("缺少 ggsearch.h，请先添加搜索 SDK");
        String content = CppProject.readText(header);
        Matcher matcher = Pattern.compile("\\bkSearchApiVersion\\s*=\\s*([0-9]+)").matcher(content);
        if (!matcher.find())
            throw new IOException("项目 ggsearch.h 缺少搜索 API 版本标记，请备份后更新 SDK 副本");
        try {
            if (Integer.parseInt(matcher.group(1)) < minimumVersion)
                throw new IOException("此配方需要 ggsearch.h 搜索 API v" + minimumVersion
                        + " 或更新版本，请备份后更新 SDK 副本");
        } catch (NumberFormatException error) {
            throw new IOException("项目 ggsearch.h 搜索 API 版本无效，请备份后更新 SDK 副本");
        }
    }

    static void requireHostHeader(CppProject project) throws IOException {
        requireHostHeader(project, 1);
    }

    static void requireHostHeader(CppProject project, int minimumVersion) throws IOException {
        File header = new File(project.includeDir, HOST_SCRIPT);
        if (!Files.isRegularFile(header.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("缺少 gghost.h，请先添加主机会话 SDK");
        String content = CppProject.readText(header);
        Matcher matcher = Pattern.compile("\\bkHostApiVersion\\s*=\\s*([0-9]+)").matcher(content);
        if (!matcher.find())
            throw new IOException("项目 gghost.h 缺少主机 API 版本标记，请备份后更新 SDK 副本");
        try {
            if (Integer.parseInt(matcher.group(1)) < minimumVersion)
                throw new IOException("此配方需要 gghost.h 主机 API v" + minimumVersion
                        + " 或更新版本，请备份后更新 SDK 副本");
        } catch (NumberFormatException error) {
            throw new IOException("项目 gghost.h 主机 API 版本无效，请备份后更新 SDK 副本");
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

    static boolean installSearchHeader(Context context, CppProject project) throws Exception {
        return installSearchHeader(project, searchHeader(context));
    }

    static byte[] searchHeader(Context context) throws Exception {
        return asset(context, "cpp_sdk/" + SEARCH_SCRIPT);
    }

    static boolean installHostHeader(Context context, CppProject project) throws Exception {
        return installHostHeader(project, hostHeader(context));
    }

    static byte[] hostHeader(Context context) throws Exception {
        return asset(context, "cpp_sdk/" + HOST_SCRIPT);
    }

    /** Bundled header bytes in the fixed order { ggtool.h, ggsearch.h, gghost.h }. */
    static byte[][] bundledHeaders(Context context) throws Exception {
        return new byte[][]{scriptHeader(context), searchHeader(context), hostHeader(context)};
    }

    /** Explicit opt-in. Never replace a project's SDK, including edited or older copies. */
    static boolean installScriptHeader(CppProject project, byte[] data) throws IOException {
        Path target = new File(project.includeDir, SCRIPT).toPath();
        if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) return false;
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("ggtool.h 路径已被占用");
        return installHeaders(project, data, null).scriptInstalled;
    }

    /** Explicit opt-in. Never replaces an existing (possibly edited or older) search header. */
    static boolean installSearchHeader(CppProject project, byte[] data) throws IOException {
        Path target = new File(project.includeDir, SEARCH_SCRIPT).toPath();
        if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) return false;
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("ggsearch.h 路径已被占用");
        return installHeaders(project, null, data).searchInstalled;
    }

    /** Explicit opt-in. Never replaces an existing (possibly edited or older) host header. */
    static boolean installHostHeader(CppProject project, byte[] data) throws IOException {
        Path target = new File(project.includeDir, HOST_SCRIPT).toPath();
        if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) return false;
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("gghost.h 路径已被占用");
        return installHeaders(project, null, null, data).hostInstalled;
    }

    /**
     * Installs whichever of ggtool.h / ggsearch.h / gghost.h is missing after one combined build
     * input dry run, and reports exactly which files this call created. Existing copies
     * are never replaced. If a later write fails, headers already written by this call
     * are removed before the failure is rethrown.
     */
    static InstalledHeaders installHeaders(CppProject project, byte[] scriptSdk, byte[] searchSdk)
            throws IOException {
        return installHeaders(project, scriptSdk, searchSdk, null);
    }

    static InstalledHeaders installHeaders(CppProject project, byte[] scriptSdk, byte[] searchSdk,
                                           byte[] hostSdk) throws IOException {
        if (scriptSdk == null && searchSdk == null && hostSdk == null)
            throw new IOException("缺少 SDK 头文件");
        File scriptTarget = new File(project.includeDir, SCRIPT);
        File searchTarget = new File(project.includeDir, SEARCH_SCRIPT);
        File hostTarget = new File(project.includeDir, HOST_SCRIPT);
        boolean wantScript = scriptSdk != null && isMissing(scriptTarget, SCRIPT);
        boolean wantSearch = searchSdk != null && isMissing(searchTarget, SEARCH_SCRIPT);
        boolean wantHost = hostSdk != null && isMissing(hostTarget, HOST_SCRIPT);
        if (!wantScript && !wantSearch && !wantHost)
            return new InstalledHeaders(project, scriptSdk, searchSdk, hostSdk, false, false, false);
        if (wantScript && !Files.isRegularFile(new File(project.includeDir, "ggui.h").toPath(),
                LinkOption.NOFOLLOW_LINKS))
            throw new IOException("缺少 ggui.h，请重新打开项目");
        byte[] proposedScript = wantScript ? scriptSdk : null;
        byte[] proposedSearch = wantSearch ? searchSdk : null;
        byte[] proposedHost = wantHost ? hostSdk : null;
        boolean hasSource = false;
        for (CppProject.Module module : project.modules) {
            if (!module.hasSource()) continue;
            hasSource = true;
            CppBuildInputs.pack(project, module, proposedScript, proposedSearch, proposedHost);
        }
        if (!hasSource) CppBuildInputs.pack(project, null, proposedScript, proposedSearch, proposedHost);
        InstalledHeaders installed = new InstalledHeaders(project, scriptSdk, searchSdk, hostSdk,
                wantScript, wantSearch, wantHost);
        try {
            if (wantScript) writeNewHeader(scriptTarget, scriptSdk);
            if (wantSearch) writeNewHeader(searchTarget, searchSdk);
            if (wantHost) writeNewHeader(hostTarget, hostSdk);
        } catch (IOException | RuntimeException failure) {
            installed.rollback(failure);
            throw failure;
        }
        return installed;
    }

    private static boolean isMissing(File target, String name) throws IOException {
        Path path = target.toPath();
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return true;
        if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return false;
        throw new IOException(name + " 路径已被占用");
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
