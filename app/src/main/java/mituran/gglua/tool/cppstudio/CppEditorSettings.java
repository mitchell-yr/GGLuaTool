package mituran.gglua.tool.cppstudio;

import android.content.SharedPreferences;
import android.util.Log;
import android.widget.Toast;

import java.io.File;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import org.eclipse.tm4e.core.registry.IThemeSource;

import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme;
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage;
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry;
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry;
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel;
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry;
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver;
import io.github.rosemoe.sora.widget.CodeEditor;
import mituran.gglua.tool.EditorChrome;
import mituran.gglua.tool.SheetBuilder;

/**
 * Persists the same editor preferences as the old C++ and Lua editors.
 * Keeping the old EditorSettings keys makes the upgrade familiar: changing
 * the font, wrap mode or theme here also applies to the other source editors.
 */
final class CppEditorSettings {
    static final String PREFS_NAME = "EditorSettings";
    private static final String PREF_FONT_SIZE = "fontSize";
    private static final String PREF_LINE_NUMBERS = "lineNumbers";
    private static final String PREF_WORD_WRAP = "wordWrap";
    private static final String PREF_THEME = "theme";
    private static final String PREF_AUTO_SAVE = "autoSave";
    private static final String PREF_AUTO_BACKUP = "autoBackup";

    private static final String DEFAULT_THEME = "blueprint";
    private static final String[] THEME_NAMES = {"工程蓝图", "Solarized Light", "Quiet light", "Monokai"};
    private static final String[] THEME_ASSETS = {"blueprint", "solarized-light", "quietlight", "Monokai"};

    private final AppCompatActivity activity;
    private final CodeEditor editor;
    private final SharedPreferences preferences;

    CppEditorSettings(AppCompatActivity activity, CodeEditor editor) {
        this.activity = activity;
        this.editor = editor;
        preferences = activity.getSharedPreferences(PREFS_NAME, 0);
    }

    /**
     * Uses the exact grammar/theme assets and the user's saved editor preferences
     * for a read-only preview. The caller still owns editor lifecycle.
     */
    static void configureCppPreview(AppCompatActivity activity, CodeEditor editor) throws Exception {
        FileProviderRegistry.getInstance().addFileProvider(
                new AssetsFileResolver(activity.getApplicationContext().getAssets()));
        SharedPreferences preferences = activity.getSharedPreferences(PREFS_NAME, 0);
        String themeName = preferences.getString(PREF_THEME, DEFAULT_THEME);
        String assetPath = "textmate/" + themeName + ".json";
        ThemeRegistry registry = ThemeRegistry.getInstance();
        ThemeModel model = new ThemeModel(
                IThemeSource.fromInputStream(FileProviderRegistry.getInstance().tryGetInputStream(assetPath),
                        assetPath, null), themeName);
        registry.loadTheme(model);
        registry.setTheme(themeName);
        GrammarRegistry.getInstance().loadGrammars("textmate/language.json");
        editor.setColorScheme(TextMateColorScheme.create(registry));
        EditorChrome.theme(editor, themeName);
        installCppLanguage(activity, editor);
        CppEditorSettings settings = new CppEditorSettings(activity, editor);
        settings.loadEditorSettings();
    }

    void loadEditorSettings() {
        editor.setTextSize(preferences.getFloat(PREF_FONT_SIZE, 16f));
        editor.setLineNumberEnabled(preferences.getBoolean(PREF_LINE_NUMBERS, true));
        editor.setWordwrap(preferences.getBoolean(PREF_WORD_WRAP, false));
        String theme = preferences.getString(PREF_THEME, DEFAULT_THEME);
        if (!DEFAULT_THEME.equals(theme)) applyTheme(theme);
    }

    private void saveEditorSettings() {
        preferences.edit()
                .putFloat(PREF_FONT_SIZE, editor.getTextSizePx()
                        / activity.getResources().getDisplayMetrics().scaledDensity)
                .putBoolean(PREF_LINE_NUMBERS, editor.isLineNumberEnabled())
                .putBoolean(PREF_WORD_WRAP, editor.isWordwrap())
                .apply();
    }

    boolean autoSave() {
        return preferences.getBoolean(PREF_AUTO_SAVE, false);
    }

    boolean autoBackup() {
        return preferences.getBoolean(PREF_AUTO_BACKUP, false);
    }

    String getAutoSaveMenuTitle() {
        return "自动保存：" + (autoSave() ? "开" : "关");
    }

    String getAutoBackupMenuTitle() {
        return "自动备份：" + (autoBackup() ? "开" : "关");
    }

    void toggleAutoSave() {
        boolean enable = !autoSave();
        preferences.edit().putBoolean(PREF_AUTO_SAVE, enable).apply();
        Toast.makeText(activity, "自动保存已" + (enable ? "开启" : "关闭") + "（每30秒）",
                Toast.LENGTH_SHORT).show();
    }

    void toggleAutoBackup() {
        boolean enable = !autoBackup();
        preferences.edit().putBoolean(PREF_AUTO_BACKUP, enable).apply();
        Toast.makeText(activity, "自动备份已" + (enable ? "开启" : "关闭") + "（每30秒）",
                Toast.LENGTH_SHORT).show();
    }

    void showThemeSettings() {
        String current = preferences.getString(PREF_THEME, DEFAULT_THEME);
        int selected = 0;
        for (int i = 0; i < THEME_ASSETS.length; i++) {
            if (THEME_ASSETS[i].equals(current)) { selected = i; break; }
        }
        final int initial = selected;
        new SheetBuilder(activity).setTitle("选择主题")
                .setSingleChoiceItems(THEME_NAMES, selected, null)
                .setPositiveButton("应用", (dialog, which) -> {
                    int choice = ((AlertDialog) dialog).getListView().getCheckedItemPosition();
                    if (choice < 0) choice = initial;
                    if (applyTheme(THEME_ASSETS[choice])) {
                        preferences.edit().putString(PREF_THEME, THEME_ASSETS[choice]).apply();
                        Toast.makeText(activity, "主题已切换为：" + THEME_NAMES[choice],
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null).show();
    }

    private boolean applyTheme(String themeName) {
        try {
            ThemeRegistry registry = ThemeRegistry.getInstance();
            String assetPath = "textmate/" + themeName + ".json";
            ThemeModel model = new ThemeModel(
                    IThemeSource.fromInputStream(FileProviderRegistry.getInstance().tryGetInputStream(assetPath),
                            assetPath, null), themeName);
            registry.loadTheme(model);
            registry.setTheme(themeName);
            editor.setColorScheme(TextMateColorScheme.create(registry));
            EditorChrome.theme(editor, themeName);
            // Spans from the previous palette keep their underline/italic style
            // bits. Re-analysis is required when returning from a dark theme to
            // blueprint; otherwise those old token styles visibly leak through.
            installCppLanguage(activity, editor);
            return true;
        } catch (Exception failure) {
            Toast.makeText(activity, "主题切换失败：" + failure.getMessage(), Toast.LENGTH_SHORT).show();
            Log.e("CppEditorTheme", "theme switch failed", failure);
            return false;
        }
    }

    private static void installCppLanguage(AppCompatActivity activity, CodeEditor editor) {
        File project = null;
        String path = activity.getIntent().getStringExtra("project");
        if (path != null && !path.trim().isEmpty()) project = new File(path);
        editor.setEditorLanguage(CppCompletionLanguage.forProject(
                TextMateLanguage.create("source.cpp", true), activity, project));
        CppCompletionLanguage.configureCompletion(editor);
    }

    void showFontSizeDialog() {
        String[] sizes = {"12", "14", "16", "18", "20", "22", "24"};
        new SheetBuilder(activity).setTitle("选择字体大小")
                .setItems(sizes, (dialog, which) -> {
                    editor.setTextSize(Float.parseFloat(sizes[which]));
                    saveEditorSettings();
                    Toast.makeText(activity, "字体大小已保存", Toast.LENGTH_SHORT).show();
                }).show();
    }

    void toggleLineNumbers() {
        editor.setLineNumberEnabled(!editor.isLineNumberEnabled());
        saveEditorSettings();
        Toast.makeText(activity, editor.isLineNumberEnabled() ? "显示行号（已保存）" : "隐藏行号（已保存）",
                Toast.LENGTH_SHORT).show();
    }

    void toggleWordWrap() {
        editor.setWordwrap(!editor.isWordwrap());
        saveEditorSettings();
        Toast.makeText(activity, editor.isWordwrap() ? "启用自动换行（已保存）" : "关闭自动换行（已保存）",
                Toast.LENGTH_SHORT).show();
    }
}
