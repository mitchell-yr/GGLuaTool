package mituran.gglua.tool;

import android.content.SharedPreferences;
import android.util.Log;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import org.eclipse.tm4e.core.registry.IThemeSource;
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme;
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry;
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry;
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel;
import io.github.rosemoe.sora.widget.CodeEditor;

final class LuaEditorSettings {
    private static final String PREFS_NAME = "EditorSettings";
    private static final String PREF_FONT_SIZE = "fontSize";
    private static final String PREF_LINE_NUMBERS = "lineNumbers";
    private static final String PREF_WORD_WRAP = "wordWrap";
    private static final String PREF_THEME = "theme";
    private static final String PREF_AUTO_SAVE = "autoSave";
    private static final String PREF_AUTO_BACKUP = "autoBackup";

    private final CodeEditorLua activity;
    private final CodeEditor codeEditor;
    private final SharedPreferences preferences;

    LuaEditorSettings(CodeEditorLua activity, CodeEditor editor) {
        this.activity = activity;
        codeEditor = editor;
        preferences = activity.getSharedPreferences(PREFS_NAME, 0);
    }

    void periodic(LuaFiles files) {
        files.periodic(preferences.getBoolean(PREF_AUTO_SAVE, false),
                preferences.getBoolean(PREF_AUTO_BACKUP, false));
    }

    void loadEditorSettings() {
        SharedPreferences prefs = preferences;

        // 加载字体大小 (默认16)
        float fontSize = prefs.getFloat(PREF_FONT_SIZE, 16f);
        codeEditor.setTextSize(fontSize);

        // 加载行号显示 (默认true)
        boolean showLineNumbers = prefs.getBoolean(PREF_LINE_NUMBERS, true);
        codeEditor.setLineNumberEnabled(showLineNumbers);

        // 加载自动换行 (默认false)
        boolean wordWrap = prefs.getBoolean(PREF_WORD_WRAP, false);
        codeEditor.setWordwrap(wordWrap);

        // 主题设置：仅当保存的主题与默认不同时才重新应用
        String theme = prefs.getString(PREF_THEME, "blueprint");
        if (!theme.equals("blueprint")) {
            applyTheme(theme);
        }
    }

    // 保存编辑器设置
    private void saveEditorSettings() {
        SharedPreferences prefs = preferences;
        SharedPreferences.Editor editor = prefs.edit();

        editor.putFloat(PREF_FONT_SIZE, codeEditor.getTextSizePx() / activity.getResources().getDisplayMetrics().scaledDensity);
        editor.putBoolean(PREF_LINE_NUMBERS, codeEditor.isLineNumberEnabled());
        editor.putBoolean(PREF_WORD_WRAP, codeEditor.isWordwrap());

        editor.apply();
    }

    String getAutoSaveMenuTitle() {
        boolean enabled = preferences.getBoolean(PREF_AUTO_SAVE, false);
        return "自动保存：" + (enabled ? "开" : "关");
    }

    String getAutoBackupMenuTitle() {
        boolean enabled = preferences.getBoolean(PREF_AUTO_BACKUP, false);
        return "自动备份：" + (enabled ? "开" : "关");
    }

    void toggleAutoSave() {
        SharedPreferences prefs = preferences;
        boolean current = prefs.getBoolean(PREF_AUTO_SAVE, false);
        prefs.edit().putBoolean(PREF_AUTO_SAVE, !current).apply();
        Toast.makeText(activity, "自动保存已" + (!current ? "开启" : "关闭") + "（每30秒）", Toast.LENGTH_SHORT).show();
    }

    void toggleAutoBackup() {
        SharedPreferences prefs = preferences;
        boolean current = prefs.getBoolean(PREF_AUTO_BACKUP, false);
        prefs.edit().putBoolean(PREF_AUTO_BACKUP, !current).apply();
        Toast.makeText(activity, "自动备份已" + (!current ? "开启" : "关闭") + "（每30秒）", Toast.LENGTH_SHORT).show();
    }

    void showThemeSettings() {
        String[] themeNames = {"工程蓝图", "Solarized Light", "Quiet light", "Monokai"};
        String[] themeAssets = {"blueprint", "solarized-light", "quietlight", "Monokai"};

        SharedPreferences prefs = preferences;
        String currentTheme = prefs.getString(PREF_THEME, "blueprint");
        int currentIndex = 0;
        for (int i = 0; i < themeAssets.length; i++) {
            if (themeAssets[i].equals(currentTheme)) { currentIndex = i; break; }
        }

        new SheetBuilder(activity)
                .setTitle("选择主题")
                .setSingleChoiceItems(themeNames, currentIndex, null)
                .setPositiveButton("应用", (dialog, which) -> {
                    int selected = ((AlertDialog) dialog).getListView().getCheckedItemPosition();
                    String themeName = themeAssets[selected];
                    applyTheme(themeName);
                    prefs.edit().putString(PREF_THEME, themeName).apply();
                    Toast.makeText(activity, "主题已切换为：" + themeNames[selected], Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyTheme(String themeName) {
        try {
            var themeRegistry = ThemeRegistry.getInstance();
            var themeAssetsPath = "textmate/" + themeName + ".json";
            var model = new ThemeModel(
                    IThemeSource.fromInputStream(
                            FileProviderRegistry.getInstance().tryGetInputStream(themeAssetsPath),
                            themeAssetsPath, null
                    ),
                    themeName
            );
            themeRegistry.loadTheme(model);
            ThemeRegistry.getInstance().setTheme(themeName);
            codeEditor.setColorScheme(TextMateColorScheme.create(ThemeRegistry.getInstance()));
            EditorChrome.theme(codeEditor, themeName);
        } catch (Exception e) {
            Toast.makeText(activity, "主题切换失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
            Log.e("ThemeSwitch", "切换主题失败", e);
        }
    }

    void showFontSizeDialog() {
        String[] sizes = {"12", "14", "16", "18", "20", "22", "24"};
        new SheetBuilder(activity)
                .setTitle("选择字体大小")
                .setItems(sizes, (dialog, which) -> {
                    float size = Float.parseFloat(sizes[which]);
                    codeEditor.setTextSize(size);
                    saveEditorSettings(); // 保存设置
                    Toast.makeText(activity, "字体大小已保存", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    void toggleLineNumbers() {
        codeEditor.setLineNumberEnabled(!codeEditor.isLineNumberEnabled());
        saveEditorSettings(); // 保存设置
        Toast.makeText(activity,
                codeEditor.isLineNumberEnabled() ? "显示行号(已保存)" : "隐藏行号(已保存)",
                Toast.LENGTH_SHORT).show();
    }

    void toggleWordWrap() {
        codeEditor.setWordwrap(!codeEditor.isWordwrap());
        saveEditorSettings(); // 保存设置
        Toast.makeText(activity,
                codeEditor.isWordwrap() ? "启用显示换行(已保存)" : "禁用显示换行(已保存)",
                Toast.LENGTH_SHORT).show();
    }
}
