package mituran.gglua.tool.VisualLuaScriptEditor.luaksh;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.io.File;
import java.util.Collections;
import mituran.gglua.tool.R;
import static org.junit.Assert.*;

@androidx.test.filters.SdkSuppress(minSdkVersion = 29)
public class BlockStyleTest {
    private android.view.View find(android.view.View view, String query) {
        if (view.getVisibility() != android.view.View.VISIBLE) return null;
        if (query.contentEquals(String.valueOf(view.getContentDescription()))) return view;
        if (view instanceof android.widget.TextView &&
                ((android.widget.TextView) view).getText().toString().startsWith(query)) return view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.view.View child = find(group.getChildAt(i), query);
                if (child != null) return child;
            }
        }
        return null;
    }

    private void check(String query, boolean click) {
        android.app.Instrumentation test = InstrumentationRegistry.getInstrumentation();
        test.waitForIdleSync();
        test.runOnMainSync(() -> {
            java.util.List<android.view.View> roots = android.view.inspector.WindowInspector.getGlobalWindowViews();
            android.view.View view = null;
            for (android.view.View root : roots) {
                view = find(root, query);
                if (view != null) break;
            }
            assertNotNull(query, view);
            if (click) {
                if (view.getParent() instanceof android.widget.ListView) {
                    android.widget.ListView list = (android.widget.ListView) view.getParent();
                    int index = list.getPositionForView(view);
                    assertTrue(query, list.performItemClick(view, index, list.getItemIdAtPosition(index)));
                    return;
                }
                while (!view.isClickable() && view.getParent() instanceof android.view.View)
                    view = (android.view.View) view.getParent();
                assertTrue(query, view.performClick());
            }
        });
    }

    private void window(int id, java.util.function.Consumer<android.view.View> action) {
        android.app.Instrumentation test = InstrumentationRegistry.getInstrumentation();
        test.waitForIdleSync();
        test.runOnMainSync(() -> {
            java.util.List<android.view.View> roots = android.view.inspector.WindowInspector.getGlobalWindowViews();
            for (int i = roots.size() - 1; i >= 0; i--) {
                android.view.View result = roots.get(i).findViewById(id);
                if (result != null && result.isShown()) {
                    action.accept(result);
                    return;
                }
            }
            fail("Missing " + test.getTargetContext().getResources().getResourceEntryName(id));
        });
        test.waitForIdleSync();
    }

    private void tap(int id) {
        window(id, view -> assertTrue(view.getResources().getResourceEntryName(id), view.performClick()));
    }

    private void capture(String name) throws Exception {
        if (!"yes".equals(InstrumentationRegistry.getArguments().getString("capture"))) return;
        android.app.Instrumentation test = InstrumentationRegistry.getInstrumentation();
        test.waitForIdleSync();
        android.os.SystemClock.sleep(500);
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(
                new File(test.getTargetContext().getCacheDir(), name + ".png"))) {
            test.getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private static void add(CodeTab tab, CodeBlockType type, int depth, String... values) {
        CodeBlock block = new CodeBlock(type, "", depth);
        int i = 0;
        for (CodeBlockStructure.Part part : block.getParts())
            if (part.type == CodeBlockStructure.PartType.INPUT) part.value = values[i++];
        tab.getCodeBlocks().add(block);
    }

    @Test public void preferences() throws Exception {
        try (ActivityScenario<mituran.gglua.tool.SettingsActivity> host =
                     ActivityScenario.launch(mituran.gglua.tool.SettingsActivity.class)) {
            int[] links = {R.id.open_home_tools, R.id.open_sort, R.id.open_code_prefs, R.id.open_memory};
            String[] names = {"homeOrder", "sorting", "editorPrefs", "headers"};
            for (int i = 0; i < links.length; i++) {
                tap(links[i]);
                capture(names[i]);
                host.onActivity(a -> a.getOnBackPressedDispatcher().onBackPressed());
            }
            tap(R.id.ll_server_address);
            capture("server");
            tap(R.id.btn_cancel_server);
        }
    }

    @Test public void tutorials() throws Exception {
        Class<?>[] manuals = {mituran.gglua.tool.tutorial.GGTutorialActivity.class,
                mituran.gglua.tool.tutorial.GGFunctionDocumentViewActivity.class,
                mituran.gglua.tool.tutorial.EncryptTutorialActivity.class,
                mituran.gglua.tool.tutorial.GGFunctionAddingTutorialActivity.class};
        for (int i = 0; i < manuals.length; i++) {
            try (ActivityScenario<android.app.Activity> scene = ActivityScenario.launch(
                    new Intent(InstrumentationRegistry.getInstrumentation().getTargetContext(), manuals[i]))) {
                capture("manual" + i);
                check("章节目录", false);
                if (i == 1) {
                    window(R.id.directory_query, v -> ((android.widget.EditText) v).setText("gg.alert"));
                    capture("manualSearch");
                }
                window(R.id.chapter_recycler, v ->
                        assertTrue(((android.view.ViewGroup) v).getChildAt(0).performClick()));
                window(R.id.content_text, view -> assertTrue(((android.widget.TextView) view).length() > 0));
                if (i == 0) capture("reading");
                if (i == 1) capture("readingSearch");
            }
        }
    }

    @Test public void tools() throws Exception {
        Class<?>[] pages = {mituran.gglua.tool.licenseModel.OpenSourceActivity.class,
                mituran.gglua.tool.LuaExecutorActivity.class, mituran.gglua.tool.LogDecompileActivity.class,
                mituran.gglua.tool.template.TemplateManagerActivity.class,
                mituran.gglua.tool.AppEdition.FUNCTION_MANAGER,
                mituran.gglua.tool.AppEdition.MODIFIER};
        String[] names = {"licenses", "executor", "logs", "templates", "packages", "source"};
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] == null) continue;
            try (ActivityScenario<android.app.Activity> scene = ActivityScenario.launch(
                    new Intent(InstrumentationRegistry.getInstrumentation().getTargetContext(), pages[i]))) {
                capture(names[i]);
                if (i == 3 && android.os.Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager()) {
                    tap(R.id.sheet_close);
                    capture("templateList");
                }
                if (i == 5) {
                    check("安装包来源", false);
                    // Dismiss the source chooser without selecting an installed app.
                    window(android.R.id.button2, v -> {
                        androidx.lifecycle.LifecycleOwner owner = androidx.lifecycle.ViewTreeLifecycleOwner.get(v);
                        assertTrue(owner instanceof android.app.Dialog);
                        ((android.app.Dialog) owner).dismiss();
                    });
                    capture("apkBase");
                    tap(R.id.modify_tab1);
                    capture("apkAdvanced");
                    scene.onActivity(a -> present(a, "showFunctionPickerDialog"));
                    capture("addFunction");
                    tap(R.id.sheet_close);
                    scene.onActivity(a -> present(a, "showLoadPresetDialog"));
                    capture("presets");
                    tap(R.id.sheet_close);
                    tap(R.id.modify_tab1);
                    tap(R.id.modify_tab2);
                    window(R.id.cb_ui_beautify, v -> v.performClick());
                    capture("apkStyle");
                    tap(R.id.modify_back);
                    scene.onActivity(a -> present(a, "showSignatureSelectionDialog", (Object) null));
                    capture("signature");
                }
            }
        }
    }

    @Test public void community() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        org.junit.Assume.assumeTrue("http://localhost:8080".equals(
                mituran.gglua.tool.communityFragment.ApiConfig.getBaseUrl(ctx)));
        try (ActivityScenario<mituran.gglua.tool.SettingsActivity> host =
                     ActivityScenario.launch(mituran.gglua.tool.SettingsActivity.class)) {
            host.onActivity(a -> {
                a.setSupportActionBar(null);
                a.setContentView(R.layout.activity_main);
                a.getSupportFragmentManager().beginTransaction().replace(
                        R.id.fragment_container, new mituran.gglua.tool.communityFragment.CommunityFragment()).commitNow();
                ((com.google.android.material.bottomnavigation.BottomNavigationView)
                        a.findViewById(R.id.bottom_navigation)).setSelectedItemId(R.id.navigation_community);
            });
            check("全部教程", false);
            capture("community");
            tap(R.id.all_tutorials);
            capture("tutorialList");
            tap(R.id.sheet_close);
        }
        mituran.gglua.tool.communityFragment.ResourceItem item =
                mituran.gglua.tool.communityFragment.ResourceItem.createBuiltIn(-1, "GG修改器 官方下载",
                        "强大的安卓游戏修改工具", "v101.1", "GameGuardian Team", "39.45 MB",
                        "工具", "resources/gameguardian.md", "", "");
        Intent intent = new Intent(ctx, mituran.gglua.tool.communityFragment.ResourceDetailActivity.class)
                .putExtra("extra_resource_item", item);
        try (ActivityScenario<android.app.Activity> scene = ActivityScenario.launch(intent)) {
            check("资源详情", false);
            capture("resource");
        }
    }

    @Test public void preview() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File file = File.createTempFile("preview", ".lua", ctx.getCacheDir());
        java.nio.file.Files.write(file.toPath(), "local a = 1\nprint(a)".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try (ActivityScenario<android.app.Activity> scene = ActivityScenario.launch(
                new Intent(ctx, mituran.gglua.tool.FilePreviewActivity.class).putExtra("file_path", file.getPath()))) {
            capture("preview");
            tap(R.id.preview_options);
            capture("previewOptions");
            for (int id : new int[]{R.id.action_line_numbers, R.id.action_word_wrap}) {
                window(id, view -> {
                    android.widget.CompoundButton toggle = (android.widget.CompoundButton) view;
                    boolean before = toggle.isChecked();
                    toggle.performClick();
                    assertNotEquals(before, toggle.isChecked());
                });
            }
            tap(R.id.sheet_close);
        } finally { file.delete(); }
        try (ActivityScenario<android.app.Activity> scene = ActivityScenario.launch(
                new Intent(ctx, mituran.gglua.tool.template.TemplateEditorActivity.class)
                        .putExtra("template_name", "问候语").putExtra("template_language", "lua")
                        .putExtra("template_version", "1.0").putExtra("template_code", "local name = 'Lua'\nprint('Hello, ' .. name)"))) {
            check("保存", false);
            capture("editTemplate");
        }
    }

    // Exercise presentation-only states without accepting legal terms, changing permissions,
    // compiling a script, or reading an installed package.
    private static void present(Object target, String name, Object... args) {
        try {
            for (java.lang.reflect.Method method : target.getClass().getDeclaredMethods()) {
                if (method.getName().equals(name) && method.getParameterTypes().length == args.length) {
                    method.setAccessible(true);
                    method.invoke(target, args);
                    return;
                }
            }
            fail(name);
        } catch (ReflectiveOperationException e) { throw new AssertionError(name, e); }
    }

    @Test public void dialogStates() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        try (ActivityScenario<mituran.gglua.tool.SettingsActivity> host =
                     ActivityScenario.launch(mituran.gglua.tool.SettingsActivity.class)) {
            mituran.gglua.tool.HomeFragment home = new mituran.gglua.tool.HomeFragment();
            host.onActivity(a -> {
                a.setSupportActionBar(null);
                a.setContentView(R.layout.activity_main);
                a.getSupportFragmentManager().beginTransaction().replace(R.id.fragment_container, home).commitNow();
                present(home, "showDecompileResultDialog", "local a = 1\nprint(a)", "sample.lua", 20L, 45L, "");
            });
            capture("result");
            tap(R.id.btn_save_result);
            capture("saveOptions");
            tap(R.id.iv_close_save);
            tap(R.id.iv_close_dialog);
            host.onActivity(a -> present(home, "showErrorDialog", "文件无法处理", "无法读取所选文件，请检查文件内容或重新选择。"));
            capture("fileError");
            tap(R.id.btn_close_error);
        }
        try (ActivityScenario<android.app.Activity> scene = ActivityScenario.launch(
                new Intent(ctx, mituran.gglua.tool.MarkdownViewerActivity.class)
                        .putExtra("title", "使用文档").putExtra("content",
                                "# 代码补全\n\n在编辑器中输入函数名时显示候选项。\n\n## 使用方式\n\n输入函数名后，点按候选项插入。"))) {
            capture("markdown");
        }
        File dir = java.nio.file.Files.createTempDirectory(ctx.getCacheDir().toPath(), "dialogs").toFile();
        File file = new File(dir, "code.lua");
        java.nio.file.Files.write(file.toPath(), "if true then\n  print(1)\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try (ActivityScenario<mituran.gglua.tool.CodeEditorLua> scene = ActivityScenario.launch(
                new Intent(ctx, mituran.gglua.tool.CodeEditorLua.class).putExtra("path", dir.getAbsolutePath()))) {
            // Wait for the editor to check the incomplete script before opening the result.
            java.util.concurrent.atomic.AtomicBoolean diagnosed = new java.util.concurrent.atomic.AtomicBoolean();
            long deadline = android.os.SystemClock.uptimeMillis() + 5000;
            do {
                scene.onActivity(a -> diagnosed.set("1 错误".contentEquals(
                        a.<android.widget.TextView>findViewById(R.id.lua_issues).getText())));
                if (diagnosed.get()) break;
                android.os.SystemClock.sleep(50);
            } while (android.os.SystemClock.uptimeMillis() < deadline);
            assertTrue("未检测到缺少 end 的语法错误", diagnosed.get());
            tap(R.id.lua_issues);
            check("语法错误", false);
            capture("syntax");
            tap(R.id.btnClose);
            scene.onActivity(a -> present(a, "showSaveFailure", false));
            capture("saveFailure");
            tap(R.id.sheet_close);
            scene.onActivity(a -> present(a, "buildOutput"));
            capture("export");
            tap(R.id.sheet_close);
            scene.onActivity(a -> a.new TemplateImportDialog(a, Collections.singletonList(
                    a.new Template("问候语", "1.0", "print('Hello')"))).show());
            check("问候语", false);
            for (int id : new int[]{R.id.at_head, R.id.at_cursor}) {
                window(id, view -> {
                    view.performClick();
                    assertTrue(((android.widget.RadioButton) view).isChecked());
                });
            }
            capture("insertTemplate");
            tap(R.id.sheet_close);
            scene.onActivity(a -> present(a, "showExitDialog"));
            capture("editorExit");
            tap(R.id.sheet_close);
        } finally {
            file.delete();
            dir.delete();
        }
    }

    @Test public void runError() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = ctx.getSharedPreferences("visual_lua_editor_settings", 0);
        org.junit.Assume.assumeTrue("builtin".equals(prefs.getString("runner", "builtin")));
        String previous = prefs.getString("block_style", null);
        File parent = java.nio.file.Files.createTempDirectory(ctx.getCacheDir().toPath(), "trace").toFile();
        File dir = new File(parent, "成绩统计");
        assertTrue(dir.mkdir());
        CodeTab tab = new CodeTab("main", "主程序", CodeTab.TabType.MAIN);
        tab.addStartBlock();
        add(tab, CodeBlockType.LOCAL_VARIABLE, 0, "n", "3");
        add(tab, CodeBlockType.PRINT, 0, "start()");
        assertTrue(ProjectManager.saveProject(dir.getPath(), Collections.singletonList(tab)));
        try (ActivityScenario<MainActivity> scene = ActivityScenario.launch(
                new Intent(ctx, MainActivity.class).putExtra("path", dir.getPath()))) {
            if (BlockStyle.current(ctx) == null) check("B   缩进树", true);
            tap(R.id.btn_run);
            android.os.SystemClock.sleep(700);
            check("执行错误", false);
            capture("runtimeError");
            tap(android.R.id.button1);
        } finally {
            prefs.edit().putString("block_style", previous).apply();
            new File(dir, "code.json").delete();
            dir.delete();
            parent.delete();
        }
    }

    @Test public void recovery() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = ctx.getSharedPreferences("visual_lua_editor_settings", Context.MODE_PRIVATE);
        String previous = prefs.getString("block_style", null);
        File dir = java.nio.file.Files.createTempDirectory(ctx.getCacheDir().toPath(), "recovery").toFile();
        File project = new File(dir, "code.json");
        File backup = new File(dir, "code_backup_01.json");
        byte[] damaged = "{".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.nio.file.Files.write(project.toPath(), damaged);
        java.nio.file.Files.write(backup.toPath(), damaged);
        Intent editor = new Intent(ctx, MainActivity.class).putExtra("path", dir.getPath());
        try (ActivityScenario<MainActivity> scene = ActivityScenario.launch(editor)) {
            if (BlockStyle.current(ctx) == null) check("B   缩进树", true);
            check("项目解析失败", false);
            capture("damaged");
            tap(android.R.id.button1);
            check("恢复备份", false);
            capture("backup");
            window(android.R.id.button2, view -> {
                android.widget.ListView list = view.getRootView().findViewById(androidx.appcompat.R.id.select_dialog_listview);
                list.performItemClick(list.getChildAt(0), 0, 0);
            });
            tap(android.R.id.button1);
            check("备份无法读取", false);
            assertArrayEquals(damaged, java.nio.file.Files.readAllBytes(project.toPath()));
        } finally {
            prefs.edit().putString("block_style", previous).apply();
            project.delete();
            backup.delete();
            dir.delete();
        }
    }

    @Test public void onboarding() throws Exception {
        try (ActivityScenario<mituran.gglua.tool.MainActivity> scene =
                     ActivityScenario.launch(mituran.gglua.tool.MainActivity.class)) {
            capture("agreement");
            scene.onActivity(a -> present(a, "showExitDialog"));
            capture("appExit");
            tap(R.id.sheet_close);
            scene.onActivity(a -> present(a, "showManageStoragePermissionDialog"));
            capture("permission");
        }
    }

    @Test public void workspaceAndProjectViews() throws Exception {
        // Host the fragments without triggering the launcher's storage permission flow.
        try (ActivityScenario<mituran.gglua.tool.SettingsActivity> host =
                     ActivityScenario.launch(mituran.gglua.tool.SettingsActivity.class)) {
            capture("settings");
            host.onActivity(a -> {
                a.setSupportActionBar(null);
                a.setContentView(R.layout.activity_main);
                a.getSupportFragmentManager().beginTransaction().replace(
                        R.id.fragment_container, new mituran.gglua.tool.HomeFragment()).commitNow();
            });
            check("新建项目", false);
            capture("home");
            host.onActivity(a -> ((androidx.drawerlayout.widget.DrawerLayout)
                    a.findViewById(R.id.home_drawer_layout)).openDrawer(androidx.core.view.GravityCompat.END, false));
            capture("drawer");
            tap(R.id.nav_close);
            tap(R.id.home_decompilers);
            capture("builtin");
            tap(R.id.tool_external);
            capture("external");
            tap(R.id.sheet_close);
            tap(R.id.card4);
            capture("framework");
            tap(R.id.sheet_close);
            host.onActivity(a -> {
                a.getSupportFragmentManager().beginTransaction().replace(
                        R.id.fragment_container, new mituran.gglua.tool.ProjectFragment()).commitNow();
                ((com.google.android.material.bottomnavigation.BottomNavigationView)
                        a.findViewById(R.id.bottom_navigation)).setSelectedItemId(R.id.navigation_project);
            });
            capture("empty");
            File zip = File.createTempFile("import", ".zip",
                    InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());
            try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(zip))) {
                out.putNextEntry(new java.util.zip.ZipEntry("星图/project_info.json"));
                out.write("{\"type\":\"标准lua项目\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.closeEntry();
                out.putNextEntry(new java.util.zip.ZipEntry("星图/code.lua"));
                out.closeEntry();
            }
            host.onActivity(a -> ((mituran.gglua.tool.ProjectFragment)a.getSupportFragmentManager()
                    .findFragmentById(R.id.fragment_container)).previewImport(android.net.Uri.fromFile(zip)));
            long deadline = android.os.SystemClock.uptimeMillis() + 5000;
            while (true) {
                try { check("GGtool/project/星图", false); break; }
                catch (AssertionError waiting) {
                    if (android.os.SystemClock.uptimeMillis() > deadline) throw waiting;
                    android.os.SystemClock.sleep(50);
                }
            }
            capture("importConfirm");
            tap(R.id.sheet_close);
            zip.delete();
            host.onActivity(a -> {
                mituran.gglua.tool.ProjectFragment fragment = (mituran.gglua.tool.ProjectFragment)
                        a.getSupportFragmentManager().findFragmentById(R.id.fragment_container);
                fragment.addProject("成绩统计", "", "", "可视化lua项目", System.currentTimeMillis());
                fragment.addProject("月相日历", "", "", "标准lua项目", System.currentTimeMillis());
                fragment.addProject("计时器", "", "", "标准cpp项目", System.currentTimeMillis());
                com.google.android.material.bottomnavigation.BottomNavigationView nav =
                        a.findViewById(R.id.bottom_navigation);
                nav.setSelectedItemId(R.id.navigation_project);
            });
            check("成绩统计", false);
            capture("projects");
            tap(R.id.project_filter);
            check("类型 · C++", true);
            check("计时器", false);
            tap(R.id.project_batch);
            check("全选", true);
            check("下一步", true);
            check("设置分组", false);
            capture("batchActions");
            tap(R.id.sheet_close);
            tap(R.id.project_filter);
            tap(R.id.btn_manage_top);
            check("项目工具", false);
            capture("projectTools");
            tap(R.id.sheet_close);
            tap(R.id.project_add);
            window(R.id.et_project_name, v -> ((android.widget.EditText) v).setText("星图"));
            capture("projectName");
            tap(R.id.btn_next);
            capture("projectType");
            tap(R.id.sheet_close);
            check("项目操作", true);
            capture("projectMenu");
            tap(R.id.option_rename);
            capture("rename");
            tap(R.id.sheet_close);
            check("项目操作", true);
            tap(R.id.option_delete);
            capture("delete");
            tap(R.id.sheet_close);
            host.onActivity(a -> ((android.widget.EditText) a.findViewById(R.id.search_edit_text)).setText("无匹配"));
            check("没有匹配的项目", false);
            capture("noMatch");
            host.onActivity(a -> ((android.widget.EditText) a.findViewById(R.id.search_edit_text)).setText("成绩"));
            check("成绩统计", false);
        }
    }

    @Test public void textEditorHeaders() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File parent = java.nio.file.Files.createTempDirectory(ctx.getCacheDir().toPath(), "code").toFile();
        File dir = new File(parent, "月相日历");
        assertTrue(dir.mkdir());
        for (String lang : new String[]{"lua", "cpp"}) {
            File file = new File(dir, "code." + lang);
            String content = lang.equals("lua") ? "-- 月相日历\nlocal phases = {\n  \"新月\", \"峨眉月\", \"上弦月\"\n}\nprint(phases[1])"
                    : "int main() {\n    return 0;\n}";
            java.nio.file.Files.write(file.toPath(), content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Intent intent = new Intent(ctx, lang.equals("lua") ? mituran.gglua.tool.CodeEditorLua.class :
                    mituran.gglua.tool.CodeEditorCpp.class).putExtra("path",dir.getPath());
            try (ActivityScenario<android.app.Activity> scene = ActivityScenario.launch(intent)) {
                check("code." + lang, false);
                capture(lang);
                if (lang.equals("lua")) {
                    tap(R.id.btn_find);
                    window(R.id.find_value, v -> ((android.widget.EditText) v).setText("phases"));
                    tap(R.id.toggle_replace);
                    window(R.id.replace_value, v -> ((android.widget.EditText) v).setText("moon"));
                    capture("find");
                    tap(R.id.find_down);
                    tap(R.id.find_close);
                    tap(R.id.btn_log);
                    capture("runLog");
                    tap(R.id.sheet_close);
                    tap(R.id.btn_manage);
                    capture("editorMenu");
                    tap(R.id.sheet_close);
                    tap(R.id.btn_tutorial);
                    capture("functions");
                }
            } finally {
                file.delete();
            }
        }
        dir.delete();
        parent.delete();
    }

    @Test public void pluginExpandsAsOneGroup() throws Exception {
        try (ActivityScenario<mituran.gglua.tool.plugin.PluginManagerActivity> scene =
                     ActivityScenario.launch(mituran.gglua.tool.plugin.PluginManagerActivity.class)) {
            scene.onActivity(a -> {
                mituran.gglua.tool.model.Plugin first = new mituran.gglua.tool.model.Plugin("代码补全", "");
                first.setVersion("1.2");
                first.setDescription("输入时显示可用的函数和变量。");
                first.setEnable(true);
                mituran.gglua.tool.model.Plugin second = new mituran.gglua.tool.model.Plugin("括号配对", "");
                second.setVersion("1.0");
                second.setEnable(true);
                androidx.recyclerview.widget.RecyclerView list = a.findViewById(R.id.recycler_view);
                list.setItemAnimator(null);
                list.setAdapter(new mituran.gglua.tool.plugin.PluginAdapter(a,
                        java.util.Arrays.asList(first, second), null));
            });
            check("代码补全", true);
            capture("plugins");
            check("使用文档", false);
            check("括号配对", true);
            check("暂无描述", false);
        }
    }

    @Test public void chooseOnceAndSwitchInEditor() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = ctx.getSharedPreferences("visual_lua_editor_settings", 0);
        String previous = prefs.getString("block_style", null);
        File parent = java.nio.file.Files.createTempDirectory(ctx.getCacheDir().toPath(), "style").toFile();
        File dir = new File(parent, "成绩统计");
        assertTrue(dir.mkdir());
        CodeTab tab = new CodeTab("main", "主程序", CodeTab.TabType.MAIN);
        tab.addStartBlock();
        add(tab, CodeBlockType.LOCAL_VARIABLE, 0, "marks", "{82,65,96,53}");
        add(tab, CodeBlockType.LOCAL_VARIABLE, 0, "sum", "0");
        add(tab, CodeBlockType.LOCAL_VARIABLE, 0, "pass", "0");
        add(tab, CodeBlockType.LOCAL_VARIABLE, 0, "best", "0");
        add(tab, CodeBlockType.FOR, 0, "i", "1", "#marks");
        add(tab, CodeBlockType.LOCAL_VARIABLE, 1, "s", "marks[i]");
        add(tab, CodeBlockType.VARIABLE_ASSIGN, 1, "sum", "sum + s");
        add(tab, CodeBlockType.IF, 1, "s >= 60");
        add(tab, CodeBlockType.VARIABLE_ASSIGN, 2, "pass", "pass + 1");
        add(tab, CodeBlockType.ELSE, 1);
        add(tab, CodeBlockType.PRINT, 2, "\"未通过\"");
        add(tab, CodeBlockType.END, 1);
        add(tab, CodeBlockType.IF, 1, "s > best");
        add(tab, CodeBlockType.VARIABLE_ASSIGN, 2, "best", "s");
        add(tab, CodeBlockType.END, 1);
        add(tab, CodeBlockType.END, 0);
        add(tab, CodeBlockType.PRINT, 0, "sum");
        assertTrue(ProjectManager.saveProject(dir.getPath(), Collections.singletonList(tab)));
        Intent editor = new Intent(ctx, MainActivity.class).putExtra("path", dir.getPath());
        prefs.edit().remove("block_style").apply();
        try {
            try (ActivityScenario<MainActivity> scene = ActivityScenario.launch(editor)) {
                android.app.Instrumentation test = InstrumentationRegistry.getInstrumentation();
                test.waitForIdleSync();
                test.runOnMainSync(() -> {
                    for (android.view.View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                        android.view.View cancel = root.findViewById(android.R.id.button2);
                        if (cancel != null) cancel.performClick();
                    }
                });
                assertNull(BlockStyle.current(ctx));
            }
            try (ActivityScenario<MainActivity> scene = ActivityScenario.launch(editor)) {
                capture("choice");
                check("选择积木风格", false);
                check("A   拼接积木", true);
                assertEquals(BlockStyle.PUZZLE, BlockStyle.current(ctx));
                check("如果", true);
                capture("puzzle");
                scene.onActivity(a -> a.findViewById(R.id.btn_settings).performClick());
                capture("visualMenu");
                check("积木风格", true);
                check("B   缩进树", true);
                assertEquals(BlockStyle.TREE, BlockStyle.current(ctx));
            }
            try (ActivityScenario<MainActivity> scene = ActivityScenario.launch(editor)) {
                check("如果", true);
                capture("tree");
                tap(R.id.btn_edit);
                check("预览代码", true);
                capture("codePreview");
                tap(R.id.sheet_close);
                check("折叠代码段", true);
                check("展开代码段", true);
                check("循环", false);
                scene.onActivity(a -> {
                    androidx.recyclerview.widget.RecyclerView list = a.findViewById(R.id.code_block_recycler_view);
                    assertEquals(17, list.getAdapter().getItemCount());
                    a.findViewById(R.id.block_insert).performClick();
                });
                capture("blocks");
                window(R.id.filter_blocks, v -> ((android.widget.EditText) v).setText("打印"));
                check("打印输出", false);
                window(R.id.filter_blocks, v -> ((android.widget.EditText) v).setText(""));
                check("系统输出", true);
                check("打印输出", true);
                scene.onActivity(a -> {
                    androidx.recyclerview.widget.RecyclerView list = a.findViewById(R.id.code_block_recycler_view);
                    assertEquals(18, list.getAdapter().getItemCount());
                });
            }
            try (ActivityScenario<mituran.gglua.tool.SettingsActivity> settings =
                         ActivityScenario.launch(mituran.gglua.tool.SettingsActivity.class)) {
                check("可视化编辑器", true);
                capture("visualPrefs");
                check("积木风格", true);
                check("A   拼接积木", true);
                assertEquals(BlockStyle.PUZZLE, BlockStyle.current(ctx));
            }
            try (ActivityScenario<mituran.gglua.tool.template.TemplateEditorActivity> template =
                         ActivityScenario.launch(mituran.gglua.tool.template.TemplateEditorActivity.class)) {
                capture("template");
                check("创建", false);
            }
        } finally {
            prefs.edit().putString("block_style", previous).apply();
            new File(dir, "code.json").delete();
            dir.delete();
            parent.delete();
        }
    }
}
