package mituran.gglua.tool.cppstudio;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import java.io.OutputStream;
import mituran.gglua.tool.R;

/** Launcher and observer sheet for the separate, offline study APK. */
public final class PracticeActivity extends AppCompatActivity {
    private static final int EXPORT = 10;
    private static final String[] GOALS = {
        "从简易模式选择「基址 + 偏移」，创建「我的练习」。按下方参数填写，核对完整预览，保存并编译。",
        "新建「纠错练习」，沿用第一项参数。先把固定新值填成 4294967296，尝试预览。说说提示的含义，再改回 0x12345678。核对模块名、偏移和旧值。预览成功后放弃本次新建。",
        "打开「我的练习」的普通源码。向观察者指出决定新值的参数，说明它的用途。直接把新值改成 0x12345679，再编译一次。"
    };
    private static final String[] NOTES = {
        "记录找到入口的过程、编译结果、卡住的位置及提示原话。",
        "记录对错误的解释、修正后保留的字段及额外提示。",
        "记录参与者指出的参数、用途、实际改动和提示原话。"
    };
    private SharedPreferences p;
    private LinearLayout page;
    private boolean busy;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        p = PracticeRecord.data(this);
    }

    @Override protected void onResume() {
        super.onResume();
        if (busy) return;
        int step = PracticeRecord.active(p);
        if (step < 0) { show(); return; }
        PracticeRecord.returned(this);
        busy = true;
        frame("正在核对练习记录");
        new Thread(() -> {
            String summary = PracticeRecord.inspect(getApplicationContext(), step);
            p.edit().putString("summary" + step, summary).apply();
            runOnUiThread(() -> { busy = false; if (!isDestroyed() && !isFinishing()) show(); });
        }, "practice-review").start();
    }

    private int dp(int n) { return CppUi.dp(this, n); }
    private TextView label(String s, float size, int color, boolean bold) {
        TextView t = CppUi.text(this, s, size, color, bold);
        t.setLineSpacing(dp(2), 1.08f);
        return t;
    }
    private void add(LinearLayout parent, View v, int gap) {
        parent.addView(v, CppUi.marginParams(-1, -2, 0, dp(gap), 0, 0));
    }
    private LinearLayout card() {
        LinearLayout panel = CppUi.card(this);
        add(page, panel, 14);
        return panel;
    }
    private Button action(String title, boolean primary, Runnable run) {
        Button button = CppUi.button(this, title, primary);
        button.setTextSize(15);
        button.setMinimumHeight(dp(50));
        button.setOnClickListener(v -> { if (!busy) run.run(); });
        add(page, button, 12);
        return button;
    }
    private void frame(String title) {
        ScrollView scroller = new ScrollView(this);
        scroller.setFitsSystemWindows(true);
        scroller.setBackgroundColor(CppUi.BG);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(22), dp(20), dp(32));
        scroller.addView(page, new ScrollView.LayoutParams(-1, -2));
        setContentView(scroller);
        TextView brand = label("C++    /    上手体验", 13, CppUi.ACCENT, true);
        brand.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.practice_icon, 0, 0, 0);
        brand.setCompoundDrawablePadding(dp(12));
        brand.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(brand);
        add(page, label(title, 26, CppUi.INK, true), 18);
    }

    private void show() {
        if (!p.contains("id")) { welcome(); return; }
        int step = p.getInt("step", 0);
        if (step == 3) { finishPage(); return; }
        boolean started = p.contains("start" + step);
        int status = CppBuilder.pluginState(this);
        frame(PracticeRecord.TASKS[step]);
        LinearLayout track = CppUi.row(this);
        for (int i = 0; i < 3; i++) {
            View piece = new View(this);
            piece.setBackground(CppUi.rounded(i <= step ? CppUi.ACCENT : CppUi.LINE, dp(3), 0, 0));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(4), 1);
            if (i > 0) lp.leftMargin = dp(6);
            track.addView(piece, lp);
        }
        add(page, track, 12);
        LinearLayout task = card();
        task.addView(label("任务  " + (step + 1) + " / 3", 13, CppUi.ACCENT, true));
        add(task, label(GOALS[step], 16, CppUi.INK, false), 8);
        if (step != 2) {
            add(task, CppUi.divider(this), 14);
            pair(task, "库名", "libvmpfixture.so");
            pair(task, "模块偏移", "0x3B0C");
            pair(task, "附加偏移", "0");
            pair(task, "数据类型", CppBaseOffsetRecipe.Type.U32.label);
            pair(task, "固定新值", step == 0 ? "0x12345678" : "4294967296");
            pair(task, "期望旧值", "888");
        }
        add(page, label("完成后从项目页返回这里。只需编译，无需运行。", 13, CppUi.MUTED, false), 14);
        if (status != 2) pluginNotice(status);
        action(started ? "继续本项" : "开始任务 " + (step + 1), true, () -> {
            PracticeRecord.enter(this, step);
            startActivity(new Intent(this, CppProjectActivity.class)
                    .putExtra("path", PracticeRecord.project(this).getAbsolutePath()));
        }).setEnabled(status == 2);
        if (started) {
            add(page, label(p.getString("summary" + step, "请核对任务结果。"), 14, CppUi.INK, false), 14);
            action("观察者记录", false, () -> observer(step));
        }
    }

    private void pair(LinearLayout parent, String key, String value) {
        LinearLayout line = CppUi.row(this);
        line.addView(label(key, 14, CppUi.MUTED, false), new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = label(value, 14, CppUi.INK, true);
        v.setTypeface(Typeface.MONOSPACE);
        line.addView(v);
        add(parent, line, 9);
    }
    private void welcome() {
        frame("从表单到第一份源码");
        add(page, label("在独立的练习项目完成三项任务。可以看界面提示，遇到困难也可以如实记录。", 15, CppUi.MUTED, false), 8);
        LinearLayout tasks = card();
        for (int i = 0; i < 3; i++) {
            if (i > 0) add(tasks, CppUi.divider(this), 14);
            add(tasks, label("0" + (i + 1) + "     " + PracticeRecord.TASKS[i], 16, CppUi.INK, true), i == 0 ? 0 : 14);
        }
        int status = CppBuilder.pluginState(this);
        if (status != 2) { pluginNotice(status); return; }
        add(page, label("●  编译插件已就绪", 14, CppUi.OK, true), 18);
        add(page, label("开始任务后，本机记录时间、练习页面、编译摘要、指定参数差异和越界输入框截图。结果由观察者填写。只在你选择导出时保存到指定位置。", 13, CppUi.MUTED, false), 10);
        action("同意记录并创建练习项目", true, () -> {
            try { PracticeRecord.create(this); show(); }
            catch (Exception e) { toast("创建失败，请检查插件与可用空间。"); }
        });
    }
    private void pluginNotice(int status) {
        LinearLayout info = card();
        info.addView(label(status == 0 ? "未安装编译插件" : "编译插件不兼容", 16, CppUi.WARN, true));
        add(info, label("请安装同签名的 GGTool Clang 0.5.0 或更新版本，打开一次后回到这里。", 14, CppUi.INK, false), 6);
        action("重新检查", false, this::show);
    }

    private void observer(int step) {
        LinearLayout body = CppUi.card(this);
        RadioGroup ratings = new RadioGroup(this);
        for (String result : PracticeRecord.RESULTS) {
            RadioButton option = new RadioButton(this);
            option.setId(View.generateViewId());
            option.setText(result);
            ratings.addView(option);
        }
        body.addView(ratings);
        EditText notes = new EditText(this);
        notes.setTextSize(14);
        notes.setHint(NOTES[step]);
        notes.setMinLines(3);
        notes.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1200)});
        notes.setGravity(Gravity.TOP);
        add(body, notes, 8);
        CheckBox first = new CheckBox(this);
        first.setText("已确认是首次使用者");
        if (step == 0) body.addView(first);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("观察记录 · " + PracticeRecord.TASKS[step])
                .setView(scroll).setNegativeButton("返回", null)
                .setPositiveButton(step < 2 ? "保存并继续" : "完成记录", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            RadioButton rating = ratings.findViewById(ratings.getCheckedRadioButtonId());
            if (rating == null) { toast("请选择实际完成情况"); return; }
            String note = notes.getText().toString().trim();
            if (note.isEmpty()) { notes.setError("请补充实际操作、卡点或说明"); return; }
            SharedPreferences.Editor edit = p.edit().putString("result" + step, rating.getText().toString())
                    .putString("notes" + step, note).putInt("step", step + 1);
            if (step == 0) edit.putBoolean("first", first.isChecked());
            edit.apply();
            dialog.dismiss();
            show();
        });
    }
    private void finishPage() {
        frame("三项记录已保存");
        add(page, label("匿名编号  " + p.getString("id", "") + (p.getBoolean("first", false) ? "   ·   已确认首次使用" : "   ·   首次使用未确认"), 14, CppUi.MUTED, false), 10);
        for (int i = 0; i < 3; i++) {
            LinearLayout item = card();
            item.addView(label(PracticeRecord.TASKS[i] + "   ·   " + p.getString("result" + i, ""), 15, CppUi.INK, true));
            add(item, label(p.getString("summary" + i, "请人工核对"), 13, CppUi.MUTED, false), 6);
        }
        add(page, label("请由观察者复核报告。导出的 ZIP 包含 Markdown 记录和已采集的字段截图。", 13, CppUi.MUTED, false), 14);
        action("导出记录 ZIP", true, () -> {
            Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/zip").putExtra(Intent.EXTRA_TITLE, "G2a-" + p.getString("id", "") + ".zip");
            try { startActivityForResult(save, EXPORT); }
            catch (android.content.ActivityNotFoundException e) { toast("系统文件选择器不可用，记录仍在本机。"); }
        });
        if (p.getBoolean("exported", false)) {
            add(page, label("已导出本轮记录", 14, CppUi.OK, true), 12);
            action("准备下一位参与者", false, () -> new AlertDialog.Builder(this)
                    .setMessage("请确认已保存导出的 ZIP。继续后将使用新的匿名编号，当前报告无法再次导出。")
                    .setNegativeButton("取消", null).setPositiveButton("新一轮", (d, w) -> {
                        p.edit().clear().apply(); show();
                    }).show());
        }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != EXPORT || result != RESULT_OK || data == null || data.getData() == null) return;
        busy = true;
        new Thread(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                if (out == null) throw new java.io.IOException();
                PracticeRecord.write(this, out);
                p.edit().putBoolean("exported", true).apply();
            } catch (Exception e) {
                runOnUiThread(() -> toast("导出失败，记录已保留，可重试。"));
            } finally {
                runOnUiThread(() -> { busy = false; if (!isFinishing() && !isDestroyed()) show(); });
            }
        }, "practice-export").start();
    }
    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }
}
