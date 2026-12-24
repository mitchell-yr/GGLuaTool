package mituran.gglua.tool.cppstudio;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Evidence and observer decisions are kept separate. No automatic usability verdict. */
final class PracticeRecord {
    static final String[] TASKS = {"首次生成", "纠正字段错误", "手改源码并重编"};
    static final String[] RESULTS = {"独立完成", "经提示完成", "未完成"};
    static final String OLD = "constexpr gg::u32 kNewValue = 0x12345678u;";
    static final String NEW = "constexpr gg::u32 kNewValue = 0x12345679u;";
    private PracticeRecord() {}

    static SharedPreferences data(Context c) { return c.getSharedPreferences("practice", 0); }
    static File folder(Context c) { return new File(c.getFilesDir(), data(c).getString("id", "pending")); }
    static File project(Context c) { return new File(folder(c), "上手练习"); }
    static File picture(Context c) { return new File(folder(c), "range.png"); }

    static void create(Context c) throws Exception {
        String id = UUID.randomUUID().toString().substring(0, 8);
        File dir = new File(c.getFilesDir(), id);
        if (!dir.mkdir() || !new File(dir, "上手练习").mkdir()) throw new IOException("无法创建练习目录");
        String plugin = c.getPackageManager().getPackageInfo(CppBuilder.PLUGIN, 0).versionName;
        data(c).edit().clear().putString("id", id).putString("plugin", plugin).apply();
    }

    static int active(SharedPreferences p) {
        return p.getBoolean("running", false) ? p.getInt("step", 0) : -1;
    }

    static String time(long ms) {
        return ms == 0 ? "未记录" : new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(new Date(ms));
    }

    static void event(Context c, String description) {
        SharedPreferences p = data(c);
        int step = active(p);
        if (step < 0) return;
        String key = "events" + step;
        String old = p.getString(key, "");
        if (old.length() < 8000)
            p.edit().putString(key, old + "- " + time(System.currentTimeMillis()) + "  " + description + "\n").apply();
    }

    static void enter(Context c, int step) {
        SharedPreferences p = data(c);
        p.edit().putLong("start" + step, p.getLong("start" + step, System.currentTimeMillis()))
                .putBoolean("running", true).remove("end" + step).apply();
        event(c, "进入任务");
    }

    static void returned(Context c) {
        SharedPreferences p = data(c);
        int step = active(p);
        if (step < 0) return;
        event(c, "返回任务卡");
        p.edit().putLong("end" + step, System.currentTimeMillis()).putBoolean("running", false).apply();
    }

    // Called off the UI thread when returning from the workbench.
    static String inspect(Context c, int step) {
        SharedPreferences p = data(c);
        if (step == 1) {
            boolean screenshot = p.getBoolean("range", false) && picture(c).length() > 0;
            boolean corrected = p.getBoolean("preview1", false);
            return (screenshot ? "已留存越界字段截图。" : "未记录到指定的越界提示。")
                    + (corrected ? "修正后的预览与示例一致。" : "未记录到修正后的匹配预览。");
        }
        try {
            CppProject project = CppProject.openExisting(project(c));
            String expected = CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params());
            if (step == 2) expected = expected.replace(OLD, NEW);
            for (CppProject.Module module : project.modules) {
                if (!module.hasSource() || !"我的练习".equals(module.name)) continue;
                if (step == 2 && !module.id.equals(p.getString("module0", ""))) continue;
                if (module.builtAt < p.getLong("start" + step, Long.MAX_VALUE)
                        || !"已编译".equals(module.state(project))
                        || !module.sha256.equals(CppProject.sha256(project.artifact(module)))) continue;
                boolean exact = expected.equals(CppProject.readText(project.source(module)).replace("\r\n", "\n"));
                p.edit().putString("module" + step, module.id).putBoolean("exact" + step, exact)
                        .putString("sha" + step, module.sha256).putLong("built" + step, module.builtAt).apply();
                return exact ? "编译成功，源码与任务参数一致。" : "编译成功，源码与标准示例有差异，请人工核对。";
            }
            return "未找到本项对应的成功编译记录，请观察者核对。";
        } catch (Exception e) { return "无法核对项目文件，请观察者检查编译结果。"; }
    }

    static void write(Context c, OutputStream output) throws IOException {
        SharedPreferences p = data(c);
        StringBuilder md = new StringBuilder("# C++ 首次使用记录\n\n");
        if (c.getPackageName().endsWith(".check")) md.append("**自动化测试数据，不计入参与人数。**\n\n");
        md.append("匿名编号 ").append(p.getString("id", "")).append("  \n")
                .append("设备 ").append(Build.MODEL).append(" · Android ").append(Build.VERSION.RELEASE)
                .append(" · API ").append(Build.VERSION.SDK_INT).append("  \n")
                .append("体验包 1.0 · Clang ").append(p.getString("plugin", "")).append("  \n")
                .append("首次使用者确认 ").append(p.getBoolean("first", false) ? "是" : "未确认").append("\n\n");
        for (int n = 0; n < TASKS.length; n++) {
            md.append("## ").append(n + 1).append(". ").append(TASKS[n]).append("\n\n")
                    .append(time(p.getLong("start" + n, 0))).append(" 至 ").append(time(p.getLong("end" + n, 0)))
                    .append("\n\n").append(p.getString("events" + n, "")).append("\n")
                    .append(p.getString("summary" + n, "未核对")).append("\n\n");
            if (p.contains("sha" + n)) md.append("模块 ").append(p.getString("module" + n, ""))
                    .append(" · ").append(time(p.getLong("built" + n, 0))).append("  \nSO SHA-256 `")
                    .append(p.getString("sha" + n, "")).append("`\n\n");
            if (n == 1 && picture(c).isFile()) md.append("![字段提示](range.png)\n\n");
            if (n == 2 && p.getBoolean("exact0", false) && p.getBoolean("exact2", false))
                md.append("```diff\n-").append(OLD).append("\n+").append(NEW).append("\n```\n\n");
            md.append("观察者评定 **").append(p.getString("result" + n, "未评定")).append("**\n\n")
                    .append("观察记录\n\n    ").append(p.getString("notes" + n, "").replace("\r", "")
                            .replace("\n", "\n    ")).append("\n\n");
        }
        md.append("请人工复核任务步骤、提示、参数解释和证据。此报告不自动判定发布条件。\n");
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry("report.md"));
            zip.write(md.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            if (picture(c).isFile()) {
                zip.putNextEntry(new ZipEntry("range.png"));
                Files.copy(picture(c).toPath(), zip);
                zip.closeEntry();
            }
        }
    }
}
