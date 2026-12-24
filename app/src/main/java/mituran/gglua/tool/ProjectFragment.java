package mituran.gglua.tool;

import androidx.appcompat.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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


import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import mituran.gglua.tool.VisualLuaScriptEditor.luaksh.MainActivity;
import mituran.gglua.tool.plugin.PluginManagerActivity;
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
                if (uri != null) previewImport(uri);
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
        state.putString("filter",filter);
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
    }

    private <T> void task(String title, java.util.concurrent.Callable<T> operation,
                          java.util.function.Consumer<T> success) {
        View owner = requireView();
        AlertDialog progress = new SheetBuilder(requireContext()).setCancelable(false)
                .setTitle(title).setView(new android.widget.ProgressBar(requireContext())).create();
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable show = () -> { if (getView() == owner && isResumed()) progress.show(); };
        main.postDelayed(show, 250);
        androidx.lifecycle.Lifecycle lifecycle = getViewLifecycleOwner().getLifecycle();
        androidx.lifecycle.DefaultLifecycleObserver observer = new androidx.lifecycle.DefaultLifecycleObserver() {
            @Override public void onDestroy(androidx.lifecycle.LifecycleOwner source) {
                main.removeCallbacks(show);
                progress.dismiss();
            }
            @Override public void onPause(androidx.lifecycle.LifecycleOwner source) { progress.dismiss(); }
        };
        lifecycle.addObserver(observer);
        IO.execute(() -> {
            try {
                T result = operation.call();
                main.post(() -> {
                    lifecycle.removeObserver(observer);
                    main.removeCallbacks(show);
                    progress.dismiss();
                    if (getView() == owner && isAdded()) success.accept(result);
                    else if (result instanceof ProjectTransfer.Preview) IO.execute(((ProjectTransfer.Preview)result)::close);
                });
            } catch (Exception error) {
                main.post(() -> {
                    lifecycle.removeObserver(observer);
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

    private String filter = "";
    private TextView filterButton;
    private int scanGeneration;
    private final String[] sortValues = {"name","last_modified","opened"};
    private final String[] sortNames = {"按名称","最近修改","最近打开"};

    private SharedPreferences preferences() {
        return requireContext().getSharedPreferences("AppSettings",Context.MODE_PRIVATE);
    }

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
        filterButton = view.findViewById(R.id.project_filter);
        filterButton.setOnClickListener(v -> {
            if (filter.isEmpty()) chooseFilter();
            else { filter = ""; filterProjects(searchEditText.getText().toString()); }
        });
        view.findViewById(R.id.project_batch).setOnClickListener(v -> selectProjects());
        view.findViewById(R.id.project_import).setOnClickListener(v -> importProject());
        if (savedInstanceState != null) filter = savedInstanceState.getString("filter","");
        setupListeners();
        view.findViewById(R.id.project_add).setOnClickListener(v -> projectAction(0));
        getParentFragmentManager().setFragmentResultListener("workspace_action", getViewLifecycleOwner(),
                (key, args) -> projectAction(args.getInt("action")));
        return view;
    }

    @Override public void onStart() {
        super.onStart();
        initData();
    }

    private void initViews(View view) {
        searchEditText = view.findViewById(R.id.search_edit_text);
        btnManageTop = view.findViewById(R.id.btn_manage_top);
        cardsContainer = view.findViewById(R.id.cards_container);
    }

    private void initData() {
        int generation = ++scanGeneration;
        if (!ProjectStorageAccess.isGranted(requireContext())) {
            showStorageRequired();
            return;
        }
        SharedPreferences prefs = preferences();
        task("读取项目", () -> scanProjects(prefs), items -> {
            if (generation != scanGeneration) return;
            projectList = items;
            applyPinStatus();
            sortProjectList();
            filterProjects(searchEditText.getText().toString());
        });
    }

    /**
     * 根据设置排序项目列表（置顶项目优先，然后按设置排序）
     */
    private void sortProjectList() {
        SharedPreferences prefs = getContext().getSharedPreferences("AppSettings", Context.MODE_PRIVATE);
        String sortMode = prefs.getString("project_sort_mode", "name");

        Comparator<ProjectItem> comparator;
        if ("opened".equals(sortMode)) {
            comparator = Comparator.comparingLong((ProjectItem p) -> p.opened).reversed()
                    .thenComparing(p -> p.title);
        } else if ("last_modified".equals(sortMode)) {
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


        AlertDialog.Builder builder = new SheetBuilder(requireContext()).icons(R.drawable.bp_plus, R.drawable.bp_fileinput, R.drawable.bp_puzzle, R.drawable.bp_filecode, R.drawable.bp_trash2);
        builder.setTitle("项目工具")
                .setItems(options, (dialog, which) -> projectAction(which))
                .show();
    }

    private void projectAction(int which) {
        if (!ensureStorageAccess()) return;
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
        if (!ensureStorageAccess()) return;
        try { picker.launch(new String[]{"*/*"}); }
        catch (android.content.ActivityNotFoundException e) { toast("没有可用的文件选择器"); }
    }

    /** Never show a false "no projects" state or open creation dialogs without access. */
    private boolean ensureStorageAccess() {
        if (ProjectStorageAccess.isGranted(requireContext())) return true;
        showStorageRequired();
        ProjectStorageAccess.request(requireActivity());
        return false;
    }

    private void showStorageRequired() {
        projectList = new ArrayList<>();
        filteredList = new ArrayList<>();
        cardsContainer.removeAllViews();
        filterButton.setText(filter.isEmpty() ? "筛选" : filter + " ×");
        View empty = getLayoutInflater().inflate(R.layout.bp_project_empty, cardsContainer, false);
        TextView title = empty.findViewById(R.id.empty_title);
        TextView action = empty.findViewById(R.id.empty_action);
        title.setText("需要存储权限才能读取项目");
        title.setGravity(android.view.Gravity.CENTER);
        action.setText("前往授权");
        action.setOnClickListener(v -> ensureStorageAccess());
        empty.findViewById(R.id.empty_import).setVisibility(View.GONE);
        cardsContainer.addView(empty);
    }

    public void previewImport(android.net.Uri uri) {
        task("检查导入文件", () -> transfer.prepare(uri), this::confirmImport);
    }

    public void addProject(String title,String description,String path,String type,long lastModified) {
        projectList.add(new ProjectItem(title,description,path,type,lastModified));
        sortProjectList();
        filterProjects(searchEditText.getText().toString());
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

    private static List<ProjectItem> scanProjects(SharedPreferences prefs) {
        List<ProjectItem> result = new ArrayList<>();
        File root = new File(Environment.getExternalStorageDirectory(),"GGtool/project");
        File[] folders = root.listFiles();
        if (folders == null) return result;
        for (File dir : folders) {
            if (!dir.isDirectory() || dir.isHidden() || java.nio.file.Files.isSymbolicLink(dir.toPath())) continue;
            try {
                JSONObject info = ProjectInfo.read(dir);
                String type = info.getString("type");
                ProjectItem item = new ProjectItem(dir.getName(),type,dir.getAbsolutePath(),type,
                        modified(dir.getAbsolutePath(),info));
                item.created = info.optLong("createdAt");
                item.group = info.optString("group");
                item.tags = ProjectInfo.tags(info.optString("tags"));
                item.opened = prefs.getLong("opened." + ProjectStore.key(dir),0);
                result.add(item);
            } catch (Exception invalid) { Log.w("Projects","无法读取项目 " + dir.getName(),invalid); }
        }
        return result;
    }

    private void chooseFilter() {
        java.util.Set<String> labels = new java.util.TreeSet<>();
        for (ProjectItem item : projectList) labels.addAll(item.categories());
        List<String> entries = new ArrayList<>(labels);
        entries.add(0,"全部项目");
        new SheetBuilder(requireContext()).setTitle("按类型、分组或标签筛选")
                .setSingleChoiceItems(entries.toArray(new String[0]), Math.max(0,entries.indexOf(filter)),(d,i) -> {
                    filter = i == 0 ? "" : entries.get(i);
                    filterProjects(searchEditText.getText().toString());
                    d.dismiss();
                }).show();
    }

    private void filterProjects(String query) {
        filteredList.clear();
        filterButton.setText(filter.isEmpty() ? "筛选" : filter + " ×");
        String term = query.trim().toLowerCase(java.util.Locale.ROOT);
        for (ProjectItem item : projectList) {
            if (!filter.isEmpty() && !item.categories().contains(filter)) continue;
            String haystack = item.title + " " + item.type + " " + item.group + " " + String.join(" ",item.tags);
            if (haystack.toLowerCase(java.util.Locale.ROOT).contains(term)) filteredList.add(item);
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
            boolean searching = searchEditText.length() > 0 || !filter.isEmpty();
            View empty = getLayoutInflater().inflate(R.layout.bp_project_empty, cardsContainer, false);
            TextView title = empty.findViewById(R.id.empty_title);
            TextView action = empty.findViewById(R.id.empty_action);
            if (searching) {
                title.setText("没有匹配的项目");
                action.setText("清空搜索和筛选");
                empty.findViewById(R.id.empty_import).setVisibility(View.GONE);
            }
            action.setOnClickListener(v -> {
                if (searching) { filter = ""; searchEditText.setText(""); }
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
        int selected = Math.max(0,java.util.Arrays.asList(sortValues).indexOf(prefs.getString("project_sort_mode","name")));
        order.setText(sortNames[selected]);
        order.setOnClickListener(v -> new SheetBuilder(requireContext()).setTitle("项目排序")
                .setSingleChoiceItems(sortNames,selected,(d,i) -> {
                    prefs.edit().putString("project_sort_mode", sortValues[i]).apply();
                    sortProjectList();
                    filterProjects(searchEditText.getText().toString());
                    d.dismiss();
                }).show());
        return header;
    }

    private View createCardView(ProjectItem item) {
        View row = getLayoutInflater().inflate(R.layout.item_project_card, cardsContainer, false);
        ((TextView) row.findViewById(R.id.tv_title)).setText(item.getTitle());
        TextView description = row.findViewById(R.id.tv_description);
        boolean recent = "opened".equals(preferences().getString("project_sort_mode","name"));
        String detail = recent ? summary(item.type,item.opened) + (item.opened == 0 ? " · 未打开" : "打开")
                : summary(item.type,item.lastModified);
        String categories = item.group + (item.tags.isEmpty() ? "" : "  #" + String.join("  #",item.tags));
        description.setMaxLines(2);
        description.setEllipsize(android.text.TextUtils.TruncateAt.END);
        description.setText(detail + (categories.isEmpty() ? "" : "\n" + categories.trim()));
        ImageView icon = row.findViewById(R.id.project_icon);
        icon.setImageResource("可视化lua项目".equals(item.type) ? R.drawable.bp_network : R.drawable.bp_filecode);
        row.findViewById(R.id.btn_operate).setOnClickListener(v -> showManageDialog(item));
        row.setOnClickListener(v -> open(requireContext(), item.path, item.type));
        row.setOnLongClickListener(v -> { showManageDialog(item); return true; });
        return row;
    }

    static void open(Context context, String path, String type) {
        Class<?> editor = "可视化lua项目".equals(type) ? MainActivity.class :
                "标准cpp项目".equals(type) ? mituran.gglua.tool.cppstudio.CppProjectActivity.class : CodeEditorLua.class;
        context.startActivity(new Intent(context, editor).putExtra("path", path));
        recordOpened(context,new File(path));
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
        long value = Math.max(info.optLong("lastModified"), new File(path, code).lastModified());
        if ("标准cpp项目".equals(type)) {
            value = Math.max(value, new File(path, "cpp_project.json").lastModified());
            File[] src = new File(path, "src").listFiles();
            if (src != null) for (File f : src) value = Math.max(value, f.lastModified());
        }
        return value;
    }

    static void recordOpened(Context context, File project) {
        try {
            context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).edit()
                    .putLong("opened." + ProjectStore.key(project),System.currentTimeMillis()).apply();
        } catch (IOException e) { Log.w("Projects","无法记录最近打开",e); }
    }

    static ProjectItem latest(Context app) {
        return scanProjects(app.getSharedPreferences("AppSettings",Context.MODE_PRIVATE)).stream()
                .max(Comparator.comparingLong((ProjectItem item) -> item.opened)
                        .thenComparingLong(item -> item.lastModified)).orElse(null);
    }

    private static String timestamp(long time) {
        return time <= 0 ? "暂无记录" : android.text.format.DateFormat.format("yyyy-MM-dd HH:mm:ss",time).toString();
    }

    private void details(ProjectItem item) {
        task("统计项目",() -> ProjectInfo.measure(item.dir()),stats -> {
            String body = String.join("  ·  ",item.categories()) +
                    "\n\n源文件    " + stats.sources + " 个    ·    " + stats.lines + " 行"
                    + ("可视化lua项目".equals(item.type) ? "（含积木 JSON）" : "")
                    + "\n总占用    " + android.text.format.Formatter.formatShortFileSize(requireContext(),stats.bytes)
                    + "    ·    " + stats.files + " 个文件（含历史）"
                    + "\n\n创建    " + timestamp(item.created)
                    + "\n修改    " + timestamp(item.lastModified)
                    + "\n打开    " + timestamp(item.opened) + "\n\n" + item.path;
            new SheetBuilder(requireContext()).setTitle(item.title).setMessage(body)
                    .setPositiveButton("完成",null).show();
        });
    }

    private void selectProjects() {
        if (!ensureStorageAccess()) return;
        if (filteredList.isEmpty()) { toast("当前没有可选项目"); return; }
        List<ProjectItem> shown = new ArrayList<>(filteredList);
        String[] names = new String[shown.size()];
        boolean[] checked = new boolean[names.length];
        for (int i=0;i<names.length;i++) names[i] = shown.get(i).title;
        AlertDialog dialog = new SheetBuilder(requireContext()).setTitle("批量管理")
                .setMultiChoiceItems(names,checked,(d,i,value) -> checked[i] = value)
                .setNegativeButton("取消",null).setNeutralButton("全选",null)
                .setPositiveButton("下一步",null).show();
        Button proceed = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        proceed.setOnClickListener(v -> {
            List<ProjectItem> chosen = new ArrayList<>();
            for (int i=0;i<checked.length;i++) if (checked[i]) chosen.add(shown.get(i));
            if (chosen.isEmpty()) { toast("请先选择项目"); return; }
            dialog.dismiss();
            String title = "已选 " + chosen.size() + " 个项目";
            new SheetBuilder(requireContext()).icons(R.drawable.bp_copy, R.drawable.bp_network,
                    R.drawable.bp_archive, R.drawable.bp_trash2).setTitle(title)
                    .setItems(new String[]{"复制项目","设置分组","完整备份","移入回收站"},(d,i) -> {
                        if (i == 0) bulk(chosen,"复制项目", p -> ProjectInfo.copy(store,p.dir()));
                        if (i == 1) classify(chosen);
                        if (i == 2) bulk(chosen,"备份至 GGtool/export",
                                p -> ProjectArchive.pack(p.dir(),store.exports,ProjectArchive.Mode.BACKUP));
                        if (i == 3) new SheetBuilder(requireContext()).destructive().setTitle(title)
                                .setMessage("移入回收站后，可从项目工具中恢复。")
                                .setNegativeButton("取消",null)
                                .setPositiveButton("移入回收站",(c,k) -> bulk(chosen,"移入回收站",
                                        p -> store.recycle(p.dir()))).show();
                    }).show();
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            boolean all = true;
            for (boolean b : checked) all &= b;
            for (int i=0;i<checked.length;i++) {
                checked[i] = !all;
                dialog.getListView().setItemChecked(i,!all);
            }
            ((Button)v).setText(all ? "全选" : "全不选");
        });
    }

    interface ProjectAction { void run(ProjectItem item) throws Exception; }

    private void bulk(List<ProjectItem> selection, String title, ProjectAction operation) {
        task(title,() -> {
            List<String> errors = new ArrayList<>();
            for (ProjectItem item : selection) {
                try { operation.run(item); }
                catch (Exception failure) { errors.add(item.title + " · " + failure.getMessage()); }
            }
            return errors;
        },errors -> {
            for (ProjectItem item : selection) if (!item.dir().exists()) item.pinned = false;
            savePinnedPaths();
            refresh();
            String status = title + "，完成 " + (selection.size()-errors.size()) + "/" + selection.size();
            if (errors.isEmpty()) toast(status);
            else new SheetBuilder(requireContext()).setTitle(status).setMessage(String.join("\n",errors))
                    .setPositiveButton("知道了",null).show();
        });
    }

    private EditText field(LinearLayout form, String hint, String value) {
        EditText input = new EditText(requireContext());
        input.setSingleLine();
        input.setHint(hint);
        input.setText(value);
        input.setTextSize(16);
        input.setMinHeight(SheetBuilder.px(requireContext(),52));
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(120)});
        form.addView(input,new LinearLayout.LayoutParams(-1,-2));
        return input;
    }

    private void classify(List<ProjectItem> selection) {
        LinearLayout form = new LinearLayout(requireContext());
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = SheetBuilder.px(requireContext(),20);
        form.setPadding(pad,0,pad,pad);
        ProjectItem item = selection.get(0);
        boolean single = selection.size()==1;
        EditText group = field(form,"分组，留空移出分组",single ? item.group : "");
        EditText tags = single ? field(form,"多个标签用空格或逗号分隔",String.join(" ",item.tags)) : null;
        new SheetBuilder(requireContext()).setTitle(single ? "分组和标签" : "为所选项目设置分组")
                .setView(form).setNegativeButton("取消",null)
                .setPositiveButton("保存",(d,i) -> {
                    String name = group.getText().toString();
                    String labels = single ? tags.getText().toString() : null;
                    bulk(selection,"更新分组", p -> ProjectInfo.classify(p.dir(),name,labels));
                }).show();
    }

    private void versions(ProjectItem item) {
        task("读取项目历史", () -> ProjectVersions.list(item.dir()), entries -> {
            String[] labels = new String[entries.size()+1];
            labels[0] = "保存当前项目快照";
            for (int i=0;i<entries.size();i++)
                labels[i+1] = timestamp(Long.parseLong(entries.get(i).getName()));
            new SheetBuilder(requireContext()).setTitle("项目历史 · " + item.title)
                    .setItems(labels,(d,i) -> {
                        if (i == 0) task("保存快照", () -> ProjectVersions.snapshot(item.dir()), saved -> versions(item));
                        else compareVersion(item,entries.get(i-1),labels[i]);
                    }).show();
        });
    }

    private void compareVersion(ProjectItem item, File version, String label) {
        task("比较文件",() -> ProjectVersions.compare(item.dir(),version), diff ->
            new SheetBuilder(requireContext()).setTitle(label).setMessage(diff)
                    .setNegativeButton("关闭",null)
                    .setNeutralButton("删除此版本",(d,i) -> new SheetBuilder(requireContext()).destructive()
                            .setTitle("删除这份快照").setMessage(label + "\n当前项目保持不变。")
                            .setNegativeButton("取消",null).setPositiveButton("删除",(a,b) ->
                                    task("删除快照",() -> {
                                        ProjectVersions.delete(item.dir(),version);
                                        return "已删除快照";
                                    },this::toast)).show())
                    .setPositiveButton("恢复此版本",(d,i) -> new SheetBuilder(requireContext())
                            .setTitle("恢复整个项目").setMessage("将先保存当前项目快照，再替换源码、模块和附件。现有历史会保留。")
                            .setNegativeButton("取消",null)
                            .setPositiveButton("保存并恢复",(a,b) -> task("恢复版本",() -> {
                                if (!item.type.equals(ProjectInfo.read(version).getString("type")))
                                    throw new IOException("版本类型不匹配");
                                if ("标准lua项目".equals(item.type) && !new File(version,"code.lua").isFile())
                                    throw new IOException("快照缺少入口");
                                ProjectVersions.restore(store,item.dir(),version);
                                return "已恢复 " + label;
                            },status -> { refresh(); toast(status); })).show()).show());
    }

    private void showManageDialog(ProjectItem item) {
        android.app.Dialog bottomSheetDialog = new android.app.Dialog(requireContext(), R.style.BlueprintDialog);
        bottomSheetDialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        View bottomSheetView = LayoutInflater.from(getContext())
                .inflate(R.layout.dialog_project_manage, null);

        LinearLayout renameOption = bottomSheetView.findViewById(R.id.option_rename);
        LinearLayout shareOption = bottomSheetView.findViewById(R.id.option_share);
        LinearLayout exportOption = bottomSheetView.findViewById(R.id.option_export);
        LinearLayout pinOption = bottomSheetView.findViewById(R.id.option_pin);
        TextView tvPinText = bottomSheetView.findViewById(R.id.tv_pin_text);
        ImageView ivPinIcon = bottomSheetView.findViewById(R.id.iv_pin_icon);
        LinearLayout deleteOption = bottomSheetView.findViewById(R.id.option_delete);
        TextView projectTitle = bottomSheetView.findViewById(R.id.dialog_project_title);

        bottomSheetView.findViewById(R.id.option_history).setOnClickListener(v -> {
            bottomSheetDialog.dismiss();
            versions(item);
        });
        bottomSheetView.findViewById(R.id.option_details).setOnClickListener(v -> {
            bottomSheetDialog.dismiss();
            details(item);
        });
        bottomSheetView.findViewById(R.id.option_classify).setOnClickListener(v -> {
            bottomSheetDialog.dismiss();
            classify(Collections.singletonList(item));
        });
        bottomSheetView.findViewById(R.id.option_copy).setOnClickListener(v -> {
            bottomSheetDialog.dismiss();
            bulk(Collections.singletonList(item),"复制项目", p -> ProjectInfo.copy(store,p.dir()));
        });
        projectTitle.setText(item.getTitle());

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
        SharedPreferences recent = preferences();
        SharedPreferences positions = requireContext().getSharedPreferences("lua_positions",0);
        new SheetBuilder(requireContext()).destructive().setTitle("永久删除项目")
                .setMessage("“" + item.getName() + "”的代码和所有版本将彻底删除，无法撤销。")
                .setNegativeButton("取消",null)
                .setPositiveButton("永久删除",(d,i) -> task("永久删除", () -> {
                    String key = ProjectStore.key(item);
                    store.purge(item);
                    recent.edit().remove("opened." + key).apply();
                    SharedPreferences.Editor edit = positions.edit();
                    for (String id : positions.getAll().keySet())
                        if (id.startsWith(key + ".") || id.startsWith(key + "-")) edit.remove(id);
                    edit.apply();
                    File[] drafts = new File(privateRoot,"lua-drafts").listFiles((dir,name) ->
                            name.equals(key + ".lua") || (name.startsWith(key + "-") && name.endsWith(".lua")));
                    if (drafts != null) for (File draft : drafts) java.nio.file.Files.deleteIfExists(draft.toPath());
                    return "已永久删除";
                },this::toast)).show();
    }

    // 内部类：项目数据模型
    static class ProjectItem {
        void openIn(Context context) { open(context, path, type); }
        String subtitle() { return opened == 0 ? summary(type,lastModified) : summary(type,opened) + "打开"; }

        private String title;
        private String description;

        private String type;

        private String path;

        private long lastModified;
        private boolean pinned;
        long opened, created;
        String group = "";
        List<String> tags = Collections.emptyList();

        List<String> categories() {
            List<String> entries = new ArrayList<>();
            entries.add("类型 · " + summary(type,0));
            entries.add(group.isEmpty() ? "未分组" : "分组 · " + group);
            for (String tag : tags) entries.add("标签 · " + tag);
            return entries;
        }
        File dir() { return new File(path); }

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
