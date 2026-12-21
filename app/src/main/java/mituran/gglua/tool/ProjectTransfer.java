package mituran.gglua.tool;

import android.content.Context;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.*;
import java.nio.file.Files;
import java.util.Locale;
import org.json.JSONObject;
import mituran.gglua.tool.storage.SafeFileWriter;

/** All provider and archive operations run on the project file worker. */
final class ProjectTransfer {
    private final Context app;
    private final ProjectStore store;

    ProjectTransfer(Context context, ProjectStore store) {
        this.app = context.getApplicationContext();
        this.store = store;
    }

    static void initialize(File dir, String type) throws Exception {
        long now = System.currentTimeMillis();
        JSONObject info = new JSONObject().put("type",type).put("version","")
                .put("createdAt",now).put("lastModified",now);
        LuaDocument.write(new File(dir,"project_info.json"),info.toString());
        LuaDocument.write(new File(dir,"标准cpp项目".equals(type) ? "code.cpp" : "code.lua"),"");
    }

    static final class Preview implements AutoCloseable {
        final File work;
        String display, type, name;
        long bytes;
        File project;
        boolean lua;
        Preview(File work) { this.work = work; }
        @Override public void close() { ProjectStore.cleanup(work); }
    }

    Preview prepare(Uri uri) throws Exception {
        Preview result = new Preview(Files.createTempDirectory(app.getCacheDir().toPath(), "project-").toFile());
        try {
            String display = uri.getLastPathSegment();
            try (android.database.Cursor cursor = app.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) display = cursor.getString(0);
            } catch (RuntimeException ignored) {}
            result.display = display == null ? "项目.zip" : new File(display).getName();
            result.lua = result.display.toLowerCase(Locale.ROOT).endsWith(".lua");
            File input = new File(result.work, "input");
            try (InputStream stream = app.getContentResolver().openInputStream(uri)) {
                result.bytes = SafeFileWriter.writeAtomic(input, stream, result.lua ? 8L << 20 : ProjectArchive.MAX_ZIP);
            }
            File dest = new File(result.work,"contents");
            ProjectStore.ensure(dest);
            if (result.lua) {
                result.type = "标准lua项目";
                result.project = dest;
                String text = LuaDocument.read(input);
                if (text.indexOf('\0') >= 0) throw new IOException("请选择 UTF-8 Lua 源文件");
                initialize(dest,result.type);
                LuaDocument.write(new File(dest,"code.lua"),text.startsWith("\uFEFF") ? text.substring(1) : text);
                String stem = result.display.substring(0,result.display.length()-4).trim();
                result.name = stem.isEmpty() ? "Lua" : stem;
            } else {
                result.project = ProjectArchive.extract(input,dest);
                result.name = result.project.getName();
                File metadata = new File(result.project,"project_info.json");
                if (metadata.length() > 1024 * 1024) throw new IOException("项目描述过大");
                result.type = new JSONObject(LuaDocument.read(metadata)).getString("type");
                if (!result.type.equals("标准lua项目") && !result.type.equals("标准cpp项目")
                        && !result.type.equals("可视化lua项目")) throw new IOException("未知项目类型");
                if (result.type.equals("标准lua项目") && !new File(result.project,"code.lua").isFile())
                    throw new IOException("缺少入口 code.lua");
            }
            result.name = ProjectStore.available(store.projects,result.name).getName();
            return result;
        } catch (Exception failure) {
            result.close();
            throw failure;
        }
    }

    File install(Preview preview) throws Exception {
        try (Preview ignored = preview) {
            return store.create(preview.name, dir ->
                    ProjectArchive.copy(preview.project,dir,ProjectArchive.Mode.BACKUP));
        }
    }

    void saveTo(File project, Uri target, ProjectArchive.Mode mode) throws IOException {
        File archive = ProjectArchive.pack(project, app.getCacheDir(), mode);
        try (OutputStream out = app.getContentResolver().openOutputStream(target,"wt")) {
            if (out == null) throw new IOException("无法打开目标文件");
            Files.copy(archive.toPath(),out);
        } finally {
            ProjectStore.cleanup(archive);
        }
    }
}
