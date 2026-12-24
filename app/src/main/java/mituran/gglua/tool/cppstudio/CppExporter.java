package mituran.gglua.tool.cppstudio;

import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Portable source/library exports. Missing sources are reported rather than invented. */
final class CppExporter {
    private CppExporter() {}

    static File exportDirectory() {
        return new File(Environment.getExternalStorageDirectory(), "GGtool/export");
    }

    static File exportSources(CppProject project) throws Exception {
        return exportSources(project, destination(project, "cpp"));
    }

    static File exportSources(CppProject project, File destination) throws Exception {
        JSONArray exported = new JSONArray(), missing = new JSONArray();
        java.util.Set<String> sources = new java.util.HashSet<>();
        try (ZipOutputStream zip = open(destination)) {
            for (CppProject.Module module : project.modules) {
                if (module.source == null) {
                    missing.put(new JSONObject().put("module", module.name).put("reason", "导入产物，没有源码"));
                    continue;
                }
                File source = project.source(module);
                if (!source.isFile()) {
                    missing.put(new JSONObject().put("module", module.name)
                            .put("reason", "源码文件缺失：" + module.source));
                    continue;
                }
                if (sources.add(module.source)) add(zip, "sources/" + module.source, source);
                JSONObject record = new JSONObject().put("module", module.name).put("source", module.source);
                if (module.authoring != null) record.put("authoring", module.authoring.toJson());
                exported.put(record);
            }
            for (File header : project.headerFiles()) {
                String relative = project.includeDir.toPath().relativize(header.toPath())
                        .toString().replace(File.separatorChar, '/');
                add(zip, "sources/include/" + relative, header);
            }
            String manifest = new JSONObject().put("schema", 1)
                    .put("modulesWithSource", exported).put("missingSource", missing)
                    .put("note", "源码导出不保证与项目内已编译/导入的 .so 一致").toString(2);
            put(zip, "cpp_export.json", manifest.getBytes(StandardCharsets.UTF_8));
        }
        return destination;
    }

    static File exportLibraries(CppProject project) throws Exception {
        return exportLibraries(project, destination(project, "so"));
    }

    static File exportLibraries(CppProject project, File destination) throws Exception {
        JSONArray records = new JSONArray(), skipped = new JSONArray();
        try (ZipOutputStream zip = open(destination)) {
            for (CppProject.Module module : project.modules) {
                File so = project.artifact(module);
                if (!so.isFile() || so.length() == 0) {
                    skipped.put(new JSONObject().put("module", module.name).put("reason", "没有可用 .so"));
                    continue;
                }
                add(zip, "libraries/" + module.artifactName(), so);
                JSONObject record = new JSONObject().put("id", module.id).put("name", module.name)
                        .put("library", module.artifactName()).put("sha256", CppProject.sha256(so))
                        .put("origin", module.origin).put("source", module.source == null ? JSONObject.NULL : module.source);
                if (module.authoring != null) record.put("authoring", module.authoring.toJson());
                records.put(record);
            }
            String manifest = new JSONObject().put("schema", 1).put("abi", "arm64-v8a")
                    .put("moduleAbi", CppBuilder.MODULE_ABI)
                    .put("modules", records).put("skipped", skipped).toString(2);
            put(zip, "cpp_libraries.json", manifest.getBytes(StandardCharsets.UTF_8));
        }
        return destination;
    }

    private static ZipOutputStream open(File file) throws IOException {
        return new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(file)));
    }

    private static File destination(CppProject project, String kind) throws IOException {
        File dir = exportDirectory();
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("无法创建导出目录");
        String safe = project.dir.getName().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        String time = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        File target = new File(dir, safe + "_" + kind + "_" + time + ".zip");
        for (int i = 1; target.exists(); i++) target = new File(dir, safe + "_" + kind + "_" + time + "_" + i + ".zip");
        return target;
    }

    private static void add(ZipOutputStream zip, String name, File file) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) != -1; ) zip.write(buffer, 0, n);
        }
        zip.closeEntry();
    }

    private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }
}
