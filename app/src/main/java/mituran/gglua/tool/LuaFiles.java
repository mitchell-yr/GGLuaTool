package mituran.gglua.tool;

import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.rosemoe.sora.event.ContentChangeEvent;
import io.github.rosemoe.sora.widget.CodeEditor;
import mituran.gglua.tool.luaTool.LuaFormatterWrapper;

final class LuaFiles {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final CodeEditorLua activity;
    private final CodeEditor editor;
    private final LuaDocument doc;
    private final SharedPreferences positions;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ActivityResultLauncher<String> copy;
    private final Runnable draft = this::checkpoint;
    private boolean deciding;
    private boolean discarded;
    private boolean dirty;
    private boolean changed;
    private boolean formatting;
    private int backedUp = -1;
    private int version;

    LuaFiles(CodeEditorLua activity, CodeEditor editor, File file) throws IOException {
        this.activity = activity;
        this.editor = editor;
        doc = new LuaDocument(file, activity.getNoBackupFilesDir());
        positions = activity.getSharedPreferences("lua_positions", 0);
        copy = activity.registerForActivityResult(new ActivityResultContracts.CreateDocument("text/plain"), this::export);
        editor.setText(doc.saved());
        TextView title = activity.findViewById(R.id.editor_filename);
        title.setText(doc.source.getName());
        editor.subscribeAlways(ContentChangeEvent.class, event -> {
            version++;
            changed = true;
            boolean now = doc.dirty(editor.getText());
            if (now != dirty) title.setText(doc.source.getName() + (now ? "  •" : ""));
            dirty = now;
            main.removeCallbacks(draft);
            main.postDelayed(draft, 1200);
        });
        editor.post(this::restorePosition);
        deciding = doc.draft.isFile();
        IO.execute(() -> {
            if (!doc.draft.isFile()) {
                post(() -> deciding = false);
                return;
            }
            try {
                String text = LuaDocument.read(doc.draft);
                post(() -> {
                    if (doc.dirty(text) && !discarded) {
                        deciding = true;
                        preview(text, true);
                    }
                    else deciding = false;
                });
            } catch (IOException | SecurityException e) {
                post(() -> {
                    deciding = false;
                    toast("草稿读取失败");
                });
            }
        });
    }

    private void post(Runnable action) {
        main.post(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) action.run();
        });
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    boolean dirty() { return dirty; }

    boolean save() {
        try {
            if (doc.save(editor.getText().toString())) {
                dirty = false;
                activity.<TextView>findViewById(R.id.editor_filename).setText(doc.source.getName());
                activity.updateProjectLastModified(activity.projectDir().getAbsolutePath());
                checkpoint();
            }
            return true;
        } catch (IOException | SecurityException error) {
            toast("保存失败，" + error.getMessage());
            return false;
        }
    }

    void discard() {
        discarded = true;
        checkpoint();
    }

    private void checkpoint() {
        main.removeCallbacks(draft);
        if (deciding) return;
        String content = discarded || !dirty ? null : editor.getText().toString();
        IO.execute(() -> {
            try {
                if (content == null) java.nio.file.Files.deleteIfExists(doc.draft.toPath());
                else LuaDocument.write(doc.draft, content);
            } catch (IOException | SecurityException error) {
                post(() -> toast("无法更新恢复草稿"));
            }
        });
    }

    void onStop() {
        if (changed || discarded) checkpoint();
        positions.edit().putInt(doc.key + ".line", editor.getCursor().getLeftLine())
                .putInt(doc.key + ".col", editor.getCursor().getLeftColumn())
                .putInt(doc.key + ".x", editor.getOffsetX()).putInt(doc.key + ".y", editor.getOffsetY()).apply();
    }

    private void restorePosition() {
        if (version != 0 || !positions.contains(doc.key + ".line")) return;
        int line = Math.min(positions.getInt(doc.key + ".line", 0), editor.getLineCount() - 1);
        editor.setSelection(line, Math.min(positions.getInt(doc.key + ".col", 0),
                editor.getText().getColumnCount(line)), false);
        editor.getEventHandler().scrollBy(positions.getInt(doc.key + ".x", 0) - editor.getOffsetX(),
                positions.getInt(doc.key + ".y", 0) - editor.getOffsetY(), false);
    }

    void periodic(boolean autoSave, boolean autoBackup) {
        if (deciding || discarded || !changed) return;
        if (autoBackup && backedUp != version) backup(false);
        if (autoSave && dirty) save();
    }

    void backup(boolean manual) {
        String content = editor.getText().toString();
        int snapshot = version;
        IO.execute(() -> {
            try {
                File file = doc.backup(content, manual);
                post(() -> backedUp = snapshot);
                if (manual) post(() -> toast("已备份到 " + file.getName()));
            } catch (IOException | SecurityException error) {
                post(() -> toast("备份失败，请检查项目目录"));
            }
        });
    }

    void saveAs() {
        copy.launch(doc.source.getParentFile().equals(activity.projectDir()) ? activity.projectDir().getName() + ".lua" : doc.source.getName());
    }

    private void export(Uri uri) {
        if (uri == null) return;
        String content = editor.getText().toString();
        IO.execute(() -> {
            try (OutputStream out = activity.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException();
                out.write(content.getBytes(StandardCharsets.UTF_8));
            } catch (IOException | SecurityException error) {
                post(() -> toast("另存失败，当前编辑内容已保留"));
                return;
            }
            post(() -> toast("副本已保存，仍在编辑原项目"));
        });
    }

    void history() {
        IO.execute(() -> {
            File[] files = doc.history();
            DateFormat format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM);
            String[] names = new String[files.length];
            for (int i = 0; i < names.length; i++) {
                names[i] = (files[i].getName().startsWith("code_auto") ? "自动 · " : "备份 · ")
                        + format.format(new Date(files[i].lastModified()));
            }
            post(() -> {
                if (files.length == 0) {
                    toast("暂无备份，可在菜单中手动备份或开启自动备份");
                    return;
                }
                new SheetBuilder(activity).setTitle("历史版本").setItems(names, (dialog, i) ->
                        IO.execute(() -> {
                            try {
                                String text = LuaDocument.read(files[i]);
                                post(() -> preview(text, false));
                            } catch (IOException | SecurityException e) {
                                post(() -> toast("无法打开此备份"));
                            }
                        })).setNegativeButton("取消", null).show();
            });
        });
    }

    private void preview(String text, boolean recovery) {
        preview(text, recovery, recovery);
    }

    private void preview(String text, boolean recovery, boolean compare) {
        int snapshot = version;
        new SheetBuilder(activity).setTitle(recovery ? "发现未保存的草稿" : compare ? "版本比较" : "版本预览")
                .setMessage(compare ? LuaDocument.compare(editor.getText().toString(), text) : text)
                .setCancelable(!recovery)
                .setNeutralButton(compare ? "查看全文" : "比较", (d, i) -> preview(text, recovery, !compare))
                .setNegativeButton(recovery ? "丢弃草稿" : "取消", (d, i) -> {
                    if (recovery) {
                        deciding = false;
                        checkpoint();
                    }
                })
                .setPositiveButton("恢复到编辑器", (d, i) -> {
                    deciding = false;
                    if (snapshot != version) {
                        toast("内容已更改，请重新比较");
                        return;
                    }
                    replace(text);
                    if (recovery) restoreCaretAfterRecovery();
                }).show();
    }

    private void restoreCaretAfterRecovery() {
        int line = Math.min(positions.getInt(doc.key + ".line", 0), editor.getLineCount() - 1);
        editor.setSelection(line, Math.min(positions.getInt(doc.key + ".col", 0),
                editor.getText().getColumnCount(line)));
    }

    private void replace(String text) {
        int line = editor.getCursor().getLeftLine(), col = editor.getCursor().getLeftColumn();
        editor.getText().replace(0, editor.getText().length(), text);
        line = Math.min(line, editor.getLineCount() - 1);
        editor.setSelection(line, Math.min(col, editor.getText().getColumnCount(line)));
        editor.hideAutoCompleteWindow();
    }

    void format() {
        if (formatting) return;
        formatting = true;
        int snapshot = version;
        String source = editor.getText().toString();
        IO.execute(() -> {
            File temp = null;
            try {
                temp = File.createTempFile("lua-format-", ".lua", activity.getCacheDir());
                LuaDocument.write(temp, source);
                if (!LuaFormatterWrapper.formatLuaFile(temp.getPath(), "UTF-8", true)) throw new IOException();
                String result = LuaDocument.read(temp);
                if (result.trim().isEmpty() && !source.trim().isEmpty()) throw new IOException();
                post(() -> {
                    if (snapshot != version) toast("格式化期间已修改，保留最新输入");
                    else if (source.equals(result)) toast("格式无需调整");
                    else {
                        replace(result);
                        toast("格式化完成，可撤销");
                    }
                });
            } catch (Exception e) {
                post(() -> toast("格式化失败，原文已保留"));
            } finally {
                if (temp != null) temp.delete();
                post(() -> formatting = false);
            }
        });
    }
}
