package mituran.gglua.tool.cppstudio;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.SubMenu;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;

import org.eclipse.tm4e.core.registry.IThemeSource;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme;
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage;
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry;
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry;
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry;
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel;
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.SelectionMovement;
import mituran.gglua.tool.EditorChrome;
import mituran.gglua.tool.EditorFind;
import mituran.gglua.tool.R;
import mituran.gglua.tool.SheetBuilder;
import mituran.gglua.tool.storage.SafeFileWriter;

/**
 * Project-aware C++17 editor. It keeps the project-relative safety checks of the
 * new studio editor while providing the old C++ editor's Sora/TextMate engine,
 * themes, persisted display settings, editing tools, symbols and backups.
 */
public final class CppSourceEditorActivity extends AppCompatActivity {
    private static final String TAG = "CppSourceEditor";
    private static final long AUTO_SAVE_INTERVAL_MS = 30_000;
    private static final long DRAFT_DELAY_MS = 1_200;

    private static final String[] SYMBOLS = {
            "Tab", "←", "→", ";", "{", "(", "[", "=", "//", ",", ".", ":", "#", "<", ">",
            "↑", "↓", "缩进", "减缩进", ")", "]", "}", "+", "-", "*", "/", "%", "!", "&", "|", "~", "^", "?"
    };

    private File projectDir;
    private File file;
    private String titleText;
    private String original = "";
    private boolean dirty;
    private boolean discarding;
    private String lastBackupContent;

    private CodeEditor editor;
    private TextView titleView;
    private TextView statusView;
    private CppEditorSettings settings;
    private CppEditorStorage storage;
    private Handler main;
    private final Runnable draftTask = this::checkpointDraft;
    private final Runnable autoSaveTask = new Runnable() {
        @Override public void run() {
            if (main != null) main.postDelayed(this, AUTO_SAVE_INTERVAL_MS);
            maintainAutomatically();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String project = getIntent() == null ? null : getIntent().getStringExtra("project");
        String relative = getIntent() == null ? null : getIntent().getStringExtra("relative");
        if (project == null || relative == null) { finish(); return; }
        try {
            File root = new File(project).getCanonicalFile();
            File target = new File(root, relative).getCanonicalFile();
            if (!target.getPath().startsWith(root.getPath() + File.separator))
                throw new Exception("文件路径越界");
            if (!target.isFile()) throw new Exception("源文件不存在");
            projectDir = root;
            file = target;
            original = CppProject.readText(file);
        } catch (Exception failure) {
            Toast.makeText(this, "无法打开文件：" + failure.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        setContentView(R.layout.activity_cpp_source_editor);
        titleView = findViewById(R.id.cpp_editor_title);
        statusView = findViewById(R.id.cpp_editor_status);
        editor = findViewById(R.id.editor);
        titleText = getIntent().getStringExtra("title");
        if (TextUtils.isEmpty(titleText)) titleText = file.getName();
        titleView.setText(titleText);
        ((TextView) findViewById(R.id.cpp_editor_subtitle)).setText(relative);
        findViewById(R.id.cpp_switch_file).setContentDescription("切换文件，当前为 " + titleText + "，" + relative);

        try {
            configureTextMate();
        } catch (Exception failure) {
            // Plain Sora editing still works if a custom asset is unavailable.
            Log.e(TAG, "C++ syntax highlighting failed to load", failure);
            Toast.makeText(this, "C++ 语法高亮加载失败，已使用纯文本编辑", Toast.LENGTH_LONG).show();
        }
        editor.setPinLineNumber(true);
        EditorChrome.attach(this, editor);
        editor.setHighlightBracketPair(true);
        editor.getProps().highlightMatchingDelimiters = true;
        editor.getProps().boldMatchingDelimiters = true;
        editor.getProps().symbolPairAutoCompletion = true;
        editor.getProps().autoIndent = true;
        editor.getProps().deleteEmptyLineFast = true;

        settings = new CppEditorSettings(this, editor);
        settings.loadEditorSettings();

        editor.setText(original);
        // Sora normalizes line endings. Compare against the buffer's initial form,
        // not the raw file, so a CRLF file is not marked dirty immediately.
        original = editor.getText().toString();
        storage = new CppEditorStorage(projectDir, file);
        main = new Handler(Looper.getMainLooper());

        editor.subscribeAlways(io.github.rosemoe.sora.event.ContentChangeEvent.class,
                event -> onDocumentChanged());
        wireEditor();
        initSymbolBar();
        renderDirtyState();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { requestClose(); }
        });
        main.postDelayed(autoSaveTask, AUTO_SAVE_INTERVAL_MS);
        recoverDraftIfAny();
        int line = getIntent().getIntExtra("diagnosticLine", 0);
        int column = getIntent().getIntExtra("diagnosticColumn", 0);
        if (line > 0) editor.post(() -> jumpToPosition(line, column));
    }

    /** Same TextMate setup as CodeEditorCpp/CodeEditorLua, now inside the new studio. */
    private void configureTextMate() throws Exception {
        FileProviderRegistry.getInstance().addFileProvider(
                new AssetsFileResolver(getApplicationContext().getAssets()));
        ThemeRegistry registry = ThemeRegistry.getInstance();
        String theme = "blueprint";
        String themePath = "textmate/" + theme + ".json";
        ThemeModel model = new ThemeModel(
                IThemeSource.fromInputStream(FileProviderRegistry.getInstance().tryGetInputStream(themePath),
                        themePath, null), theme);
        registry.loadTheme(model);
        registry.setTheme(theme);
        GrammarRegistry.getInstance().loadGrammars("textmate/language.json");
        editor.setColorScheme(TextMateColorScheme.create(registry));
        EditorChrome.theme(editor, theme);
        editor.setEditorLanguage(CppCompletionLanguage.forProject(
                TextMateLanguage.create("source.cpp", true), this, projectDir));
        CppCompletionLanguage.configureCompletion(editor);
    }

    private void wireEditor() {
        findViewById(R.id.cpp_switch_file).setOnClickListener(v -> showProjectFiles());
        findViewById(R.id.editor_position).setOnClickListener(v -> showGotoLineDialog());
        findViewById(R.id.cpp_wrap).setOnClickListener(v -> { settings.toggleWordWrap(); updateWrapAction(); });
        updateWrapAction();
        findViewById(R.id.cpp_editor_back).setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        findViewById(R.id.cpp_btn_save).setOnClickListener(v -> {
            if (save(true)) Toast.makeText(this, "保存成功", Toast.LENGTH_SHORT).show();
            else showSaveFailure(false);
        });
        findViewById(R.id.cpp_btn_compile).setOnClickListener(v -> saveAndCompile());
        findViewById(R.id.cpp_btn_manage).setOnClickListener(v -> showManageMenu(v));
        findViewById(R.id.cpp_btn_undo).setOnClickListener(v -> { editor.undo(); editor.ensureSelectionVisible(); });
        findViewById(R.id.cpp_btn_redo).setOnClickListener(v -> { editor.redo(); editor.ensureSelectionVisible(); });
        findViewById(R.id.cpp_btn_copy).setOnClickListener(v -> editor.copyText());
        findViewById(R.id.cpp_btn_paste).setOnClickListener(v -> editor.pasteText());
        findViewById(R.id.cpp_btn_find).setOnClickListener(v -> EditorFind.show(this, editor, true));
        findViewById(R.id.cpp_btn_outline).setOnClickListener(v -> showOutline());
        findViewById(R.id.cpp_btn_edit).setOnClickListener(v -> showEditMenu(v));
        String compileModule = getIntent().getStringExtra("compileModule");
        findViewById(R.id.cpp_btn_compile).setVisibility(TextUtils.isEmpty(compileModule) ? View.GONE : View.VISIBLE);
    }

    private void updateWrapAction() {
        TextView wrap = findViewById(R.id.cpp_wrap);
        boolean enabled = editor.isWordwrap();
        wrap.setText(R.string.cpp_ui_wrap);
        wrap.setSelected(enabled);
        wrap.setTextColor(getColor(enabled ? R.color.accent_blue : R.color.muted));
        wrap.setContentDescription(enabled ? "关闭自动换行" : "开启自动换行");
    }

    private void showProjectFiles() {
        try {
            CppProject project = CppProject.open(projectDir);
            List<Intent> targets = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            String currentId = getIntent().getStringExtra("compileModule");
            String relative = getIntent().getStringExtra("relative");
            for (CppProject.Module m : project.modules) {
                if (!m.hasSource() || m.id.equals(currentId) || !project.source(m).isFile()) continue;
                labels.add(m.name + "  ·  " + m.source);
                targets.add(targetFile("src/" + m.source, m.name, m.id));
            }
            int modules = targets.size();
            for (File header : project.headerFiles()) {
                String path = projectDir.toPath().relativize(header.toPath()).toString()
                        .replace(File.separatorChar, '/');
                if (path.equals(relative)) continue;
                labels.add(path);
                targets.add(targetFile(path, header.getName(), null));
            }
            if (targets.isEmpty()) {
                Toast.makeText(this, "工程里没有其他可编辑的文件", Toast.LENGTH_SHORT).show();
                return;
            }
            int[] icons = new int[targets.size()];
            for (int i = 0; i < icons.length; i++) icons[i] = i < modules ? R.drawable.bp_filecode : R.drawable.bp_braces;
            new SheetBuilder(this).icons(icons).setTitle("切换文件")
                    .setItems(labels.toArray(new String[0]), (dialog, which) -> requestSwitch(targets.get(which)))
                    .setNegativeButton("取消", null).show();
        } catch (Exception e) {
            Toast.makeText(this, "读取工程失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private Intent targetFile(String path, String title, String module) {
        // Forward the original result target, so switching files never stacks editors.
        return new Intent(this, CppSourceEditorActivity.class).addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)
                .putExtra("project", projectDir.getAbsolutePath()).putExtra("relative", path)
                .putExtra("title", title).putExtra("compileModule", module);
    }

    private void requestSwitch(Intent target) {
        if (!dirty) {
            startActivity(target);
            finish();
            return;
        }
        new SheetBuilder(this).setTitle("保存后切换？")
                .setMessage("当前文件有未保存的修改。保存后将打开「" + target.getStringExtra("title") + "」。")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("保存并切换", (dialog, which) -> {
                    if (save(true)) {
                        startActivity(target);
                        finish();
                    } else showSaveFailure(false);
                }).show();
    }

    // ---------------------------------------------------------------------
    // Editor settings and menus

    private void showEditMenu(View anchor) {
        PopupMenu popup = new SheetBuilder.MenuSheet(this, anchor, "编辑");
        Menu menu = popup.getMenu();
        menu.add(0, 1, 0, "全选");
        menu.add(0, 2, 0, "跳转到行");
        menu.add(0, 3, 0, "函数与类型大纲");
        menu.add(0, 4, 0, "注释 / 取消注释");
        menu.add(0, 5, 0, "复制当前行");
        menu.add(0, 6, 0, "删除当前行");
        menu.add(0, 7, 0, "上移当前行");
        menu.add(0, 8, 0, "下移当前行");
        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: editor.selectAll(); break;
                case 2: showGotoLineDialog(); break;
                case 3: showOutline(); break;
                case 4: CppLineActions.apply(editor, CppLineActions.Action.COMMENT); break;
                case 5: CppLineActions.apply(editor, CppLineActions.Action.DUPLICATE); break;
                case 6: CppLineActions.apply(editor, CppLineActions.Action.DELETE); break;
                case 7: CppLineActions.apply(editor, CppLineActions.Action.UP); break;
                case 8: CppLineActions.apply(editor, CppLineActions.Action.DOWN); break;
                default: return false;
            }
            return true;
        });
        popup.show();
    }

    private void showManageMenu(View anchor) {
        PopupMenu popup = new SheetBuilder.MenuSheet(this, anchor, "编辑器菜单");
        Menu menu = popup.getMenu();
        menu.add(0, 1, 0, "插入代码模板");
        menu.add(0, 2, 0, "手动备份");
        menu.add(0, 3, 0, "历史版本");
        menu.add(0, 4, 0, "API / 控件补全");
        menu.add(0, 5, 0, "检查悬浮窗引用");
        SubMenu editorSettings = menu.addSubMenu(0, 10, 0, "编辑器设置");
        editorSettings.add(0, 11, 0, "主题设置");
        editorSettings.add(0, 12, 0, "字体大小");
        editorSettings.add(0, 13, 0, "显示行号");
        editorSettings.add(0, 14, 0, "自动换行");
        editorSettings.add(0, 15, 0, settings.getAutoSaveMenuTitle());
        editorSettings.add(0, 16, 0, settings.getAutoBackupMenuTitle());
        menu.add(0, 20, 0, "关于");
        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: showTemplatePicker(); break;
                case 2: backup(true); break;
                case 3: showHistory(); break;
                case 4: showCppCompletion(); break;
                case 5: showUiConsistency(); break;
                case 11: settings.showThemeSettings(); break;
                case 12: settings.showFontSizeDialog(); break;
                case 13: settings.toggleLineNumbers(); break;
                case 14: settings.toggleWordWrap(); updateWrapAction(); break;
                case 15: settings.toggleAutoSave(); break;
                case 16: settings.toggleAutoBackup(); break;
                case 20: showAboutDialog(); break;
                default: return false;
            }
            return true;
        });
        popup.show();
    }

    private void showCppCompletion() {
        try {
            CppApiManifest manifest = CppApiManifest.load(this);
            File sdk = new File(projectDir, "include/ggtool.h");
            if (!sdk.isFile()) { toastEditor("未安装高级 SDK。文本编辑不受影响"); return; }
            int actualVersion = CppApiManifest.headerApiVersion(CppProject.readText(sdk));
            if (!CppApiManifest.isCompatible(manifest.apiVersion, actualVersion)) {
                toastEditor("API 清单与项目 SDK 版本不一致（" + manifest.apiVersion + " / " + actualVersion
                        + "），已停用补全，编辑器仍可正常使用");
                return;
            }
            File search = new File(projectDir, "include/ggsearch.h");
            int searchVersion = search.isFile()
                    ? CppApiManifest.searchHeaderApiVersion(CppProject.readText(search)) : -1;
            boolean searchReady = manifest.searchApiVersion > 0
                    && CppApiManifest.isSearchCompatible(manifest.searchApiVersion, searchVersion);
            File host = new File(projectDir, "include/gghost.h");
            int hostVersion = host.isFile()
                    ? CppApiManifest.hostHeaderApiVersion(CppProject.readText(host)) : -1;
            boolean hostReady = searchReady && manifest.hostApiVersion > 0
                    && CppApiManifest.isHostCompatible(manifest.hostApiVersion, hostVersion);
            int line = editor.getCursor().getLeftLine();
            int column = editor.getCursor().getLeftColumn();
            String lineText = editor.getText().getLine(line).toString();
            if (editor.getCursor().getLeft() != editor.getCursor().getRight()) {
                toastEditor("请先取消选区，避免替换已有表达式"); return;
            }
            CppCompletionEdit.Token token = CppCompletionEdit.at(lineText, column);
            final String prefix = token.prefix;
            List<CppApiManifest.Item> candidates = new ArrayList<>();
            for (CppApiManifest.Item item : manifest.items) {
                if ("ggsearch.h".equals(item.header) && !searchReady) continue;
                if ("gghost.h".equals(item.header) && !hostReady) continue;
                if ((token.owner.isEmpty() || ownerMatches(token.owner, item))
                        && (prefix.isEmpty() || completionLeaf(item.insert).regionMatches(true, 0,
                        prefix, 0, prefix.length()))) candidates.add(item);
            }
            File bindings = new File(projectDir, "include/ggui_bindings.h");
            List<CppApiManifest.Item> bindingItems = new ArrayList<>();
            if (bindings.isFile()) {
                bindingItems.addAll(CppApiManifest.bindings(CppProject.readText(bindings)));
                for (CppApiManifest.Item item : bindingItems)
                    if ((token.owner.isEmpty() || ownerMatches(token.owner, item))
                            && (prefix.isEmpty() || completionLeaf(item.insert).regionMatches(true, 0,
                            prefix, 0, prefix.length()))) candidates.add(item);
            }
            if (candidates.isEmpty()) { toastEditor("没有匹配的补全项"); return; }
            String[] labels = new String[candidates.size()];
            for (int i = 0; i < labels.length; i++) {
                CppApiManifest.Item item = candidates.get(i);
                labels[i] = item.label + "  ·  " + item.detail + "  ·  " + item.header;
            }
            new SheetBuilder(this).setTitle("C++ 补全 · " + manifest.items.size() + " API · "
                            + bindingItems.size() + " 控件绑定")
                    .setItems(labels, (dialog, index) -> {
                        CppApiManifest.Item item = candidates.get(index);
                        String insertion = completionLeaf(item.insert);
                        editor.getText().replace(line, token.start, line, token.end, insertion);
                        editor.setSelection(line, token.start + insertion.length());
                        editor.ensureSelectionVisible();
                    }).setNegativeButton("关闭", null).show();
        } catch (Exception failure) {
            toastEditor("补全清单不可用，文本编辑仍可继续：" + failure.getMessage());
        }
    }

    private void toastEditor(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private static String completionLeaf(String value) {
        String text = value == null ? "" : value;
        int generic = text.indexOf('<');
        if (generic >= 0) text = text.substring(0, generic);
        int split = Math.max(text.lastIndexOf("::"), Math.max(text.lastIndexOf('.'), text.lastIndexOf("->")));
        return split < 0 ? text : text.substring(split + (text.startsWith("->", split) ? 2 : 1));
    }

    private static boolean ownerMatches(String owner, CppApiManifest.Item item) {
        String label = item == null ? "" : item.label;
        int generic = label.indexOf('<');
        String value = generic >= 0 ? label.substring(0, generic) : label;
        int split = Math.max(value.lastIndexOf("::"), value.lastIndexOf('.'));
        if (split < 0) {
            return "ggui_bindings".equals(owner) && item != null
                    && "ggui_bindings.h".equals(item.header);
        }
        String candidateOwner = value.substring(0, split).replaceAll("\\s+", "");
        String current = owner == null ? "" : owner.replaceAll("\\s+", "");
        if (current.equals("gg::search")) current = "ggtool::search";
        else if (current.startsWith("gg::search::")) current = "ggtool::search::" + current.substring(12);
        else if (current.equals("gg::host")) current = "ggtool::host";
        else if (current.startsWith("gg::host::")) current = "ggtool::host::" + current.substring(10);
        return current.equals(candidateOwner) || current.endsWith("::" + candidateOwner)
                || (candidateOwner.equals("ggtool::script") && current.equals("gg"))
                || (candidateOwner.equals("gg") && current.endsWith("ggtool::script"));
    }

    private void showUiConsistency() {
        try {
            CppProject project = CppProject.openExisting(projectDir);
            String moduleId = getIntent().getStringExtra("compileModule");
            List<CppUiConsistency.Issue> issues = CppUiConsistency.check(
                    editor.getText().toString(), project.overlay, moduleId);
            if (issues.isEmpty()) {
                toastEditor("没有发现明显的悬浮窗 ID、事件或类型问题。最终行为仍以实际编译为准");
                return;
            }
            StringBuilder message = new StringBuilder("以下仅为编辑辅助提示，不会替代真实编译：\n\n");
            for (CppUiConsistency.Issue issue : issues) message.append("• ").append(issue.message).append('\n');
            new SheetBuilder(this).setTitle("悬浮窗与源码检查").setMessage(message.toString())
                    .setPositiveButton("知道了", null).show();
        } catch (Exception failure) {
            toastEditor("无法读取悬浮窗方案，源码仍可正常编辑：" + failure.getMessage());
        }
    }

    private void showGotoLineDialog() {
        EditText input = new EditText(this);
        input.setHint("行号（1–" + editor.getLineCount() + "）");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSelectAllOnFocus(true);
        input.setTextColor(Color.rgb(19, 32, 51));
        input.setHintTextColor(Color.rgb(100, 116, 139));
        int pad = dp(20);
        input.setPadding(pad, pad / 2, pad, pad / 2);
        new SheetBuilder(this).setTitle("行号跳转").setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("跳转", (dialog, which) -> {
                    String value = input.getText().toString().trim();
                    if (value.isEmpty()) return;
                    try {
                        if (!jumpToLine(Integer.parseInt(value)))
                            Toast.makeText(this, "请输入 1–" + editor.getLineCount() + " 的有效行号",
                                    Toast.LENGTH_SHORT).show();
                    } catch (NumberFormatException failure) {
                        Toast.makeText(this, "请输入数字", Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    private boolean jumpToLine(int oneBased) {
        if (oneBased < 1 || oneBased > editor.getLineCount()) return false;
        editor.setSelection(oneBased - 1, 0);
        editor.ensureSelectionVisible();
        return true;
    }

    private boolean jumpToPosition(int oneBasedLine, int oneBasedColumn) {
        if (oneBasedLine < 1 || oneBasedLine > editor.getLineCount()) return false;
        int line = oneBasedLine - 1;
        int column = Math.max(0, Math.min(editor.getText().getColumnCount(line), oneBasedColumn - 1));
        editor.setSelection(line, column);
        editor.ensureSelectionVisible();
        return true;
    }

    private void showOutline() {
        List<CppOutline.Entry> entries = CppOutline.parse(editor.getText().toString());
        if (entries.isEmpty()) {
            Toast.makeText(this, "当前文件没有可导航的函数或类型声明", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[entries.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = entries.get(i).label();
        new SheetBuilder(this).setTitle("函数与类型大纲").setItems(labels,
                        (dialog, index) -> jumpToLine(entries.get(index).line))
                .setNegativeButton("关闭", null).show();
    }

    private void showTemplatePicker() {
        List<CppSnippets.Snippet> snippets = CppSnippets.load(this);
        if (snippets.isEmpty()) {
            Toast.makeText(this, "没有可用模板", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[snippets.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = snippets.get(i).name;
        SheetBuilder.chooseTemplate(this, "C++", labels, (index, atCursor) -> {
            CppSnippets.Snippet snippet = snippets.get(index);
            insertSnippet(snippet, atCursor);
        });
    }

    private void insertSnippet(CppSnippets.Snippet snippet, boolean atCursor) {
        if (atCursor) {
            editor.insertText(snippet.code, snippet.code.length());
            editor.ensureSelectionVisible();
        } else {
            String current = editor.getText().toString();
            String prefix = snippet.code;
            String next;
            if (current.isEmpty()) next = prefix;
            else {
                String separator = prefix.endsWith("\n\n") ? "" : prefix.endsWith("\n") ? "\n" : "\n\n";
                next = prefix + separator + current;
            }
            editor.getText().replace(0, editor.getText().length(), next);
            editor.setSelection(0, 0);
            editor.ensureSelectionVisible();
        }
        if (snippet.legacy) Toast.makeText(this,
                "已插入旧版 GG 模板，仅作代码参考；当前模块 ABI 使用 gg_user_entry。",
                Toast.LENGTH_LONG).show();
    }

    private void showAboutDialog() {
        new SheetBuilder(this).setTitle("关于")
                .setMessage("GGtool C++ 源码编辑器\n\n"
                        + "Sora + TextMate C++ 语法高亮，支持主题、字号、行号、自动换行、"
                        + "查找替换、行操作、大纲、符号栏、恢复草稿与历史备份。\n\n"
                        + "编辑项目内 UTF-8 源码；修改不会自动覆盖原文件，除非点击保存或开启了自动保存。")
                .setPositiveButton("确定", null).show();
    }

    // ---------------------------------------------------------------------
    // Symbol bar and line tools

    private void initSymbolBar() {
        LinearLayout container = findViewById(R.id.symbol_container);
        for (String symbol : SYMBOLS) {
            Button button = new Button(this);
            button.setText("(".equals(symbol) ? "()" : "{".equals(symbol) ? "{}" : "[".equals(symbol) ? "[]" : symbol);
            button.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            button.setStateListAnimator(null);
            button.setTextColor(getColor(R.color.ink));
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            int horizontal = dp(8);
            button.setPadding(horizontal, 0, horizontal, 0);
            button.setAllCaps(false);
            button.setMinHeight(0);
            button.setMinWidth(dp(39));
            button.setMinimumHeight(0);
            button.setMinimumWidth(dp(39));
            button.setGravity(Gravity.CENTER);
            button.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x26073ffd),
                    CppUi.rounded(Color.WHITE, dp(7), CppUi.LINE, 1), null));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT);
            params.setMargins(dp(2), dp(3), dp(2), dp(3));
            button.setLayoutParams(params);
            button.setContentDescription("输入 " + symbol);
            button.setOnClickListener(v -> insertSymbol(symbol));
            container.addView(button);
        }
    }

    private void insertSymbol(String symbol) {
        switch (symbol) {
            case "←": editor.moveSelection(SelectionMovement.LEFT); return;
            case "→": editor.moveSelection(SelectionMovement.RIGHT); return;
            case "↑": editor.moveSelection(SelectionMovement.UP); return;
            case "↓": editor.moveSelection(SelectionMovement.DOWN); return;
            case "Tab": editor.indentOrCommitTab(); return;
            case "缩进": editor.indentSelection(); return;
            case "减缩进": editor.unindentSelection(); return;
            case "//": CppLineActions.apply(editor, CppLineActions.Action.COMMENT); return;
            default: break;
        }
        String closing = "(".equals(symbol) ? ")" : "[".equals(symbol) ? "]" : "{".equals(symbol) ? "}" : null;
        if (closing != null) {
            // selectionOffset=1 leaves the cursor between the freshly inserted pair.
            editor.insertText(symbol + closing, 1);
        } else {
            editor.insertText(symbol, symbol.length());
        }
    }

    // ---------------------------------------------------------------------
    // Saving, drafts and lifecycle

    private void onDocumentChanged() {
        if (editor == null || original == null) return;
        String current = editor.getText().toString();
        boolean wasDirty = dirty;
        dirty = !current.equals(original);
        if (main != null) main.removeCallbacks(draftTask);
        renderDirtyState();
        if (dirty) {
            if (main != null) main.postDelayed(draftTask, DRAFT_DELAY_MS);
        } else if (wasDirty) {
            deleteDraftQuietly();
        }
    }

    private void renderDirtyState() {
        if (titleView != null) titleView.setText(dirty ? getString(R.string.cpp_ui_dirty_title, titleText) : titleText);
        if (statusView != null) {
            statusView.setText(dirty ? "未保存" : "已保存");
            statusView.setTextColor(dirty ? getColor(R.color.bp_danger) : getColor(R.color.muted));
        }
    }

    private void setStatus(String value, boolean error) {
        if (statusView == null) return;
        statusView.setText(value);
        statusView.setTextColor(getColor(error ? R.color.bp_danger : R.color.muted));
    }

    private void scheduleDraftNow() {
        if (main == null) return;
        main.removeCallbacks(draftTask);
        if (dirty && !discarding) main.postDelayed(draftTask, DRAFT_DELAY_MS);
    }

    private void checkpointDraft() {
        if (!dirty || discarding || storage == null) return;
        try {
            storage.writeDraft(editor.getText().toString());
        } catch (Exception failure) {
            Log.w(TAG, "draft write failed", failure);
            setStatus("恢复草稿写入失败，请手动保存", true);
        }
    }

    private void deleteDraftQuietly() {
        if (storage == null) return;
        try {
            storage.deleteDraft();
        } catch (Exception failure) {
            Log.w(TAG, "draft delete failed", failure);
        }
    }

    private void recoverDraftIfAny() {
        String draft;
        try {
            draft = storage.readDraft();
        } catch (Exception failure) {
            Log.w(TAG, "draft read failed", failure);
            Toast.makeText(this, "未能读取恢复草稿：" + failure.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        if (draft == null) return;
        if (draft.equals(editor.getText().toString())) {
            deleteDraftQuietly();
            return;
        }
        String current = editor.getText().toString();
        new SheetBuilder(this).setTitle("发现未保存的草稿")
                .setMessage("上次离开编辑器时还有未保存的修改。恢复后仍需保存，也可以直接丢弃草稿。\n\n"
                        + CppEditorStorage.compareDraft(current, draft))
                .setCancelable(false)
                .setNegativeButton("丢弃草稿", (dialog, which) -> deleteDraftQuietly())
                .setPositiveButton("恢复草稿", (dialog, which) -> {
                    restoreText(draft);
                    Toast.makeText(this, "已恢复草稿，请保存", Toast.LENGTH_LONG).show();
                }).show();
    }

    private void restoreText(String text) {
        String current = editor.getText().toString();
        if (current.equals(text)) return;
        editor.getText().replace(0, editor.getText().length(), text);
        editor.hideAutoCompleteWindow();
        editor.ensureSelectionVisible();
    }

    /**
     * Writes the current buffer atomically. quiet=true is used by timer/save-and-
     * exit paths; callers decide whether to show the recoverable failure dialog.
     */
    private boolean save(boolean quiet) {
        if (editor == null || file == null) return false;
        String value = editor.getText().toString();
        if (value.equals(original) && file.isFile()) {
            dirty = false;
            if (main != null) main.removeCallbacks(draftTask);
            deleteDraftQuietly();
            renderDirtyState();
            return true;
        }
        try {
            SafeFileWriter.writeAtomic(file, value.getBytes(StandardCharsets.UTF_8));
            original = value;
            dirty = false;
            if (main != null) main.removeCallbacks(draftTask);
            deleteDraftQuietly();
            renderDirtyState();
            touchProjectInfo();
            return true;
        } catch (Exception failure) {
            Log.e(TAG, "source save failed", failure);
            setStatus("保存失败 · 修改仍在", true);
            if (!quiet) Log.w(TAG, "save failed: " + failure.getMessage());
            return false;
        }
    }

    private void touchProjectInfo() {
        try {
            File info = new File(projectDir, "project_info.json");
            if (!info.isFile()) return;
            JSONObject json = new JSONObject(CppProject.readText(info));
            json.put("lastModified", System.currentTimeMillis());
            SafeFileWriter.writeAtomic(info, json.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception failure) {
            // Source is already safely written; metadata is best effort like the old editor.
            Log.w(TAG, "project_info update failed", failure);
        }
    }

    private void showSaveFailure(boolean exitAfterSave) {
        if (isFinishing() || isDestroyed()) return;
        new SheetBuilder(this).setTitle("文件未能保存")
                .setMessage("当前编辑内容还在，请检查存储权限和剩余空间。也可以先复制代码，再返回编辑。")
                .setNegativeButton("返回编辑", null)
                .setNeutralButton("复制代码", (dialog, which) -> copyAllCode())
                .setPositiveButton("重试保存", (dialog, which) -> {
                    if (save(true)) {
                        if (exitAfterSave) finish();
                        else Toast.makeText(this, "保存成功", Toast.LENGTH_SHORT).show();
                    } else showSaveFailure(exitAfterSave);
                }).show();
    }

    private void copyAllCode() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("C++ source", editor.getText().toString()));
            Toast.makeText(this, "代码已复制", Toast.LENGTH_SHORT).show();
        }
    }

    private void saveAndCompile() {
        String moduleId = getIntent().getStringExtra("compileModule");
        if (TextUtils.isEmpty(moduleId)) return;
        if (!save(true)) { showSaveFailure(false); return; }
        if (CppBuilder.pluginState(this) != 2) {
            Toast.makeText(this, "已保存。编译需要同签名的 GGTool Clang 0.5.0 或更新版本", Toast.LENGTH_LONG).show();
            return;
        }
        setResult(RESULT_OK, new Intent().putExtra("compileModule", moduleId));
        finish();
    }

    private void requestClose() {
        if (dirty) showExitDialog();
        else finish();
    }

    private void showExitDialog() {
        new SheetBuilder(this).setTitle("退出编辑器？")
                .setMessage("是否在退出前保存本次修改？")
                .setPositiveButton("保存并退出", (dialog, which) -> {
                    if (save(true)) finish();
                    else showSaveFailure(true);
                })
                .setNegativeButton("放弃更改", (dialog, which) -> discardAndFinish())
                .setNeutralButton("取消", null).show();
    }

    private void discardAndFinish() {
        discarding = true;
        dirty = false;
        if (main != null) main.removeCallbacks(draftTask);
        deleteDraftQuietly();
        finish();
    }

    @Override protected void onPause() {
        super.onPause();
        if (dirty && !discarding) checkpointDraft();
    }

    @Override protected void onDestroy() {
        if (main != null) {
            main.removeCallbacks(draftTask);
            main.removeCallbacks(autoSaveTask);
        }
        if (isFinishing() && discarding) deleteDraftQuietly();
        if (editor != null) editor.release();
        super.onDestroy();
    }

    // ---------------------------------------------------------------------
    // Automatic maintenance and history

    private void maintainAutomatically() {
        if (discarding || isFinishing() || isDestroyed() || !dirty) return;
        String content = editor.getText().toString();
        if (settings.autoBackup() && !content.equals(lastBackupContent)) backup(false);
        if (settings.autoSave()) {
            if (save(true)) setStatus("已自动保存", false);
            else setStatus("自动保存失败 · 修改仍在", true);
        }
    }

    private boolean backup(boolean manual) {
        try {
            String content = editor.getText().toString();
            File backup = storage.backup(content, manual);
            lastBackupContent = content;
            if (manual) Toast.makeText(this, "手动备份已保存（"
                    + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT)
                    .format(new Date(backup.lastModified())) + "）", Toast.LENGTH_SHORT).show();
            return true;
        } catch (Exception failure) {
            Log.e(TAG, "backup failed", failure);
            if (manual) Toast.makeText(this, "备份失败：" + failure.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private void showHistory() {
        List<CppEditorStorage.Backup> history = storage.history();
        if (history.isEmpty()) {
            Toast.makeText(this, "暂无备份，可在菜单中手动备份或开启自动备份", Toast.LENGTH_LONG).show();
            return;
        }
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM);
        String[] labels = new String[history.size()];
        for (int i = 0; i < labels.length; i++) {
            CppEditorStorage.Backup entry = history.get(i);
            labels[i] = (entry.manual ? "手动 · " : "自动 · ") + format.format(new Date(entry.time));
        }
        new SheetBuilder(this).setTitle("历史版本（" + history.size() + "）").setItems(labels, (dialog, index) -> {
            CppEditorStorage.Backup entry = history.get(index);
            try {
                showBackup(entry, CppProject.readText(entry.file), true);
            } catch (Exception failure) {
                Toast.makeText(this, "无法读取该备份：" + failure.getMessage(), Toast.LENGTH_LONG).show();
            }
        }).setNegativeButton("取消", null).show();
    }

    private void showBackup(CppEditorStorage.Backup entry, String backup, boolean compare) {
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM);
        String content = compare ? CppEditorStorage.compare(editor.getText().toString(), backup) : preview(backup);
        new SheetBuilder(this).setTitle((entry.manual ? "手动备份" : "自动备份") + " · " + format.format(new Date(entry.time)))
                .setMessage(content)
                .setNeutralButton(compare ? "查看全文" : "比较", (dialog, which) -> showBackup(entry, backup, !compare))
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复到编辑器", (dialog, which) -> {
                    restoreText(backup);
                    Toast.makeText(this, "已恢复到编辑器，可撤销；保存后才会写入项目文件",
                            Toast.LENGTH_LONG).show();
                }).show();
    }

    private static String preview(String text) {
        final int limit = 20_000;
        if (text.length() <= limit) return text;
        return text.substring(0, limit) + "\n\n… 仅预览前 " + limit + " 个字符（备份文件保持完整）";
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
