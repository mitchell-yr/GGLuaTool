package mituran.gglua.tool;


import androidx.appcompat.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.InputType;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import org.eclipse.tm4e.core.registry.IThemeSource;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme;
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage;
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry;
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry;
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry;
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel;
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver;
import io.github.rosemoe.sora.widget.CodeEditor;
import mituran.gglua.tool.editor.LuaCompletionLanguage;


public class CodeEditorLua extends AppCompatActivity {

    private static final String PREFS_NAME = "EditorSettings";
    private static final String PREF_RUNNER = "runner";
    private static final String PREF_NATIVE_GG_HINT_DISMISSED = "native_gg_hint_dismissed";

    private static final long AUTO_SAVE_INTERVAL_MS = 30_000; // 30秒自动保存
    private android.os.Handler autoSaveHandler;
    private Runnable autoSaveRunnable;

    private ImageButton btnUndo, btnRedo, btnEdit, btnManage,btnCopy,btnPaste,btnFind,btnSave,btnTutorial;
    private String path,dirPath;
    private CodeEditor codeEditor;
    private LuaFiles files;
    private LinearLayout symbolContainer;

    private LuaDiagnostics diagnostics;
    private LuaCppConversionSheet cppConversion;
    private LuaNavigation navigation;
    private LuaFunctionSearchPopup searchPopup;
    private List<Template> templates;

    private android.app.Dialog logSheet;
    private TextView logTextView;
    private ScrollView logScrollView;
    private ImageButton btnLog;
    private BuildOutputLogManager logManager;
    private LuaCompiler luaCompiler;
    private LuaRunner runner;
    private LuaEditorSettings settings;

    private String[] symbols = {
            ",", ".", "Tab", "←", "→", "↑", "↓", "缩进", "减缩进", "--", "-","(",  "[", "{", "=", "<", ">",
            "+",  "*", "/", "%", "^", "..", ":",")", "]", "}"
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_codeeditor_lua);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        btnUndo = findViewById(R.id.btn_undo);
        btnRedo = findViewById(R.id.btn_redo);
        btnEdit = findViewById(R.id.btn_edit);
        btnManage = findViewById(R.id.btn_manage);
        btnCopy = findViewById(R.id.btn_copy);
        btnPaste = findViewById(R.id.btn_paste);
        btnFind = findViewById(R.id.btn_find);
        btnSave = findViewById(R.id.btn_save);
        btnTutorial = findViewById(R.id.btn_tutorial);

        symbolContainer = findViewById(R.id.symbol_container);

        Bundle bundle = getIntent().getExtras();
        dirPath = bundle.getString("path");
        String module = bundle.getString("module");
        try {
            path = (module == null ? new File(dirPath,"code.lua") :
                    LuaModules.resolve(projectDir(),module)).getAbsolutePath();
        } catch (IOException invalid) {
            Toast.makeText(this,"无效的模块名称",Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        ((android.widget.TextView) findViewById(R.id.editor_project)).setText(new java.io.File(dirPath).getName());
        findViewById(R.id.editor_back).setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        findViewById(R.id.editor_run).setOnClickListener(v -> runScript(false));
        codeEditor = findViewById(R.id.editor);
        try {
            files = new LuaFiles(this, codeEditor, new File(path));
        } catch (IOException | SecurityException e) {
            Toast.makeText(this, "无法读取 UTF-8 脚本，原文件已保留", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        try {
            FileProviderRegistry.getInstance().addFileProvider(
                    new AssetsFileResolver(
                            getApplicationContext().getAssets()
                    )
            );
            var themeRegistry = ThemeRegistry.getInstance();
            var name = "blueprint";
            var themeAssetsPath = "textmate/" + name + ".json";
            var model = new ThemeModel(
                    IThemeSource.fromInputStream(
                            FileProviderRegistry.getInstance().tryGetInputStream(themeAssetsPath), themeAssetsPath, null
                    ),
                    name
            );
            themeRegistry.loadTheme(model);
            ThemeRegistry.getInstance().setTheme(name);

            GrammarRegistry.getInstance().loadGrammars("textmate/language.json");

            codeEditor.setColorScheme(TextMateColorScheme.create(ThemeRegistry.getInstance()));
            EditorChrome.theme(codeEditor, name);

            var languageScopeName = "source.lua";
            var language = TextMateLanguage.create(
                    languageScopeName, true
            );
            codeEditor.setEditorLanguage(new LuaCompletionLanguage(language));
            LuaCompletionLanguage.configureCompletion(codeEditor);

        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        codeEditor.setPinLineNumber(true);
        EditorChrome.attach(this, codeEditor);
        LuaHints.attach(codeEditor, findViewById(R.id.lua_parameter_hint));

        // 加载并应用保存的设置
        settings = new LuaEditorSettings(this, codeEditor);
        settings.loadEditorSettings();

        initSymbolBar();
        initTemplates();
        diagnostics = new LuaDiagnostics(this, codeEditor);
        cppConversion = new LuaCppConversionSheet(this, codeEditor, diagnostics);
        navigation = new LuaNavigation(this, codeEditor, diagnostics);
        codeEditor.setHighlightBracketPair(true);
        codeEditor.getProps().highlightMatchingDelimiters = true;
        codeEditor.getProps().boldMatchingDelimiters = true;
        searchPopup = new LuaFunctionSearchPopup(this);

        logTextView = findViewById(R.id.log_text_view);
        logScrollView = findViewById(R.id.log_scroll_view);
        btnLog = findViewById(R.id.btn_log);
        logTextView.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        findViewById(R.id.sheet_close).setOnClickListener(v -> closeLog());
        initLogManager();
        initLuaCompiler();
        runner = new LuaRunner(this, logManager);
        DebugProject.register(this);

        btnLog.setOnClickListener(v -> openLogSheet());

        findViewById(R.id.btn_clear_log).setOnClickListener(v -> {
            logManager.clear();
            Toast.makeText(this, "日志已清空", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_copy_log).setOnClickListener(v -> copyLogToClipboard());

        // 编译脚本按钮
        findViewById(R.id.btn_compile_script).setOnClickListener(v -> buildOutput());



        btnTutorial.setOnClickListener(v -> {
            searchPopup.show(codeEditor);
        });

        btnSave.setOnClickListener(v -> {
            if (files.save()) Toast.makeText(this, "保存成功", Toast.LENGTH_SHORT).show();
            else showSaveFailure(false);
        });
        btnUndo.setOnClickListener(v -> codeEditor.undo());
        btnRedo.setOnClickListener(v -> codeEditor.redo());
        btnFind.setOnClickListener(v -> EditorFind.show(this, codeEditor, true));
        btnEdit.setOnClickListener(this::showEditMenu);
        btnCopy.setOnClickListener(v -> codeEditor.copyText());
        btnPaste.setOnClickListener(v -> codeEditor.pasteText());
        btnManage.setOnClickListener(this::showManageMenu);

        // 初始化自动保存
        autoSaveHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        autoSaveRunnable = new Runnable() {
            @Override
            public void run() {
                if (!DebugProject.active()) settings.periodic(files);
                autoSaveHandler.postDelayed(this, AUTO_SAVE_INTERVAL_MS);
            }
        };
        autoSaveHandler.postDelayed(autoSaveRunnable, AUTO_SAVE_INTERVAL_MS);

        // Replace deprecated onBackPressed
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (files.dirty()) showExitDialog();
                else finish();
            }
        });
    }

    private void initSymbolBar() {
        for (String symbol : symbols) {
            Button btn = new Button(this);
            btn.setText(symbol);
            btn.setTextColor(getColor(R.color.ink));
            btn.setBackgroundColor(Color.TRANSPARENT);
            btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            int pad = Math.round(14 * getResources().getDisplayMetrics().density);
            btn.setPadding(pad, 0, pad, 0);
            btn.setAllCaps(false);
            btn.setMinHeight(0);
            btn.setMinWidth(0);
            btn.setMinimumHeight(0);
            btn.setMinimumWidth(0);
            btn.setGravity(Gravity.CENTER);

            TypedValue outValue = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
            btn.setBackgroundResource(outValue.resourceId);

            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
            );
            params.setMargins(2, 0, 2, 0);
            btn.setLayoutParams(params);

            btn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    insertSymbol(symbol);
                }
            });

            symbolContainer.addView(btn);
        }
    }

    private void insertSymbol(String symbol) {
        switch (symbol) {
            case "←": codeEditor.moveSelection(io.github.rosemoe.sora.widget.SelectionMovement.LEFT); return;
            case "→": codeEditor.moveSelection(io.github.rosemoe.sora.widget.SelectionMovement.RIGHT); return;
            case "↑": codeEditor.moveSelection(io.github.rosemoe.sora.widget.SelectionMovement.UP); return;
            case "↓": codeEditor.moveSelection(io.github.rosemoe.sora.widget.SelectionMovement.DOWN); return;
            case "缩进": codeEditor.indentSelection(); return;
            case "减缩进": codeEditor.unindentSelection(); return;
            case "--": LuaLineActions.apply(codeEditor, LuaLineActions.Action.COMMENT); return;
        }
        if ("Tab".equals(symbol)) {
            if (codeEditor.getSnippetController().isInSnippet()) codeEditor.getSnippetController().shiftToNextTabStop();
            else codeEditor.indentOrCommitTab();
            return;
        }
        codeEditor.insertText(symbol, symbol.length());
        switch (symbol) {
            case "(":
                codeEditor.insertText(")", 1);
                codeEditor.getCursor().set(
                        codeEditor.getCursor().getLeftLine(),
                        codeEditor.getCursor().getLeftColumn() - 1
                );
                break;
            case "[":
                codeEditor.insertText("]", 1);
                codeEditor.getCursor().set(
                        codeEditor.getCursor().getLeftLine(),
                        codeEditor.getCursor().getLeftColumn() - 1
                );
                break;
            case "{":
                codeEditor.insertText("}", 1);
                codeEditor.getCursor().set(
                        codeEditor.getCursor().getLeftLine(),
                        codeEditor.getCursor().getLeftColumn() - 1
                );
                break;
        }
    }

    private void showEditMenu(View anchor) {
        PopupMenu popupMenu = new SheetBuilder.MenuSheet(this, anchor, "编辑");

        popupMenu.getMenu().add(0, 1, 0, "全选");
        popupMenu.getMenu().add(0, 2, 0, "函数大纲");
        popupMenu.getMenu().add(0, 3, 0, "跳转到定义");
        popupMenu.getMenu().add(0, 4, 0, "折叠浏览");
        popupMenu.getMenu().add(0, 6, 0, "运行选区");
        SubMenu lines = popupMenu.getMenu().addSubMenu(0, 5, 0, "行操作");
        String[] actions = {"切换注释", "复制当前行", "删除行", "上移一行", "下移一行"};
        for (int i = 0; i < actions.length; i++) lines.add(0, 20 + i, i, actions[i]);
        popupMenu.getMenu().add(0, 7, 0, "跳转到行");
        popupMenu.getMenu().add(0, 8, 0, "格式化代码");
        popupMenu.getMenu().add(0, 9, 0, "语法检查");
        popupMenu.getMenu().add(0, 10, 0, "转换为 C++ 模块");

        popupMenu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem item) {
                switch (item.getItemId()) {
                    case 2: navigation.outline(); break;
                    case 3: navigation.definition(); break;
                    case 4: navigation.folds(); break;
                    case 6: runScript(true); break;
                    case 20: case 21: case 22: case 23: case 24:
                        LuaLineActions.apply(codeEditor, LuaLineActions.Action.values()[item.getItemId() - 20]);
                        break;
                    case 1:
                        codeEditor.selectAll();
                        break;
                    case 7:
                        showGotoLineDialog();
                        break;
                    case 8:
                        files.format();
                        break;
                    case 9:
                        diagnostics.show();
                        break;
                    case 10:
                        cppConversion.show();
                        break;
                }
                return true;
            }
        });

        popupMenu.show();
    }

    File projectDir() { return new File(dirPath); }
    boolean isExecuting() { return runner != null && runner.running(); }
    String scriptName() { return new File(path).getName(); }

    private void showModules() {
        try {
            java.util.List<String> names = LuaModules.list(projectDir());
            String[] choices = new String[names.size()+2];
            choices[0] = "新建 Lua 模块";
            choices[1] = "code.lua  ·  入口";
            for (int i=0;i<names.size();i++) choices[i+2] = "modules/" + names.get(i) + ".lua";
            new SheetBuilder(this).setTitle("项目文件 · " + scriptName()).setItems(choices,(d,i) -> {
                if (i == 0) createModule();
                else if (i == 1) openModule(null);
                else {
                    String name = names.get(i-2);
                    new SheetBuilder(this).setTitle(name + ".lua")
                            .setItems(new String[]{"打开模块","在光标处插入 require"}, (dialog,action) -> {
                                if (action == 0) openModule(name);
                                else if (scriptName().equals(name + ".lua"))
                                    Toast.makeText(this,"模块不能引用自身",Toast.LENGTH_SHORT).show();
                                else codeEditor.insertText("local " + name + " = require(\"" + name + "\")\n",0);
                            }).show();
                }
            }).show();
        } catch (IOException error) { Toast.makeText(this,error.getMessage(),Toast.LENGTH_LONG).show(); }
    }

    private void createModule() {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine();
        input.setHint("模块名，例如 utils");
        input.setTextSize(16);
        int inset = SheetBuilder.px(this,20);
        input.setPadding(inset,inset,inset,inset);
        androidx.appcompat.app.AlertDialog dialog = new SheetBuilder(this).setTitle("新建 Lua 模块")
                .setView(input).setNegativeButton("取消",null).setPositiveButton("创建并打开",null).show();
        dialog.getButton(-1).setOnClickListener(v -> {
            String name = input.getText().toString().trim();
            try {
                LuaModules.create(projectDir(),name);
                updateProjectLastModified(dirPath);
                dialog.dismiss();
                openModule(name);
            } catch (IOException error) { input.setError(error.getMessage()); }
        });
    }

    private void openModule(String name) {
        String current = getIntent().getStringExtra("module");
        if (java.util.Objects.equals(current,name)) return;
        // A child editor returns to the entry, keeping its unsaved buffer and undo stack.
        if (current != null && !files.save()) { showSaveFailure(false); return; }
        if (name != null) startActivity(new android.content.Intent(this,CodeEditorLua.class)
                .putExtra("path",dirPath).putExtra("module",name));
        if (current != null) finish();
    }

    private void showManageMenu(View anchor) {
        PopupMenu popupMenu = new SheetBuilder.MenuSheet(this, anchor, "编辑器菜单");

        popupMenu.getMenu().add(0, 16, 0, "项目文件与模块");
        popupMenu.getMenu().add(0, 2, 0, "另存为");
        popupMenu.getMenu().add(0, 3, 0, "导入模板");
        popupMenu.getMenu().add(0, 11, 0, "手动备份");
        popupMenu.getMenu().add(0, 15, 0, "历史版本");
        popupMenu.getMenu().add(0, 14, 0, "运行设置");

        SubMenu editorSubMenu = popupMenu.getMenu().addSubMenu(0, 5, 0, "编辑器设置");
        editorSubMenu.add(0, 6, 0, "主题设置");
        editorSubMenu.add(0, 7, 0, "字体大小");
        editorSubMenu.add(0, 8, 0, "显示行号");
        editorSubMenu.add(0, 9, 0, "换行显示");
        editorSubMenu.add(0, 12, 0, settings.getAutoSaveMenuTitle());
        editorSubMenu.add(0, 13, 0, settings.getAutoBackupMenuTitle());

        popupMenu.getMenu().add(0, 10, 0, "关于");

        popupMenu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem item) {
                switch (item.getItemId()) {
                    case 16:
                        showModules();
                        break;
                    case 2:
                        files.saveAs();
                        break;
                    case 15:
                        files.history();
                        break;
                    case 3:
                        importTemplate();
                        break;
                    case 6:
                        settings.showThemeSettings();
                        break;
                    case 7:
                        settings.showFontSizeDialog();
                        break;
                    case 8:
                        settings.toggleLineNumbers();
                        break;
                    case 9:
                        settings.toggleWordWrap();
                        break;
                    case 10:
                        showAboutDialog();
                        break;
                    case 11:
                        files.backup(true);
                        break;
                    case 12:
                        settings.toggleAutoSave();
                        break;
                    case 13:
                        settings.toggleAutoBackup();
                        break;
                    case 14:
                        showRunnerSettings();
                        break;
                }
                return true;
            }
        });
        popupMenu.show();
    }

    private void showRunnerSettings() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String currentRunner = prefs.getString(PREF_RUNNER, "builtin");

        String[] runnerNames = {"内置lua虚拟机", "原生GG接口"};
        String[] runnerValues = {"builtin", "native_gg"};
        int currentIndex = currentRunner.equals("native_gg") ? 1 : 0;

        new SheetBuilder(this)
                .setTitle("运行器")
                .setSingleChoiceItems(runnerNames, currentIndex, null)
                .setPositiveButton("确定", (dialog, which) -> {
                    int selected = ((AlertDialog) dialog).getListView().getCheckedItemPosition();
                    if (selected >= 0) {
                        String selectedRunner = runnerValues[selected];
                        if ("native_gg".equals(selectedRunner)) {
                            boolean hintDismissed = prefs.getBoolean(PREF_NATIVE_GG_HINT_DISMISSED, false);
                            if (hintDismissed) {
                                prefs.edit().putString(PREF_RUNNER, selectedRunner).apply();
                                Toast.makeText(this, "已切换为原生GG接口", Toast.LENGTH_SHORT).show();
                            } else {
                                showNativeGgHintDialog(selectedRunner);
                            }
                        } else {
                            prefs.edit().putString(PREF_RUNNER, selectedRunner).apply();
                            Toast.makeText(this, "已切换为内置lua虚拟机", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showNativeGgHintDialog(String targetRunner) {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 20, 40, 10);

        TextView tvHint = new TextView(this);
        tvHint.setText("该功能需要您已安装带本地http接口特定版本GG修改器，请确保您已安装并打开GG");
        tvHint.setTextColor(Color.BLACK);
        tvHint.setTextSize(15);
        layout.addView(tvHint);

        CheckBox cbDontShow = new CheckBox(this);
        cbDontShow.setText("不再显示");
        cbDontShow.setTextColor(Color.GRAY);
        cbDontShow.setTextSize(14);
        LinearLayout.LayoutParams cbParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cbParams.topMargin = 16;
        cbDontShow.setLayoutParams(cbParams);
        layout.addView(cbDontShow);

        new SheetBuilder(this)
                .setTitle("提示")
                .setView(layout)
                .setPositiveButton("前往安装", (dialog, which) -> {
                    if (cbDontShow.isChecked()) {
                        prefs.edit().putBoolean(PREF_NATIVE_GG_HINT_DISMISSED, true).apply();
                    }
                    prefs.edit().putString(PREF_RUNNER, targetRunner).apply();
                    Intent intent = new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/mitchell-yr/GameGuardian-Api/releases/"));
                    startActivity(intent);
                })
                .setNeutralButton("已安装", (dialog, which) -> {
                    if (cbDontShow.isChecked()) {
                        prefs.edit().putBoolean(PREF_NATIVE_GG_HINT_DISMISSED, true).apply();
                    }
                    prefs.edit().putString(PREF_RUNNER, targetRunner).apply();
                    Toast.makeText(this, "已切换为原生GG接口", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", (dialog, which) -> {
                    // 取消时不保存，保持原来的运行器选择
                })
                .show();
    }

    private void importTemplate(){
        showTemplateDialog();
    }

    private void showGotoLineDialog() {
        AlertDialog.Builder builder = new SheetBuilder(this);
        builder.setTitle("行号跳转");

        final EditText input = new EditText(this);
        input.setHint("请输入跳转行号");
        input.setInputType(InputType.TYPE_CLASS_NUMBER);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        input.setLayoutParams(lp);

        builder.setView(input);

        builder.setPositiveButton("跳转", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                String lineNumber = input.getText().toString().trim();
                if (!lineNumber.isEmpty()) {
                    try {
                        int line = Integer.parseInt(lineNumber);
                        if (line > 0 && line <= codeEditor.getLineCount()) {
                            diagnostics.jump(line);
                        } else {
                            Toast.makeText(CodeEditorLua.this, "请输入有效的行号", Toast.LENGTH_SHORT).show();
                        }
                    } catch (NumberFormatException e) {
                        Toast.makeText(CodeEditorLua.this, "请输入数字", Toast.LENGTH_SHORT).show();
                    }
                }
            }
        });

        builder.setNegativeButton("取消", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                dialog.cancel();
            }
        });

        AlertDialog dialog = builder.create();
        dialog.show();
    }

    private void buildOutput() {
        String[] options = {"仅编译检查", "导出字节码(.luac)", "导出完整编译包"};

        new SheetBuilder(this)
                .setTitle("选择编译输出方式")
                .setItems(options, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            compileOnly();
                            break;
                        case 1:
                            exportBytecode();
                            break;
                        case 2:
                            exportFullPackage();
                            break;
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void compileOnly() {
        String code = codeEditor.getText().toString();
        if (!files.save()) {
            showSaveFailure(false);
            return;
        }

        boolean success = luaCompiler.compile(code);
        openLogSheet();

        if (success) {
            Toast.makeText(this, "编译成功", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "编译失败，请查看日志", Toast.LENGTH_SHORT).show();
        }
    }

    private void exportBytecode() { exportCompiled(false); }

    private void exportFullPackage() { exportCompiled(true); }

    private void exportCompiled(boolean bundle) {
        String code = codeEditor.getText().toString();
        if (!files.save()) {
            showSaveFailure(false);
            return;
        }
        EncryptionOptionsDialog dialog = new EncryptionOptionsDialog(this, bundle);
        dialog.setOnExportListener((filename, encrypt, options) ->
                prepareExport(bundle, filename, encrypt, options, code));
        dialog.show();
    }

    private void prepareExport(boolean bundle, String filename, boolean encrypt,
                               Set<LuaEncryptionModule.EncryptionOption> options, String code) {
        boolean localVm = encrypt && options.contains(LuaEncryptionModule.EncryptionOption.LOCAL_VM);
        boolean usesVmp = false;
        if (!localVm) {
            try {
                usesVmp = VmpFallback.uses(new File(dirPath), code);
            } catch (IOException ignored) {
                // The normal export path reports project/module read errors.
            }
        }
        if (usesVmp) {
            confirmVmpFallback(bundle, filename, encrypt, options, code);
        } else {
            startExport(bundle, filename, encrypt, options, code, false);
        }
    }

    private void confirmVmpFallback(boolean bundle, String filename, boolean encrypt,
                                    Set<LuaEncryptionModule.EncryptionOption> options, String code) {
        new SheetBuilder(this)
                .setTitle("未启用本地 VM 保护")
                .setMessage("脚本使用了本地 VM 专用的 vmp 接口，\n但本次是普通打包。\n\n"
                        + "同意后仅对本次编译自动降级：\n"
                        + "· vmp.searchGroup → gg.searchNumber\n  + gg.getResults\n"
                        + "· vmp.editAll → gg.setValues\n"
                        + "· vmp.decoyTransactions → 空操作\n\n"
                        + "原脚本不会修改，仍可继续编辑或重新打包。\n"
                        + "降级后仅使用普通 GG 调用，\n不再具有抗日志还原效果。")
                .setNegativeButton("取消导出", null)
                .setPositiveButton("同意并降级", (dialog, which) ->
                        startExport(bundle, filename, encrypt, options, code, true))
                .show();
    }

    private void startExport(boolean bundle, String filename, boolean encrypt,
                             Set<LuaEncryptionModule.EncryptionOption> options,
                             String code, boolean allowVmpFallback) {
        new Thread(() -> {
            LuaCompiler compiler = new LuaCompiler(logManager);
            java.io.File result = compiler.export(new java.io.File(dirPath),
                    filename, new java.io.File(path).getName(), code, bundle, encrypt, options,
                    allowVmpFallback);
            if (result != null && encrypt) new ExportProfiles(getApplicationContext()).remember(options);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (result != null) showExportSuccessDialog(result.getAbsolutePath(), compiler.exportNotice());
                else openLogSheet();
            });
        }, "lua-export").start();
    }

    private void showExportSuccessDialog(String outputPath, String notice) {
        new SheetBuilder(this)
                .setTitle("导出成功")
                .setMessage("文件已导出到\n" + outputPath + "\n\n"
                        + (notice.isEmpty() ? "" : notice + "\n\n") + "是否打开文件管理器查看？")
                .setPositiveButton("打开", (dialog, which) -> {
                    openFileManager(outputPath);
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void openFileManager(String path) {
        try {
            File file = new File(path);
            File parentDir = file.isDirectory() ? file : file.getParentFile();

            Intent intent = new Intent(Intent.ACTION_VIEW);
            Uri uri = Uri.parse("file://" + parentDir.getAbsolutePath());
            intent.setDataAndType(uri, "resource/folder");

            if (intent.resolveActivityInfo(getPackageManager(), 0) != null) {
                startActivity(intent);
            } else {
                Toast.makeText(this, "请手动前往: " + parentDir.getAbsolutePath(),
                        Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "无法打开文件管理器", Toast.LENGTH_SHORT).show();
        }
    }

    private void showAboutDialog() {
        new SheetBuilder(this)
                .setTitle("关于")
                .setMessage("Lua代码编辑器")
                .setPositiveButton("确定", null)
                .show();
    }

    // onBackPressed is deprecated; use OnBackPressedDispatcher via onCreate

    private void showExitDialog() {
        AlertDialog.Builder builder = new SheetBuilder(this);
        builder.setTitle("退出编辑器？");
        builder.setMessage("是否在退出前保存本次修改？");

        builder.setPositiveButton("保存并退出", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (files.save()) finish();
                else showSaveFailure(true);
            }
        });
        builder.setNegativeButton("放弃更改", (dialog, which) -> {
            files.discard();
            finish();
        });
        builder.setNeutralButton("取消", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                dialog.dismiss();
            }
        });

        builder.show();
    }

    void closeLog() {
        if (logSheet != null) logSheet.dismiss();
    }

    private void initTemplates() {
        templates = new ArrayList<>();

        // 确保内置模板已复制
        CppCompiler.ensureBuiltinTemplates("lua", this);

        File templateDir = new File(Environment.getExternalStorageDirectory(),"/GGtool/templates/lua/");

        if (!templateDir.exists() || !templateDir.isDirectory()) {
            return;
        }

        File[] files = templateDir.listFiles();
        if (files == null || files.length == 0) {
            return;
        }

        for (File file : files) {
            if (file.isFile() && file.getName().endsWith(".json")) {
                try {
                    Template template = loadTemplateFromFile(file);
                    if (template != null) {
                        templates.add(template);
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                    Toast.makeText(this, "读取模板失败: " + file.getName(), Toast.LENGTH_SHORT).show();
                }
            }
        }

        if (templates.isEmpty()) {
            Toast.makeText(this, "未找到有效的模板文件", Toast.LENGTH_SHORT).show();
        }
    }

    private Template loadTemplateFromFile(File file) {
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            byte[] buffer = new byte[(int) file.length()];
            fis.read(buffer);
            String jsonContent = new String(buffer, "UTF-8");

            JSONObject jsonObject = new JSONObject(jsonContent);
            String version = jsonObject.getString("version");
            String code = jsonObject.getString("code");

            String templateName = file.getName().replace(".json", "");

            return new Template(templateName, version, code);

        } catch (Exception e) {
            e.printStackTrace();
            return null;
        } finally {
            if (fis != null) {
                try {
                    fis.close();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
    }

    private void showTemplateDialog() {
        TemplateImportDialog dialog = new TemplateImportDialog(this, templates);
        dialog.setOnTemplateSelectedListener(new TemplateImportDialog.OnTemplateSelectedListener() {
            @Override
            public void onTemplateSelected(Template template, TemplateImportDialog.InsertPosition position) {
                insertTemplate(template, position);
            }
        });
        dialog.show();
    }

    private void insertTemplate(Template template, TemplateImportDialog.InsertPosition position) {
        String currentText = codeEditor.getText().toString();
        String templateContent = template.getContent();

        if (position == TemplateImportDialog.InsertPosition.CURSOR) {
            try {
                codeEditor.insertText(templateContent, 1);
                codeEditor.getCursor().set(
                        codeEditor.getCursor().getLeftLine(),
                        codeEditor.getCursor().getLeftColumn() - 1
                );
            } catch (Exception e) {
                Toast.makeText(this,"插入失败，请确保插件正常",Toast.LENGTH_SHORT).show();
                throw new RuntimeException(e);
            }
        } else {
            String newText = templateContent + "\n" + currentText;
            codeEditor.getText().replace(0, codeEditor.getText().length(), newText);
        }
    }

    private void showSaveFailure(boolean exitAfterSave) {
        if (isFinishing() || isDestroyed()) return;
        new SheetBuilder(this).setTitle("文件未能保存")
                .setMessage("当前编辑内容还在，请检查存储权限和剩余空间。也可以先复制代码，再返回编辑。")
                .setNegativeButton("返回编辑", null)
                .setNeutralButton("复制代码", (dialog, which) -> {
                    android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("code", codeEditor.getText().toString()));
                })
                .setPositiveButton("重试保存", (dialog, which) -> {
                    if (files.save()) {
                        if (exitAfterSave) finish();
                        else Toast.makeText(this, "保存成功", Toast.LENGTH_SHORT).show();
                    } else showSaveFailure(exitAfterSave);
                }).show();
    }

    void updateProjectLastModified(String projectPath) {
        try {
            File infoFile = new File(projectPath, "project_info.json");
            if (infoFile.exists()) {
                String content = readFileFromExternalStorage(infoFile.getAbsolutePath());
                if (content != null) {
                    JSONObject json = new JSONObject(content);
                    json.put("lastModified", System.currentTimeMillis());
                    mituran.gglua.tool.storage.SafeFileWriter.writeAtomic(infoFile,
                            json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            }
        } catch (Exception e) {
            Log.e("CodeEditorLua", "更新lastModified失败", e);
        }
    }

    public String readFileFromExternalStorage(String filePath) {
        if (!Environment.getExternalStorageState().equals(Environment.MEDIA_MOUNTED)) {
            return null;
        }

        StringBuilder stringBuilder = new StringBuilder();
        try {
            File file = new File(filePath);
            FileInputStream fileInputStream = new FileInputStream(file);
            BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(fileInputStream));
            String line;
            if((line = bufferedReader.readLine()) != null){
                stringBuilder.append(line);
                while ((line = bufferedReader.readLine()) != null) {
                    stringBuilder.append("\n");
                    stringBuilder.append(line);
                }
            }

            bufferedReader.close();
            fileInputStream.close();
        } catch (IOException e) {
            e.printStackTrace();
            return null;
        }
        return stringBuilder.toString();
    }

    public class Template {
        private String name;
        private String version;
        private String content;

        public Template(String name, String version, String content) {
            this.name = name;
            this.version = version;
            this.content = content;
        }

        public String getName() {
            return name;
        }

        public String getVersion() {
            return version;
        }

        public String getContent() {
            return content;
        }

        @Override
        public String toString() {
            return name + " (v" + version + ")";
        }
    }

    public class TemplateImportDialog {

        public interface OnTemplateSelectedListener {
            void onTemplateSelected(Template template, InsertPosition position);
        }

        public enum InsertPosition {
            CURSOR("光标处插入"),
            HEAD("头部插入");

            private String displayName;

            InsertPosition(String displayName) {
                this.displayName = displayName;
            }

            public String getDisplayName() {
                return displayName;
            }
        }

        private Context context;
        private List<Template> templates;
        private OnTemplateSelectedListener listener;

        public TemplateImportDialog(Context context, List<Template> templates) {
            this.context = context;
            this.templates = templates;
        }

        public void setOnTemplateSelectedListener(OnTemplateSelectedListener listener) {
            this.listener = listener;
        }

        public void show() {
            String[] templateNames = new String[templates.size()];
            for (int i = 0; i < templates.size(); i++) {
                templateNames[i] = templates.get(i).toString();
            }

            SheetBuilder.chooseTemplate(context, "Lua", templateNames, (index, atCursor) -> {
                if (listener != null) listener.onTemplateSelected(templates.get(index),
                        atCursor ? InsertPosition.CURSOR : InsertPosition.HEAD);
            });
        }
    }

    private void initLogManager() {
        logManager = new BuildOutputLogManager();
        logManager.setCallback(log -> {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                logTextView.setText(diagnostics.link(log));
                logScrollView.post(() ->
                        logScrollView.fullScroll(ScrollView.FOCUS_DOWN)
                );
            });
        });
    }

    private void initLuaCompiler() {
        luaCompiler = new LuaCompiler(logManager);
    }

    private void openLogSheet() {
        if (isFinishing() || isDestroyed()) return;
        if (logSheet == null) {
            View panel = findViewById(R.id.log_drawer);
            ((android.view.ViewGroup) panel.getParent()).removeView(panel);
            panel.setVisibility(View.VISIBLE);
            View scroll = panel.findViewById(R.id.log_scroll_view);
            scroll.getLayoutParams().height = Math.round(getResources().getDisplayMetrics().heightPixels * .36f);
            logSheet = new android.app.Dialog(this, R.style.BlueprintDialog);
            logSheet.setContentView(panel);
        }
        if (logSheet.isShowing()) return;
        logSheet.show();
        SheetBuilder.position(logSheet, false);
    }

    private void copyLogToClipboard() {
        android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        android.content.ClipData clip =
                android.content.ClipData.newPlainText("Lua Compile Log", logManager.getLogText());
        clipboard.setPrimaryClip(clip);
        Toast.makeText(this, "日志已复制到剪贴板", Toast.LENGTH_SHORT).show();
    }

    public void addLog(String message) {
        if (logManager != null) {
            logManager.logInfo(message);
        }
    }

    public void addLog(String message, BuildOutputLogManager.LogLevel level) {
        if (logManager != null) {
            logManager.log(message, level);
        }
    }

    /**
     * 运行当前编辑器中的 Lua 脚本
     */
    void runScript(boolean selection) {
        if (DebugProject.active()) return;
        if (runner.running()) {
            openLogSheet();
            return;
        }
        var cursor = codeEditor.getCursor();
        if (selection && !cursor.isSelected()) {
            Toast.makeText(this, "请先选中要运行的代码", Toast.LENGTH_SHORT).show();
            return;
        }
        String text = selection ? codeEditor.getText().subSequence(cursor.getLeft(), cursor.getRight()).toString()
                : codeEditor.getText().toString();
        if (text.trim().isEmpty()) {
            Toast.makeText(this, "脚本内容为空", Toast.LENGTH_SHORT).show();
            return;
        }
        if (selection) {
            // Keep runtime line numbers aligned with the original file.
            StringBuilder padding = new StringBuilder();
            for (int i = 0; i < cursor.getLeftLine(); i++) padding.append('\n');
            text = padding.append(text).toString();
        }
        boolean external = "native_gg".equals(getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(PREF_RUNNER, "builtin"));
        openLogSheet();
        runner.start(text, external, selection);
    }

    @Override protected void onStop() {
        if (files != null) files.onStop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        DebugProject.unregister(this);
        if (logSheet != null) logSheet.dismiss();
        if (diagnostics != null) diagnostics.close();
        if (cppConversion != null) cppConversion.close();
        if (navigation != null) navigation.close();
        super.onDestroy();
        if (autoSaveHandler != null && autoSaveRunnable != null) {
            autoSaveHandler.removeCallbacks(autoSaveRunnable);
        }
        if (runner != null) runner.close();
        if (codeEditor != null) codeEditor.release();
    }
}
