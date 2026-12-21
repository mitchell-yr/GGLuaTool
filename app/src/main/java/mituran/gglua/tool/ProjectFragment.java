package mituran.gglua.tool;

import androidx.appcompat.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Environment;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.fragment.app.Fragment;

import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import mituran.gglua.tool.VisualLuaScriptEditor.luaksh.MainActivity;
import mituran.gglua.tool.plugin.PluginManagerActivity;
import mituran.gglua.tool.storage.SafeFileWriter;
import mituran.gglua.tool.template.TemplateManagerActivity;


public class ProjectFragment extends Fragment {

    private static final java.util.concurrent.ExecutorService IO =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final ProjectStore store = new ProjectStore(new File(Environment.getExternalStorageDirectory(), "GGtool"));
    private ProjectTransfer transfer;
    private File pendingSave;
    private boolean pendingShare;
    private ProjectTransfer.Preview pendingImport;

    private final androidx.activity.result.ActivityResultLauncher<String[]> picker = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) task("检查导入文件", () -> transfer.prepare(uri), this::confirmImport);
            });

    private final androidx.activity.result.ActivityResultLauncher<String> destination = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip"), uri -> {
                File project = pendingSave;
                pendingSave = null;
                if (uri == null || project == null) return;
                ProjectArchive.Mode mode = pendingShare ? ProjectArchive.Mode.SHARE : ProjectArchive.Mode.BACKUP;
                task("保存项目", () -> {
                    transfer.saveTo(project,uri,mode);
                    return "已保存到所选位置";
                }, this::toast);
            });

    @Override public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (pendingSave != null) {
            state.putString("pendingProject",pendingSave.getName());
            state.putBoolean("pendingShare",pendingShare);
        }
    }

    @Override public void onDestroyView() {
        if (pendingImport != null) IO.execute(pendingImport::close);
        pendingImport = null;
        super.onDestroyView();
    }

    private void toast(String message) {
        Toast.makeText(requireContext(),message,Toast.LENGTH_LONG).show();
    }

    private void refresh() {
        initData();
        filterProjects(searchEditText.getText().toString());
    }

    private <T> void task(String title, java.util.concurrent.Callable<T> operation,
                          java.util.function.Consumer<T> success) {
        View owner = requireView();
        AlertDialog progress = new SheetBuilder(requireContext()).setCancelable(false)
                .setTitle(title).setView(new android.widget.ProgressBar(requireContext())).create();
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable show = () -> { if (getView() == owner && isResumed()) progress.show(); };
        main.postDelayed(show, 250);
        getViewLifecycleOwner().getLifecycle().addObserver(new androidx.lifecycle.DefaultLifecycleObserver() {
            @Override public void onDestroy(androidx.lifecycle.LifecycleOwner source) {
                main.removeCallbacks(show);
                progress.dismiss();
            }
            @Override public void onPause(androidx.lifecycle.LifecycleOwner source) { progress.dismiss(); }
        });
        IO.execute(() -> {
            try {
                T result = operation.call();
                main.post(() -> {
                    main.removeCallbacks(show);
                    progress.dismiss();
                    if (getView() == owner && isAdded()) success.accept(result);
                    else if (result instanceof ProjectTransfer.Preview) IO.execute(((ProjectTransfer.Preview)result)::close);
                });
            } catch (Exception error) {
                main.post(() -> {
                    main.removeCallbacks(show);
                    progress.dismiss();
                    if (getView() == owner && isAdded()) toast(title + "失败，" + error.getMessage());
                });
            }
        });
    }

    private EditText searchEditText;
    private View btnManageTop;
    private LinearLayout cardsContainer;
    private List<ProjectItem> projectList = new ArrayList<>();
    private List<ProjectItem> filteredList = new ArrayList<>();

    //project文件夹
    private JSONArray projectsJsonArray;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_project, container, false);

        transfer = new ProjectTransfer(requireContext(),store);
        if (savedInstanceState != null && savedInstanceState.containsKey("pendingProject")) {
            pendingSave = new File(store.projects,savedInstanceState.getString("pendingProject"));
            pendingShare = savedInstanceState.getBoolean("pendingShare");
        }
        initViews(view);
        setupListeners();
        view.findViewById(R.id.project_add).setOnClickListener(v -> projectAction(0));
        getParentFragmentManager().setFragmentResultListener("workspace_action", getViewLifecycleOwner(),
                (key, args) -> projectAction(args.getInt("action")));
        return view;
    }

    @Override public void onStart() {
        super.onStart();
        initData();
        filterProjects(searchEditText.getText().toString());
    }

    private void initViews(View view) {
        searchEditText = view.findViewById(R.id.search_edit_text);
        btnManageTop = view.findViewById(R.id.btn_manage_top);
        cardsContainer = view.findViewById(R.id.cards_container);
    }

    private void initData() {

        projectList.clear();
        filteredList.clear();

        //加载project目录
        try{
            projectsJsonArray = scanProjects();
            for (int i = 0; i < projectsJsonArray.length(); i++) {
                JSONObject project = projectsJsonArray.getJSONObject(i);

                String name = project.getString("name");
                String path = project.getString("path");
                JSONObject info = project.optJSONObject("information");
                if (info == null || !info.has("type")) continue;
                String type = info.getString("type");
                long lastModified = modified(path, info);

                projectList.add(new ProjectItem(name, "项目类型：" +type,path,type,lastModified));


            }
        } catch (JSONException e) {
            projectList.add(new ProjectItem("损坏的项目", "项目文件损坏无法读取","","", 0));
            Log.e("TAG", "解析项目数据失败: " + e.getMessage());
        }

        // 根据设置排序
        applyPinStatus();
        sortProjectList();

        filteredList.addAll(projectList);
    }

    /**
     * 根据设置排序项目列表（置顶项目优先，然后按设置排序）
     */
    private void sortProjectList() {
        SharedPreferences prefs = getContext().getSharedPreferences("AppSettings", Context.MODE_PRIVATE);
        String sortMode = prefs.getString("project_sort_mode", "name");

        Comparator<ProjectItem> comparator;
        if ("last_modified".equals(sortMode)) {
            // 按最后修改时间降序（最近修改的在前）
            comparator = (a, b) -> Long.compare(b.lastModified, a.lastModified);
        } else {
            // 按名称升序
            comparator = (a, b) -> a.getTitle().compareToIgnoreCase(b.getTitle());
        }

        Collections.sort(projectList, (a, b) -> {
            // 置顶项目排在最前
            if (a.pinned && !b.pinned) return -1;
            if (!a.pinned && b.pinned) return 1;
            // 同为置顶或同为非置顶，按原排序规则
            return comparator.compare(a, b);
        });
    }

    /**
     * 从 SharedPreferences 读取置顶项目路径，标记 projectList 中匹配的项目
     */
    private void applyPinStatus() {
        Set<String> pinnedPaths = getPinnedPaths();
        for (ProjectItem item : projectList) {
            item.pinned = pinnedPaths.contains(item.getPath());
        }
    }

    /**
     * 获取置顶项目路径集合
     */
    private Set<String> getPinnedPaths() {
        SharedPreferences prefs = getContext().getSharedPreferences("AppSettings", Context.MODE_PRIVATE);
        String json = prefs.getString("pinned_projects", null);
        Set<String> paths = new HashSet<>();
        if (json != null) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    paths.add(arr.getString(i));
                }
            } catch (JSONException ignored) {}
        }
        return paths;
    }

    /**
     * 保存置顶项目路径到 SharedPreferences
     */
    private void savePinnedPaths() {
        JSONArray arr = new JSONArray();
        for (ProjectItem item : projectList) {
            if (item.pinned) {
                arr.put(item.getPath());
            }
        }
        getContext().getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
                .edit().putString("pinned_projects", arr.toString()).apply();
    }

    /**
     * 切换项目置顶状态
     */
    private void togglePinProject(ProjectItem item) {
        item.pinned = !item.pinned;
        savePinnedPaths();
        sortProjectList();
        filterProjects(searchEditText.getText().toString());
        Toast.makeText(getContext(),
                item.pinned ? "已置顶" : "已取消置顶",
                Toast.LENGTH_SHORT).show();
    }

    private void setupListeners() {
        // 顶部管理按钮点击事件
        btnManageTop.setOnClickListener(v -> {
            showTopManageDialog();
        });

        // 搜索框文本变化监听
        searchEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filterProjects(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });
    }

    //顶部管理按钮弹窗
    private void showTopManageDialog() {
        String[] options = {"新建项目", "导入 Lua 或 ZIP", "插件管理", "模板管理", "回收站"};


        AlertDialog.Builder builder = new SheetBuilder(requireContext()).icons(R.drawable.bp_plus, R.drawable.bp_fileinput, R.drawable.bp_puzzle, R.drawable.bp_filecode);
        builder.setTitle("项目工具")
                .setItems(options, (dialog, which) -> projectAction(which))
                .show();
    }

    private void projectAction(int which) {
        switch (which) {
            case 4: showTrash(); break;
            case 0:
                // 新建项目
                // 显示创建项目对话框

                ProjectTypeDialog.showProjectNameDialog(getContext(), new ProjectTypeDialog.OnProjectCreatedListener() {
                    @Override
                    public void onProjectCreated(String projectName, ProjectTypeDialog.ProjectType type) {
                        task("创建项目", () -> store.create(projectName, dir ->
                                ProjectTransfer.initialize(dir,type.getDisplayName())), created -> refresh());
                    }
                    @Override
                    public boolean isProjectNameExists2(String projectName) {
                        // 返回 true 表示名称已存在，false 表示名称可用
                        return isProjectNameExists(projectName);
                    }
                });
                break;
            case 1:
                // 导入项目
                importProject();
                break;
            case 2:
                // 插件管理
                managePlugins();
                break;
            case 3:
                // 模板管理
                manageTemplates();
                break;
        }
    }

    private void importProject() {
        try { picker.launch(new String[]{"*/*"}); }
        catch (android.content.ActivityNotFoundException e) { toast("没有可用的文件选择器"); }
    }

    private void confirmImport(ProjectTransfer.Preview preview) {
        pendingImport = preview;
        View view = getLayoutInflater().inflate(R.layout.bp_import_project,null);
        ((TextView)view.findViewById(R.id.import_file)).setText(preview.display);
        ((TextView)view.findViewById(R.id.import_size)).setText((preview.lua ? "Lua" : "ZIP") + "  ·  "
                + android.text.format.Formatter.formatShortFileSize(requireContext(), preview.bytes));
        ((TextView)view.findViewById(R.id.import_type)).setText(preview.type);
        ((TextView)view.findViewById(R.id.import_folder)).setText("GGtool/project/" + preview.name);
        new SheetBuilder(requireContext()).setTitle("导入项目").setView(view)
                .setNegativeButton("重新选择", (d,i) -> importProject())
                .setPositiveButton("导入项目", (d,i) -> {
                    pendingImport = null;
                    task("导入项目", () -> transfer.install(preview), file -> {
                        refresh();
                        toast("已导入 " + file.getName());
                    });
                }).setOnDismissListener(d -> {
                    if (pendingImport == preview) {
                        pendingImport = null;
                        IO.execute(preview::close);
                    }
                }).show();
    }

    //插件管理
    private void managePlugins() {
        Intent intent=new Intent();
        intent.setClass(getContext(), PluginManagerActivity.class);
        startActivity(intent);
    }

    //模板管理
    private void manageTemplates() {
        Intent intent = new Intent();
        intent.setClass(getContext(), TemplateManagerActivity.class);
        startActivity(intent);
    }

    //检查项目名称是否已存在
    private boolean isProjectNameExists(String projectName) {
        for (ProjectItem item : projectList) {
            if (item.getTitle().equals(projectName)) {
                return true;
            }
        }
        return false;
    }

    //检查项目名称是否已存在（排除当前项目）
    private boolean isProjectNameExists(String projectName, ProjectItem excludeItem) {
        for (ProjectItem item : projectList) {
            if (item != excludeItem && item.getTitle().equals(projectName)) {
                return true;
            }
        }
        return false;
    }

    //扫描项目目录
    private static JSONArray scanProjects() {
        try {
            // 创建结果JSON数组
            JSONArray projectsArray = new JSONArray();

            // 获取目标目录路径
            File sdcard = Environment.getExternalStorageDirectory();
            File projectsDir = new File(sdcard, "GGtool/project");

//            // 检查目录是否存在
//            if (!projectsDir.exists() || !projectsDir.isDirectory()) {
//                Log.e("TAG", "目录不存在: " + projectsDir.getAbsolutePath());
//                return;
//            }

            // 获取所有子目录
            File[] subDirs = projectsDir.listFiles();
            if (subDirs != null) {
                for (File subDir : subDirs) {
                    // 只处理目录
                    if (subDir.isDirectory() && !subDir.isHidden() && !java.nio.file.Files.isSymbolicLink(subDir.toPath())) {
                        // 检查是否存在 project_info.json 文件
                        File jsonFile = new File(subDir, "project_info.json");
                        if (jsonFile.exists() && jsonFile.isFile()) {
                            // 创建项目对象
                            JSONObject projectObj = new JSONObject();

                            // 设置name（文件夹名）
                            projectObj.put("name", subDir.getName());

                            // 设置path（子目录路径）
                            projectObj.put("path", subDir.getAbsolutePath());

                            // 读取并设置information（project_info.json内容）
                            String jsonContent = readJsonFile(jsonFile);
                            if (jsonContent != null) {
                                try {
                                    JSONObject infoJson = new JSONObject(jsonContent);
                                    projectObj.put("information", infoJson);
                                } catch (JSONException e) {
                                    // 如果JSON解析失败，直接存储字符串
                                    projectObj.put("information", jsonContent);
                                }
                            }

                            // 添加到数组
                            projectsArray.put(projectObj);
                        }
                    }
                }
            }

            // 使用扫描结果
            return projectsArray;

        } catch (JSONException e) {
            Log.e("TAG", "JSON处理错误: " + e.getMessage());
            return new JSONArray();
        }
    }

    //读取JSON文件内容
    private static String readJsonFile(File file) {
        StringBuilder content = new StringBuilder();
        BufferedReader reader = null;

        try {
            FileInputStream fis = new FileInputStream(file);
            InputStreamReader isr = new InputStreamReader(fis, "UTF-8");
            reader = new BufferedReader(isr);

            String line;
            while ((line = reader.readLine()) != null) {
                content.append(line);
                content.append("\n");
            }

            return content.toString();

        } catch (IOException e) {
            Log.e("TAG", "读取文件失败: " + file.getAbsolutePath(), e);
            return null;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        }
    }



    private void filterProjects(String query) {
        filteredList.clear();

        if (query.isEmpty()) {
            filteredList.addAll(projectList);
        } else {
            String lowerQuery = query.toLowerCase();
            for (ProjectItem item : projectList) {
                if (item.getTitle().toLowerCase().contains(lowerQuery) ||
                        item.getDescription().toLowerCase().contains(lowerQuery)) {
                    filteredList.add(item);
                }
            }
        }

        displayCards();
    }

    private void displayCards() {
        cardsContainer.removeAllViews();

        boolean pinned = true;
        boolean first = true;
        for (ProjectItem item : filteredList) {
            if (first || pinned != item.pinned) {
                pinned = item.pinned;
                cardsContainer.addView(groupHeader(pinned, first));
                first = false;
            }
            cardsContainer.addView(createCardView(item));
        }
        if (first) {
            boolean searching = searchEditText.length() > 0;
            View empty = getLayoutInflater().inflate(R.layout.bp_project_empty, cardsContainer, false);
            TextView title = empty.findViewById(R.id.empty_title);
            TextView action = empty.findViewById(R.id.empty_action);
            if (searching) {
                title.setText("没有匹配的项目");
                action.setText("清空搜索");
                empty.findViewById(R.id.empty_import).setVisibility(View.GONE);
            }
            action.setOnClickListener(v -> {
                if (searching) searchEditText.setText("");
                else projectAction(0);
            });
            empty.findViewById(R.id.empty_import).setOnClickListener(v -> importProject());
            cardsContainer.addView(empty);
        }
    }

    private View groupHeader(boolean pinned, boolean first) {
        View header = getLayoutInflater().inflate(R.layout.item_project_heading, cardsContainer, false);
        TextView title = header.findViewById(R.id.project_group);
        if (pinned) {
            title.setText("置顶");
            title.setCompoundDrawablesWithIntrinsicBounds(R.drawable.bp_pin, 0, 0, 0);
        }
        TextView order = header.findViewById(R.id.project_order);
        if (!first) order.setVisibility(View.GONE);
        SharedPreferences prefs = requireContext().getSharedPreferences("AppSettings", Context.MODE_PRIVATE);
        boolean recent = "last_modified".equals(prefs.getString("project_sort_mode", "name"));
        order.setText(recent ? "最近修改" : "按名称");
        order.setOnClickListener(v -> {
            prefs.edit().putString("project_sort_mode", recent ? "name" : "last_modified").apply();
            sortProjectList();
            filterProjects(searchEditText.getText().toString());
        });
        return header;
    }

    private View createCardView(ProjectItem item) {
        View row = getLayoutInflater().inflate(R.layout.item_project_card, cardsContainer, false);
        ((TextView) row.findViewById(R.id.tv_title)).setText(item.getTitle());
        ((TextView) row.findViewById(R.id.tv_description)).setText(summary(item.type, item.lastModified));
        ImageView icon = row.findViewById(R.id.project_icon);
        icon.setImageResource("可视化lua项目".equals(item.type) ? R.drawable.bp_network : R.drawable.bp_filecode);
        row.findViewById(R.id.btn_operate).setOnClickListener(v -> showManageDialog(item));
        row.setOnClickListener(v -> open(requireContext(), item.path, item.type));
        row.setOnLongClickListener(v -> { showManageDialog(item); return true; });
        return row;
    }

    static void open(Context context, String path, String type) {
        Class<?> editor = "可视化lua项目".equals(type) ? MainActivity.class :
                "标准cpp项目".equals(type) ? CodeEditorCpp.class : CodeEditorLua.class;
        context.startActivity(new Intent(context, editor).putExtra("path", path));
    }

    static String summary(String type, long time) {
        String language = "可视化lua项目".equals(type) ? "可视化 Lua" :
                "标准cpp项目".equals(type) ? "C++" : "Lua";
        if (time <= 0) return language;
        long min = Math.max(0, (System.currentTimeMillis() - time) / 60000);
        String ago = min < 1 ? "刚刚" : min < 60 ? min + " 分钟前" : min < 1440 ?
                min / 60 + " 小时前" : android.text.format.DateFormat.format("MM月dd日", time).toString();
        return language + "    ·    " + ago;
    }

    private static long modified(String path, JSONObject info) {
        String type = info.optString("type");
        String code = "可视化lua项目".equals(type) ? "code.json" :
                "标准cpp项目".equals(type) ? "code.cpp" : "code.lua";
        return Math.max(info.optLong("lastModified"), new File(path, code).lastModified());
    }

    static ProjectItem latest() {
        ProjectItem latest = null;
        JSONArray all = scanProjects();
        if (all == null) return null;
        for (int i = 0; i < all.length(); i++) {
            JSONObject project = all.optJSONObject(i);
            JSONObject info = project.optJSONObject("information");
            if (info == null || !info.has("type")) continue;
            String path = project.optString("path");
            long modified = modified(path, info);
            if (latest == null || modified > latest.lastModified)
                latest = new ProjectItem(project.optString("name"), "", path, info.optString("type"), modified);
        }
        return latest;
    }

    private void showManageDialog(ProjectItem item) {
        // 使用 BottomSheetDialog 创建底部弹窗
        android.app.Dialog bottomSheetDialog = new android.app.Dialog(requireContext(), R.style.BlueprintDialog);
        bottomSheetDialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        View bottomSheetView = LayoutInflater.from(getContext())
                .inflate(R.layout.dialog_project_manage, null);

        // 获取弹窗中的各个选项视图
        LinearLayout renameOption = bottomSheetView.findViewById(R.id.option_rename);
        LinearLayout shareOption = bottomSheetView.findViewById(R.id.option_share);
        LinearLayout exportOption = bottomSheetView.findViewById(R.id.option_export);
        LinearLayout pinOption = bottomSheetView.findViewById(R.id.option_pin);
        TextView tvPinText = bottomSheetView.findViewById(R.id.tv_pin_text);
        ImageView ivPinIcon = bottomSheetView.findViewById(R.id.iv_pin_icon);
        LinearLayout deleteOption = bottomSheetView.findViewById(R.id.option_delete);
        TextView projectTitle = bottomSheetView.findViewById(R.id.dialog_project_title);

        // 设置项目标题
        projectTitle.setText(item.getTitle());

        // 根据置顶状态更新文字和图标
        if (item.pinned) {
            tvPinText.setText("取消置顶");
            ivPinIcon.setColorFilter(requireContext().getColor(R.color.accent_blue));
        } else {
            tvPinText.setText("置顶");
            ivPinIcon.setColorFilter(requireContext().getColor(R.color.accent_blue));
        }

        // 设置各选项的点击事件
        renameOption.setOnClickListener(v -> {
            bottomSheetDialog.dismiss();
            showRenameDialog(item);
        });

        shareOption.setOnClickListener(v -> {
            bottomSheetDialog.dismiss();
            shareProject(item);
        });

        exportOption.setOnClickListener(v -> {
            bottomSheetDialog.dismiss();
            exportProject(item);
        });

        pinOption.setOnClickListener(v -> {
            bottomSheetDialog.dismiss();
            togglePinProject(item);
        });

        deleteOption.setOnClickListener(v -> {
            bottomSheetDialog.dismiss();
            showDeleteConfirmDialog(item);
        });

        bottomSheetDialog.setContentView(bottomSheetView);
        bottomSheetDialog.show();
        SheetBuilder.position(bottomSheetDialog, false);
    }

    //添加重名检测
    private void showRenameDialog(ProjectItem item) {
        AlertDialog.Builder builder = new SheetBuilder(getContext());
        View dialogView = LayoutInflater.from(getContext())
                .inflate(R.layout.dialog_rename_project, null);

        EditText editTextName = dialogView.findViewById(R.id.edit_text_project_name);
        ((TextView) dialogView.findViewById(R.id.original_name)).setText("原名称为 “" + item.getTitle() + "”");
        editTextName.setText(item.getTitle());
        editTextName.setSelection(item.getTitle().length());

        builder.setView(dialogView)
                .setTitle("重命名项目")
                .setPositiveButton("保存名称", (dialog, which) -> {
                    String newName = editTextName.getText().toString().trim();
                    if (!newName.isEmpty()) {
                        // 检查新名称是否与其他项目重复
                        if (isProjectNameExists(newName, item)) {
                            Toast.makeText(getContext(), "项目名称已存在，请使用其他名称", Toast.LENGTH_SHORT).show();
                        } else {
                            File folder = new File(item.getPath());
                            if (newName.equals(item.getTitle())) return;
                            task("重命名项目", () -> store.rename(folder,newName), renamed -> {
                                item.path = renamed.getAbsolutePath();
                                savePinnedPaths();
                                refresh();
                                toast("项目已重命名");
                            });
                        }
                    } else {
                        Toast.makeText(getContext(), "项目名称不能为空", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void shareProject(ProjectItem item) { exportProject(item,true); }

    private void exportProject(ProjectItem item) { exportProject(item,false); }

    private void exportProject(ProjectItem item, boolean share) {
        File project = new File(item.path);
        ProjectArchive.Mode mode = share ? ProjectArchive.Mode.SHARE : ProjectArchive.Mode.BACKUP;
        new SheetBuilder(requireContext()).setTitle(share ? "精简分享" : "完整备份")
                .setMessage(share ? "包含项目描述、源码和 Lua 模块。排除历史版本、编译产物和其他附件。"
                        : "包含源码、模块、附件和历史版本。未保存的私有草稿不会导出。")
                .setNegativeButton("取消",null)
                .setNeutralButton("选择保存位置",(d,i) -> {
                    pendingSave = project;
                    pendingShare = share;
                    try { destination.launch(item.title + (share ? "_分享.zip" : "_备份.zip")); }
                    catch (android.content.ActivityNotFoundException e) { toast("没有可用的文件选择器"); }
                })
                .setPositiveButton(share ? "分享源码" : "保存到 GGtool/export", (d,i) ->
                        task("打包项目", () -> ProjectArchive.pack(project,store.exports,mode), zip -> {
                            if (share) shareExportedFile(zip);
                            else toast("已备份至 " + zip);
                        })).show();
    }

    private void shareExportedFile(File file) {
        try {
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("application/zip");

            // 使用FileProvider处理文件URI（Android 7.0+需要）
            android.net.Uri fileUri;
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                fileUri = androidx.core.content.FileProvider.getUriForFile(
                        getContext(),
                        getContext().getPackageName() + ".fileprovider",
                        file
                );
                shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                fileUri = android.net.Uri.fromFile(file);
            }

            shareIntent.putExtra(Intent.EXTRA_STREAM, fileUri);
            shareIntent.putExtra(Intent.EXTRA_SUBJECT, "项目导出: " + file.getName());
            startActivity(Intent.createChooser(shareIntent, "分享项目文件"));
        } catch (Exception e) {
            Log.e("ProjectFragment", "分享文件失败", e);
            Toast.makeText(getContext(), "分享失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void showDeleteConfirmDialog(ProjectItem item) {
        new SheetBuilder(requireContext()).destructive().setTitle("移入回收站")
                .setMessage("“" + item.title + "”及备份将一起移入回收站，可从项目工具中恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("移入回收站", (d,i) ->
                        task("移入回收站", () -> store.recycle(new File(item.path)), file -> {
                            item.pinned = false;
                            savePinnedPaths();
                            refresh();
                            toast("已移入回收站");
                        })).show();
    }

    private void showTrash() {
        task("读取回收站",store::recycled, items -> {
            if (items.isEmpty()) { toast("回收站为空"); return; }
            String[] labels = new String[items.size()];
            for (int i=0;i<labels.length;i++) {
                File item = items.get(i);
                labels[i] = item.getName() + "  ·  " + android.text.format.DateFormat.format(
                        "MM月dd日 HH:mm",item.getParentFile().lastModified());
            }
            new SheetBuilder(requireContext()).setTitle("回收站").setItems(labels,(d,i) -> {
                File file = items.get(i);
                new SheetBuilder(requireContext()).setTitle(file.getName())
                        .setMessage("恢复时如有同名项目，将自动添加序号。")
                        .setNegativeButton("取消",null)
                        .setNeutralButton("永久删除",(dialog,id) -> confirmPurge(file))
                        .setPositiveButton("恢复",(dialog,id) -> task("恢复项目", () -> store.restore(file),
                                result -> { refresh(); toast("已恢复 " + result.getName()); })).show();
            }).show();
        });
    }

    private void confirmPurge(File item) {
        File privateRoot = requireContext().getNoBackupFilesDir();
        new SheetBuilder(requireContext()).destructive().setTitle("永久删除项目")
                .setMessage("“" + item.getName() + "”的代码和所有版本将彻底删除，无法撤销。")
                .setNegativeButton("取消",null)
                .setPositiveButton("永久删除",(d,i) -> task("永久删除", () -> {
                    String key = ProjectStore.key(item);
                    store.purge(item);
                    java.nio.file.Files.deleteIfExists(new File(privateRoot, "lua-drafts/" + key + ".lua").toPath());
                    return "已永久删除";
                },this::toast)).show();
    }

    // 内部类：项目数据模型
    static class ProjectItem {
        void openIn(Context context) { open(context, path, type); }
        String subtitle() { return summary(type, lastModified); }

        private String title;
        private String description;

        private String type;

        private String path;

        private long lastModified;
        private boolean pinned;

        public ProjectItem(String title, String description,String path,String type, long lastModified) {
            this.title = title;
            this.description = description;
            this.path = path;
            this.type = type;
            this.lastModified = lastModified;
            this.pinned = false;
        }

        public String getTitle() {
            return title;
        }

        public void setTitle(String title) {
            this.title = title;
        }

        public String getDescription() {
            return description;
        }

        public String getType() {
            return type;
        }

        public String getPath() {
            return path;
        }

        public long getLastModified() {
            return lastModified;
        }

        public void setDescription(String description) {
            this.description = description;
        }
    }
}
