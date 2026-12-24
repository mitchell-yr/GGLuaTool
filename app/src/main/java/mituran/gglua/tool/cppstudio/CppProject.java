package mituran.gglua.tool.cppstudio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * A C++ project is a collection of independently runnable modules. A module is
 * either backed by one source file or contains only an imported library. The
 * latest usable library always lives inside the project, never in a cache.
 */
public final class CppProject {
    public static final String CONFIG = "cpp_project.json";
    public static final int SCHEMA_LEGACY = 1;
    public static final int SCHEMA_RECIPE = 2;
    static final String SCHEMA1_BACKUP = "cpp_project.schema1.bak";
    public static final String SRC = "src";
    public static final String INCLUDE = "include";
    public static final String ARTIFACTS = "artifacts";
    private static final long MAX_CONFIG = 4L << 20;
    private static final long MAX_SOURCE = 4L << 20;

    public static final class Module {
        public String id;
        public String name;
        /** Relative path below src/, or null for an import-only module. */
        public String source;
        /** built, imported or none. */
        public String origin = "none";
        public String sha256 = "";
        /** Versioned build input digest, or a plain source SHA for imports and legacy builds. */
        public String sourceSha256 = "";
        public long builtAt;
        public String buildError = "";
        /** 0 means execute once after the master switch is turned on. */
        public long intervalMs;
        /** Optional schema-2 recipe association; null for an ordinary source module. */
        CppAuthoring authoring;

        JSONObject toJson() throws Exception {
            JSONObject value = new JSONObject().put("id", id).put("name", name)
                    .put("source", source == null ? JSONObject.NULL : source)
                    .put("origin", origin).put("sha256", sha256)
                    .put("sourceSha256", sourceSha256).put("builtAt", builtAt)
                    .put("buildError", buildError == null ? "" : buildError)
                    .put("intervalMs", intervalMs);
            if (authoring != null) value.put("authoring", authoring.toJson());
            return value;
        }

        static Module fromJson(JSONObject value) throws Exception {
            Module m = new Module();
            m.id = value.getString("id");
            if (!m.id.matches("m_[0-9a-f]{8}")) throw new IOException("模块标识无效");
            m.name = value.optString("name", "模块").trim();
            if (m.name.isEmpty() || m.name.length() > 80) throw new IOException("模块名称无效");
            Object sourceValue = value.opt("source");
            m.source = sourceValue == null || sourceValue == JSONObject.NULL
                    ? null : value.getString("source");
            m.origin = value.optString("origin", "none");
            if (!m.origin.equals("none") && !m.origin.equals("built") && !m.origin.equals("imported"))
                throw new IOException("产物来源无效");
            m.sha256 = value.optString("sha256", "");
            m.sourceSha256 = value.optString("sourceSha256", "");
            m.builtAt = value.optLong("builtAt", 0);
            m.buildError = value.optString("buildError", "");
            m.intervalMs = Math.max(0, value.optLong("intervalMs", 0));
            m.authoring = CppAuthoring.fromJson(value.opt("authoring"));
            return m;
        }

        public String artifactName() { return "libggm_" + id + ".so"; }

        public boolean hasSource() { return source != null; }

        public String state(CppProject project) {
            return state(project, new CppBuildInputs.Status(null));
        }

        String state(CppProject project, CppBuildInputs.Status inputs) {
            File so = project.artifact(this);
            if (!so.isFile() || so.length() == 0)
                return !buildError.isEmpty() ? "编译失败" : origin.equals("none") ? "等待编译" : "产物缺失";
            if (!buildError.isEmpty()) return "上次编译失败";
            if (source == null) return origin.equals("imported") ? "已导入" : "无源码";
            if (origin.equals("built") && sourceSha256.startsWith(CppBuildInputs.PREFIX)) {
                try {
                    return sourceSha256.equals(inputs.current(project, this)) ? "已编译" : "源码已变更";
                } catch (IOException | SecurityException e) {
                    return "编译输入不可用";
                }
            }
            File cpp = project.source(this);
            String current = cpp.isFile() ? CppProject.sha256OrEmpty(cpp) : "";
            if (sourceSha256.isEmpty() || !sourceSha256.equals(current)) return "源码已变更";
            return origin.equals("imported") ? "已导入 · 已关联" : "头文件未校验，建议重编";
        }
    }

    public final File dir, srcDir, includeDir, artifactDir;
    public final List<Module> modules = new ArrayList<>();
    /** Per-project preset for the overlay in APKs injected from this project. */
    public CppOverlaySettings overlay = new CppOverlaySettings();
    private int schema = SCHEMA_LEGACY;

    public int schema() { return schema; }

    private CppProject(File dir) throws IOException {
        this.dir = dir.getCanonicalFile();
        srcDir = new File(this.dir, SRC);
        includeDir = new File(this.dir, INCLUDE);
        artifactDir = new File(this.dir, ARTIFACTS);
    }

    public static CppProject open(File projectDir) throws Exception {
        CppProject project = new CppProject(projectDir);
        if (!project.dir.isDirectory()) throw new IOException("项目目录不存在");
        project.ensureDirs();
        File config = new File(project.dir, CONFIG);
        if (!config.isFile()) {
            project.migrateLegacy();
            project.save();
        }
        project.reload();
        return project;
    }

    /** A recipe must not migrate or recreate files during preview or when a project disappeared. */
    static CppProject openExisting(File dir) throws Exception {
        CppProject project = new CppProject(dir);
        for (File folder : new File[]{project.srcDir, project.includeDir, project.artifactDir}) {
            if (!folder.isDirectory() || Files.isSymbolicLink(folder.toPath()))
                throw new IOException("项目目录已变化，请重新打开项目");
        }
        project.reload();
        return project;
    }

    private void ensureDirs() throws IOException {
        for (File folder : new File[]{srcDir, includeDir, artifactDir}) {
            if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory())
                throw new IOException("无法创建目录 " + folder.getName());
            if (Files.isSymbolicLink(folder.toPath())) throw new IOException("项目目录含符号链接");
        }
    }

    private void migrateLegacy() throws Exception {
        ensureDirs();
        File target = new File(srcDir, "main.cpp");
        File legacy = new File(dir, "code.cpp");
        if (!target.isFile()) {
            String code = null;
            if (legacy.isFile() && legacy.length() <= MAX_SOURCE) {
                code = new String(Files.readAllBytes(legacy.toPath()), StandardCharsets.UTF_8);
            }
            if (code == null || code.trim().isEmpty()) code = defaultSource();
            writeText(target, code);
        }
        Module main = new Module();
        main.id = newId();
        main.name = "主模块";
        main.source = "main.cpp";
        modules.add(main);
    }

    public static String defaultSource() {
        return "#include <string>\n\n"
                + "// 每次执行时 input 来自悬浮窗/运行器。\n"
                + "int gg_user_entry(const std::string &input, std::string &output) {\n"
                + "    output = \"module-ready:\" + input;\n"
                + "    return 0;\n"
                + "}\n";
    }

    public void reload() throws Exception {
        File config = new File(dir, CONFIG);
        if (config.length() > MAX_CONFIG) throw new IOException("cpp_project.json 过大");
        JSONObject root = new JSONObject(readText(config));
        int found = root.optInt("schema", 0);
        if (found != SCHEMA_LEGACY && found != SCHEMA_RECIPE) {
            if (found > SCHEMA_RECIPE)
                throw new IOException("项目由更新版本的 GGTool 创建（schema " + found
                        + "），请先升级；项目文件未被修改");
            throw new IOException("不支持的 C++ 项目版本");
        }
        schema = found;
        overlay = CppOverlaySettings.fromJson(root.optJSONObject("overlay"));
        modules.clear();
        JSONArray array = root.optJSONArray("modules");
        if (array == null) throw new IOException("C++ 项目缺少模块列表");
        java.util.HashSet<String> ids = new java.util.HashSet<>();
        for (int i = 0; i < array.length(); i++) {
            Module m = Module.fromJson(array.getJSONObject(i));
            if (!ids.add(m.id)) throw new IOException("模块标识重复");
            validateSource(m.source);
            if (schema == SCHEMA_LEGACY && m.authoring != null)
                throw new IOException("schema 1 项目不能包含配方关联");
            modules.add(m);
        }
    }

    public void save() throws Exception {
        JSONArray array = new JSONArray();
        for (Module m : modules) array.put(m.toJson());
        boolean recipes = schema == SCHEMA_RECIPE;
        if (!recipes) for (Module module : modules) if (module.authoring != null) {
            recipes = true;
            break;
        }
        int targetSchema = recipes ? SCHEMA_RECIPE : SCHEMA_LEGACY;
        String value = new JSONObject().put("schema", targetSchema).put("overlay", overlay.toJson())
                .put("modules", array).toString(2);
        if (value.getBytes(StandardCharsets.UTF_8).length > MAX_CONFIG)
            throw new IOException("cpp_project.json 过大");
        File target = new File(dir, CONFIG);
        File temp = new File(dir, CONFIG + ".pending");
        if (Files.isSymbolicLink(temp.toPath()) || temp.isDirectory())
            throw new IOException("项目配置暂存路径被占用");
        try {
            writeText(temp, value);
            if (targetSchema == SCHEMA_RECIPE && schema == SCHEMA_LEGACY) backupLegacy(target);
            moveReplace(temp, target);
            schema = targetSchema;
        } finally {
            if (temp.isFile()) Files.deleteIfExists(temp.toPath());
        }
    }

    /** The first successful schema-2 save keeps one immutable copy of the schema-1 project. */
    private void backupLegacy(File config) throws IOException {
        File backup = new File(dir, SCHEMA1_BACKUP);
        if (backup.exists()) {
            if (!Files.isRegularFile(backup.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
                throw new IOException("schema 1 升级备份路径被占用");
            return;
        }
        File pending = new File(dir, SCHEMA1_BACKUP + ".pending");
        if (Files.isSymbolicLink(pending.toPath()) || pending.isDirectory())
            throw new IOException("schema 1 升级备份暂存路径被占用");
        try {
            Files.copy(config.toPath(), pending.toPath(), StandardCopyOption.REPLACE_EXISTING);
            moveReplace(pending, backup);
        } finally {
            Files.deleteIfExists(pending.toPath());
        }
    }

    void validateSource(String source) throws IOException {
        if (source == null) return;
        if (source.isEmpty() || source.startsWith("/") || source.contains("\\")
                || source.contains("..") || source.startsWith(".") || !source.toLowerCase(Locale.ROOT).endsWith(".cpp"))
            throw new IOException("源码路径无效");
        File value = new File(srcDir, source).getCanonicalFile();
        if (!value.getParentFile().getCanonicalFile().equals(srcDir.getCanonicalFile())
                && !value.getCanonicalPath().startsWith(srcDir.getCanonicalPath() + File.separator))
            throw new IOException("源码路径越界");
    }

    public File source(Module module) { return new File(srcDir, module.source); }
    public File artifact(Module module) { return new File(artifactDir, module.artifactName()); }

    public Module byId(String id) {
        for (Module m : modules) if (m.id.equals(id)) return m;
        return null;
    }

    public Module addSourceModule(String name) throws Exception {
        return addSourceModule(name, defaultSource());
    }

    /** Save the final source only once. No default module survives a failed template import. */
    Module addSourceModule(String name, String code) throws Exception {
        return addSourceModule(name, code, 0, "");
    }

    Module addSourceModule(String name, String code, int intervalMs, String bindId) throws Exception {
        return addSourceModule(name, code, intervalMs, bindId, null);
    }

    Module addSourceModule(String name, String code, int intervalMs, String bindId,
                           CppAuthoring authoring) throws Exception {
        CppOverlaySettings.Widget receiver = null;
        if (!bindId.isEmpty()) {
            receiver = CppControlRecipe.find(overlay, bindId);
            if (receiver == null || !"auto".equals(receiver.target)
                    || !CppControlRecipe.supports(CppControlRecipe.TRIGGER, receiver))
                throw new IOException("触发控件的接收模块已变化，请重新预览。");
        }
        if (code == null || code.trim().isEmpty()) throw new IOException("模块源码为空");
        byte[] bytes = code.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_SOURCE) throw new IOException("入口源码过大");
        ensureDirs();
        Module m = new Module();
        m.id = newId();
        m.name = cleanName(name, "新模块");
        m.source = m.id + ".cpp";
        m.intervalMs = intervalMs;
        m.origin = "none";
        m.authoring = authoring;
        File source = source(m);
        java.nio.file.Path pending = Files.createTempFile(srcDir.toPath(), "module-", ".pending");
        try {
            Files.write(pending, bytes);
            Files.move(pending, source.toPath());
        } finally {
            Files.deleteIfExists(pending);
        }
        if (receiver != null) receiver.target = m.id;
        modules.add(m);
        try {
            save();
        } catch (Exception failure) {
            if (receiver != null) receiver.target = "auto";
            modules.remove(m);
            try {
                Files.deleteIfExists(source.toPath());
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        return m;
    }

    public Module addImportModule(String name) throws Exception {
        Module m = new Module();
        m.id = newId();
        m.name = cleanName(name, "导入模块");
        m.origin = "none";
        modules.add(m);
        save();
        return m;
    }

    public void installImportedArtifact(Module module, File picked, boolean bindSource) throws Exception {
        String problem = CppElfVerifier.check(picked);
        if (problem != null) throw new IOException(problem);
        ensureDirs();
        File destination = artifact(module);
        File pending = new File(artifactDir, module.artifactName() + ".pending");
        copyFile(picked, pending);
        moveReplace(pending, destination);
        module.origin = "imported";
        module.authoring = null;
        module.sha256 = sha256(destination);
        module.builtAt = System.currentTimeMillis();
        module.buildError = "";
        if (bindSource && module.source != null && source(module).isFile()) {
            module.sourceSha256 = sha256(source(module));
        } else if (!bindSource) {
            // Kept for an existing source module only when explicitly associated.
            if (module.source != null && (module.sourceSha256.isEmpty()
                    || module.sourceSha256.startsWith(CppBuildInputs.PREFIX))) {
                module.sourceSha256 = source(module).isFile() ? sha256(source(module)) : "";
            }
        }
        save();
    }

    public void linkExistingSource(Module module, Module sourceModule, boolean replaceArtifact) throws Exception {
        if (sourceModule == null || sourceModule.source == null) throw new IOException("目标没有源码");
        if (replaceArtifact && (module.origin.equals("none") || module.source != null))
            throw new IOException("只有独立导入模块可使用此操作");
        module.source = sourceModule.source;
        module.authoring = null;
        module.sourceSha256 = source(module).isFile() ? sha256(source(module)) : "";
        if (replaceArtifact) {
            // The UI asks for confirmation before replacing the artifact bytes.
            File picked = artifact(module);
            if (picked.isFile()) {
                String check = CppElfVerifier.check(picked);
                if (check != null) throw new IOException(check);
            }
        }
        save();
    }

    public void unlinkSource(Module module) throws Exception {
        module.source = null;
        module.sourceSha256 = "";
        module.authoring = null;
        if (!"imported".equals(module.origin) && artifact(module).isFile()) {
            artifact(module).delete();
            module.origin = "none";
            module.sha256 = "";
            module.builtAt = 0;
        }
        save();
    }

    public void rename(Module module, String name) throws Exception {
        String oldName = module.name;
        CppAuthoring oldAuthoring = module.authoring;
        module.name = cleanName(name, module.name);
        if (module.authoring != null) module.authoring = module.authoring.renamed(module.name);
        try {
            save();
        } catch (Exception failure) {
            module.name = oldName;
            module.authoring = oldAuthoring;
            throw failure;
        }
    }

    /** Marks the association historical while keeping the source, headers and artifact intact. */
    void detachRecipe(Module module) throws Exception {
        if (module == null || module.authoring == null || module.authoring.detached) return;
        CppAuthoring old = module.authoring;
        module.authoring = old.detach();
        try {
            save();
        } catch (Exception failure) {
            module.authoring = old;
            throw failure;
        }
    }

    public void removeModule(Module module) throws Exception {
        modules.remove(module);
        File so = artifact(module);
        if (so.isFile()) //noinspection ResultOfMethodCallIgnored
            so.delete();
        save();
    }

    public void built(Module module, File verifiedSo, String sourceDigest) throws Exception {
        if (!verifiedSo.isFile()) throw new IOException("编译输出不存在");
        if (sourceDigest == null || sourceDigest.isEmpty()) throw new IOException("源码摘要为空");
        ensureDirs();
        File pending = new File(artifactDir, module.artifactName() + ".pending");
        copyFile(verifiedSo, pending);
        moveReplace(pending, artifact(module));
        module.origin = "built";
        module.sha256 = sha256(artifact(module));
        module.sourceSha256 = sourceDigest;
        module.builtAt = System.currentTimeMillis();
        module.buildError = "";
        save();
    }

    public void buildFailed(Module module, String message) throws Exception {
        module.buildError = message == null ? "编译失败" : message;
        save();
    }

    public File[] headerFiles() throws IOException {
        ensureDirs();
        List<File> found = new ArrayList<>();
        collectHeaders(includeDir, found);
        found.sort(java.util.Comparator.comparing(File::getAbsolutePath));
        return found.toArray(new File[0]);
    }

    private static void collectHeaders(File folder, List<File> out) throws IOException {
        File[] files = folder.listFiles();
        if (files == null) throw new IOException("无法读取 include");
        for (File f : files) {
            if (Files.isSymbolicLink(f.toPath())) throw new IOException("include 含符号链接");
            if (f.isDirectory()) collectHeaders(f, out);
            else if (f.getName().matches("(?i).+\\.(h|hpp|hh|hxx)")) out.add(f);
        }
    }

    public File createHeader(String relative) throws Exception {
        relative = relative.trim().replace('\\', '/');
        if (relative.isEmpty() || relative.startsWith("/") || relative.contains("..") || relative.startsWith(".")
                || !relative.matches("[A-Za-z0-9_./-]+") || !relative.matches("(?i).+\\.(h|hpp|hh|hxx)"))
            throw new IOException("头文件名无效（可使用子目录，扩展名 h/hpp/hh/hxx）");
        File target = new File(includeDir, relative).getCanonicalFile();
        if (!target.getCanonicalPath().startsWith(includeDir.getCanonicalPath() + File.separator))
            throw new IOException("头文件路径越界");
        if (!target.getParentFile().isDirectory() && !target.getParentFile().mkdirs())
            throw new IOException("无法创建头文件目录");
        if (target.exists()) throw new IOException("头文件已存在");
        writeText(target, "#pragma once\n\n");
        return target;
    }

    public static String newId() { return "m_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8); }

    public static String cleanName(String name, String fallback) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty()) value = fallback;
        if (value.length() > 80) value = value.substring(0, 80);
        return value.replaceAll("[\\p{Cntrl}]", " ");
    }

    public static String readText(File file) throws IOException {
        if (file.length() > MAX_SOURCE) throw new IOException("文本文件过大");
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    public static void writeText(File file, String value) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory())
            throw new IOException("无法创建目录");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static void copyFile(File input, File output) throws IOException {
        try (InputStream in = new FileInputStream(input); FileOutputStream out = new FileOutputStream(output)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
        }
    }

    public static void moveReplace(File from, File to) throws IOException {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static String sha256OrEmpty(File file) {
        try { return sha256(file); } catch (IOException e) { return ""; }
    }

    public static String sha256(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new FileInputStream(file)) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) != -1; ) digest.update(buffer, 0, n);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
