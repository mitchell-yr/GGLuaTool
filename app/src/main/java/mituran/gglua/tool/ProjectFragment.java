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

    private static final long MAX_PROJECT_ARCHIVE_BYTES = 256L * 1024 * 1024;
    private static final long MAX_PROJECT_UNPACKED_BYTES = 1024L * 1024 * 1024;
    private static final int MAX_PROJECT_ARCHIVE_ENTRIES = 10000;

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
        String[] options = {"新建项目", "导入项目", "插件管理", "模板管理"};


        AlertDialog.Builder builder = new SheetBuilder(requireContext()).icons(R.drawable.bp_plus, R.drawable.bp_fileinput, R.drawable.bp_puzzle, R.drawable.bp_filecode);
        builder.setTitle("项目工具")
                .setItems(options, (dialog, which) -> projectAction(which))
                .show();
    }

    private void projectAction(int which) {
        switch (which) {
            case 0:
                // 新建项目
                // 显示创建项目对话框

                ProjectTypeDialog.showProjectNameDialog(getContext(), new ProjectTypeDialog.OnProjectCreatedListener() {
                    @Override
                    public void onProjectCreated(String projectName, ProjectTypeDialog.ProjectType type) {
//                                        Toast.makeText(getContext(),
//                                                "创建项目：" + projectName + "\n类型：" + type.getDisplayName(),
//                                                Toast.LENGTH_SHORT).show();
                        // TODO:在这里处理项目创建逻辑
                        File baseDir = new File(Environment.getExternalStorageDirectory(),"/GGtool/project/"+projectName);
                        File targetDir1 = new File(Environment.getExternalStorageDirectory(), "/GGtool/project/"+projectName+"/project_info.json");
                        File targetDir2 = new File(Environment.getExternalStorageDirectory(), "/GGtool/project/"+projectName+"/code.lua");
                        boolean createdDirectory = false;
                        try {
                            if (baseDir.exists()) throw new IOException("同名项目已存在");
                            if (!baseDir.mkdirs()) {
                                throw new IOException("无法创建项目目录");
                            }
                            createdDirectory = true;
                            JSONObject tempJson = new JSONObject();
                            tempJson.put("version","");
                            tempJson.put("type",type.getDisplayName());
                            tempJson.put("lastModified", System.currentTimeMillis());
                            mituran.gglua.tool.storage.SafeFileWriter.writeAtomic(targetDir1,
                                    tempJson.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                            mituran.gglua.tool.storage.SafeFileWriter.writeAtomic(targetDir2,
                                    new byte[0]);
                            addProject(projectName,"项目类型：" + type.getDisplayName(),Environment.getExternalStorageDirectory().getAbsolutePath()+"/GGtool/project/"+projectName,type.getDisplayName(), System.currentTimeMillis());
                        } catch (JSONException e) {
                            if (createdDirectory) deleteFolderRecursively(baseDir);
                            e.printStackTrace();
                        } catch (IOException e) {
                            if (createdDirectory) deleteFolderRecursively(baseDir);
                            e.printStackTrace();
                            Toast.makeText(getContext(), "创建异常: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }

                        //Toast.makeText(getContext(),projectName+"项目类型：" + type.getDisplayName()+baseDir.getPath()+type.getDisplayName(),Toast.LENGTH_SHORT).show();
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

    //导入项目
    @SuppressWarnings("deprecation")
    private void importProject() {
        // 启动文件选择器选择zip文件
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("application/zip");
        intent.addCategory(Intent.CATEGORY_OPENABLE);

        try {
            // noinspection deprecation
            startActivityForResult(Intent.createChooser(intent, "选择项目zip文件"), REQUEST_CODE_IMPORT_PROJECT);
        } catch (android.content.ActivityNotFoundException ex) {
            Toast.makeText(getContext(), "请安装文件管理器", Toast.LENGTH_SHORT).show();
        }
    }

    // 添加常量定义
    private static final int REQUEST_CODE_IMPORT_PROJECT = 1001;

    @SuppressWarnings("deprecation")
    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_CODE_IMPORT_PROJECT && resultCode == android.app.Activity.RESULT_OK) {
            if (data != null && data.getData() != null) {
                android.net.Uri uri = data.getData();
                importProjectFromZip(uri);
            }
        }
    }

    /**
     * 从zip文件导入项目
     * @param uri zip文件的URI
     */
    private void importProjectFromZip(android.net.Uri uri) {
        File tempZipFile = new File(requireContext().getCacheDir(),
                "temp_import_" + java.util.UUID.randomUUID() + ".zip");
        File tempExtractDir = new File(requireContext().getCacheDir(),
                "temp_extract_" + java.util.UUID.randomUUID());
        try {
            try (java.io.InputStream inputStream = requireContext().getContentResolver().openInputStream(uri)) {
                if (inputStream == null) throw new IOException("无法读取文件");
                SafeFileWriter.writeAtomic(tempZipFile, inputStream, MAX_PROJECT_ARCHIVE_BYTES);
            }

            // 解压到临时目录
            if (!tempExtractDir.mkdirs() && !tempExtractDir.isDirectory()) {
                throw new IOException("无法创建导入暂存目录");
            }

            // 解压zip文件
            unzipFile(tempZipFile, tempExtractDir);

            // 获取解压后的项目文件夹（应该只有一个根文件夹）
            File[] extractedFiles = tempExtractDir.listFiles();
            if (extractedFiles == null || extractedFiles.length == 0) {
                throw new IOException("zip文件为空");
            }

            if (extractedFiles.length != 1 || !extractedFiles[0].isDirectory()) {
                throw new IOException("zip文件格式不正确");
            }
            File projectFolder = extractedFiles[0];

            // 验证是否是有效的项目（检查project_info.json是否存在）
            File projectInfoFile = new File(projectFolder, "project_info.json");
            if (!projectInfoFile.isFile()) {
                throw new IOException("不是有效的项目文件");
            }

            // 读取项目信息
            String projectName = projectFolder.getName();
            String jsonContent = readJsonFile(projectInfoFile);
            String projectType = "未知类型";

            if (jsonContent != null) {
                try {
                    JSONObject projectInfo = new JSONObject(jsonContent);
                    projectType = projectInfo.optString("type", "未知类型");
                } catch (JSONException e) {
                    Log.e("ProjectFragment", "解析项目信息失败", e);
                }
            }

            // 检查项目名是否已存在
            String finalProjectName = projectName;
            int suffix = 1;
            while (isProjectNameExists(finalProjectName)) {
                finalProjectName = projectName + "_" + suffix;
                suffix++;
            }

            String name = finalProjectName;
            String archiveName = projectName + ".zip";
            try (android.database.Cursor cursor = requireContext().getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) archiveName = cursor.getString(0);
            } catch (RuntimeException ignored) {
                // Some file providers do not supply a display name.
            }
            String type = projectType;
            File target = new File(Environment.getExternalStorageDirectory(), "GGtool/project/" + name);
            File stagingTarget = new File(target.getParentFile(),
                    ".import_" + name + "_" + java.util.UUID.randomUUID());
            View summary = getLayoutInflater().inflate(R.layout.bp_import_project, null);
            ((TextView) summary.findViewById(R.id.import_file)).setText(archiveName);
            ((TextView) summary.findViewById(R.id.import_size)).setText("ZIP  ·  " +
                    android.text.format.Formatter.formatShortFileSize(requireContext(), tempZipFile.length()));
            ((TextView) summary.findViewById(R.id.import_type)).setText(type);
            ((TextView) summary.findViewById(R.id.import_folder)).setText("GGtool/project/" + name);
            if (tempZipFile.exists() && !tempZipFile.delete()) {
                Log.w("ProjectFragment", "无法删除项目导入临时压缩包");
            }
            new SheetBuilder(requireContext())
                    .setTitle("导入项目")
                    .setView(summary)
                    .setNegativeButton("重新选择", (d, which) -> importProject())
                    .setPositiveButton("导入项目", (d, which) -> {
                        if (!isAdded()) return;
                        try {
                            File parent = target.getParentFile();
                            if (target.exists()) throw new IOException("同名项目已存在");
                            if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
                                throw new IOException("无法创建项目目录");
                            }
                            if (!stagingTarget.mkdirs()) throw new IOException("无法创建导入暂存目录");
                            copyDirectory(projectFolder, stagingTarget);
                            java.nio.file.Files.move(stagingTarget.toPath(), target.toPath(),
                                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                            addProject(name, "项目类型：" + type, target.getAbsolutePath(), type, System.currentTimeMillis());
                            Toast.makeText(requireContext(), "已导入 " + name, Toast.LENGTH_SHORT).show();
                        } catch (IOException e) {
                            deleteFolderRecursively(stagingTarget);
                            Toast.makeText(requireContext(), "导入失败 " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    })
                    .setOnDismissListener(d -> {
                        deleteFolderRecursively(tempExtractDir);
                        if (tempZipFile.exists()) tempZipFile.delete();
                    })
                    .show();

        } catch (Exception e) {
            deleteFolderRecursively(tempExtractDir);
            if (tempZipFile.exists()) tempZipFile.delete();
            Log.e("ProjectFragment", "导入项目失败", e);
            Toast.makeText(getContext(), "导入失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 解压zip文件
     * @param zipFile zip文件
     * @param destDir 目标目录
     */
    private void unzipFile(File zipFile, File destDir) throws IOException {
        int entryCount = 0;
        long unpackedBytes = 0;
        String destinationRoot = destDir.getCanonicalPath() + File.separator;
        Set<String> seenEntries = new HashSet<>();
        try (java.util.zip.ZipInputStream zis =
                     new java.util.zip.ZipInputStream(new FileInputStream(zipFile))) {
            java.util.zip.ZipEntry zipEntry;
            byte[] buffer = new byte[16 * 1024];
            while ((zipEntry = zis.getNextEntry()) != null) {
                if (++entryCount > MAX_PROJECT_ARCHIVE_ENTRIES) {
                    throw new IOException("项目文件数量超过限制");
                }
                String entryName = zipEntry.getName();
                if (entryName == null || entryName.isEmpty() || entryName.length() > 4096
                        || entryName.indexOf('\\') >= 0 || entryName.indexOf('\0') >= 0) {
                    throw new IOException("压缩包包含无效路径");
                }
                File newFile = new File(destDir, entryName);
                String canonicalPath = newFile.getCanonicalPath();
                if (!canonicalPath.startsWith(destinationRoot)) {
                    throw new IOException("无效的压缩包路径");
                }
                if (!seenEntries.add(canonicalPath)) {
                    throw new IOException("压缩包包含重复路径");
                }

                if (zipEntry.isDirectory()) {
                    if (!newFile.exists() && !newFile.mkdirs()) {
                        throw new IOException("无法创建项目目录");
                    }
                } else {
                    File parent = newFile.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
                        throw new IOException("无法创建项目文件目录");
                    }
                    try (FileOutputStream fos = new FileOutputStream(newFile)) {
                        int length;
                        while ((length = zis.read(buffer)) != -1) {
                            if (unpackedBytes > MAX_PROJECT_UNPACKED_BYTES - length) {
                                throw new IOException("项目解压后超过允许大小");
                            }
                            fos.write(buffer, 0, length);
                            unpackedBytes += length;
                        }
                        fos.flush();
                        fos.getFD().sync();
                    }
                }
                zis.closeEntry();
            }
        }
    }

    /**
     * 复制目录
     * @param sourceDir 源目录
     * @param destDir 目标目录
     */
    private void copyDirectory(File sourceDir, File destDir) throws IOException {
        if (!sourceDir.isDirectory()) {
            throw new IOException("项目暂存目录不可用");
        }
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw new IOException("无法创建导入暂存目录");
        }

        File[] files = sourceDir.listFiles();
        if (files == null) throw new IOException("无法读取项目暂存目录");
        for (File file : files) {
            File destFile = new File(destDir, file.getName());
            if (file.isDirectory()) {
                copyDirectory(file, destFile);
            } else {
                copyFile(file, destFile);
            }
        }
    }

    /**
     * 复制文件
     * @param sourceFile 源文件
     * @param destFile 目标文件
     */
    private void copyFile(File sourceFile, File destFile) throws IOException {
        try (FileInputStream fis = new FileInputStream(sourceFile);
             FileOutputStream fos = new FileOutputStream(destFile)) {
            byte[] buffer = new byte[16 * 1024];
            int length;
            while ((length = fis.read(buffer)) != -1) {
                fos.write(buffer, 0, length);
            }
            fos.flush();
            fos.getFD().sync();
        }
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
                    if (subDir.isDirectory()) {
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
                            File renamed = new File(folder.getParentFile(), newName);
                            if (newName.equals(item.getTitle())) return;
                            if (newName.contains("/") || newName.contains("\\") || newName.equals(".")
                                    || newName.equals("..") || renamed.exists() || !folder.renameTo(renamed)) {
                                Toast.makeText(requireContext(), "无法重命名，请检查名称和目录权限", Toast.LENGTH_LONG).show();
                                return;
                            }
                            item.path = renamed.getAbsolutePath();
                            item.setTitle(newName);
                            savePinnedPaths();
                            displayCards();
                            Toast.makeText(getContext(), "项目已重命名", Toast.LENGTH_SHORT).show();
                        }
                    } else {
                        Toast.makeText(getContext(), "项目名称不能为空", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void shareProject(ProjectItem item) {
        exportProject(item, true);
    }

    private void exportProject(ProjectItem item) {
        exportProject(item, false);
    }

    private void exportProject(ProjectItem item, boolean share) {
        try {
            // 创建导出目录
            File exportDir = new File(Environment.getExternalStorageDirectory(), "GGtool/export");
            if (!exportDir.exists() && !exportDir.mkdirs() && !exportDir.isDirectory()) {
                throw new IOException("无法创建导出目录");
            }

            // 设置导出文件路径
            String timestamp = String.valueOf(System.currentTimeMillis());
            File zipFile = new File(exportDir, item.getTitle() + "_" + timestamp + ".zip");
            int suffix = 1;
            while (zipFile.exists()) {
                zipFile = new File(exportDir, item.getTitle() + "_" + timestamp + "_" + suffix++ + ".zip");
            }

            // 获取项目目录
            File projectDir = new File(item.getPath());
            if (!projectDir.exists() || !projectDir.isDirectory()) {
                Toast.makeText(getContext(), "项目目录不存在", Toast.LENGTH_SHORT).show();
                return;
            }

            // 创建zip文件
            boolean success = zipDirectory(projectDir, zipFile);

            if (success) {
                Toast.makeText(getContext(), "导出成功: " + zipFile.getAbsolutePath(), Toast.LENGTH_LONG).show();

                // 可选：分享导出的文件
                if (share) shareExportedFile(zipFile);
            } else {
                Toast.makeText(getContext(), "导出失败", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Log.e("ProjectFragment", "导出项目失败", e);
            Toast.makeText(getContext(), "导出异常: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 将目录压缩成zip文件
     * @param sourceDir 源目录
     * @param zipFile 目标zip文件
     * @return 是否成功
     */
    private boolean zipDirectory(File sourceDir, File zipFile) {
        File tempZip = new File(zipFile.getParentFile(), "." + zipFile.getName() + "."
                + java.util.UUID.randomUUID() + ".pending");
        try {
            if (!sourceDir.isDirectory()) throw new IOException("项目目录不存在");
            try (FileOutputStream output = new FileOutputStream(tempZip);
                 java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(output)) {
                zipDirectoryHelper(sourceDir, sourceDir.getName(), zos);
                zos.finish();
                zos.flush();
                output.getFD().sync();
            }
            java.nio.file.Files.move(tempZip.toPath(), zipFile.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException e) {
            Log.e("ProjectFragment", "压缩文件失败", e);
            return false;
        } finally {
            if (tempZip.exists()) tempZip.delete();
        }
    }

    /**
     * 递归压缩目录辅助方法
     * @param fileToZip 要压缩的文件或目录
     * @param fileName 文件名
     * @param zos zip输出流
     */
    private void zipDirectoryHelper(File fileToZip, String fileName, java.util.zip.ZipOutputStream zos) throws IOException {
        if (fileToZip.isHidden()) {
            return;
        }

        if (fileToZip.isDirectory()) {
            if (fileName.endsWith("/")) {
                zos.putNextEntry(new java.util.zip.ZipEntry(fileName));
            } else {
                zos.putNextEntry(new java.util.zip.ZipEntry(fileName + "/"));
            }
            zos.closeEntry();

            File[] children = fileToZip.listFiles();
            if (children == null) throw new IOException("无法读取项目目录: " + fileToZip.getName());
            for (File childFile : children) {
                zipDirectoryHelper(childFile, fileName + "/" + childFile.getName(), zos);
            }
        } else {
            FileInputStream fis = new FileInputStream(fileToZip);
            java.util.zip.ZipEntry zipEntry = new java.util.zip.ZipEntry(fileName);
            zos.putNextEntry(zipEntry);

            byte[] bytes = new byte[1024];
            int length;
            while ((length = fis.read(bytes)) >= 0) {
                zos.write(bytes, 0, length);
            }
            fis.close();
        }
    }

    /**
     * 分享导出的文件
     * @param file 要分享的文件
     */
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
        new SheetBuilder(getContext()).destructive()
                .setTitle("删除“" + item.getTitle() + "”？")
                .setMessage("项目文件夹中的代码和备份将一起删除。此操作无法撤销。")
                .setNeutralButton("先导出一份副本", (d, which) -> exportProject(item))
                .setPositiveButton("删除项目", (dialog, which) -> {
                    boolean result = deleteFolderRecursively(new File(item.getPath()));
                    if (result) {
                        Toast.makeText(getContext(), "删除成功", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(getContext(), "删除失败", Toast.LENGTH_SHORT).show();
                    }
                    if (result) deleteProject(item);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 递归删除文件夹及其内容
     * folder:要删除的文件夹
     * return删除是否成功
     */
    private boolean deleteFolderRecursively(File folder) {
        if (folder == null || !folder.exists()) {
            return false;
        }

        if (folder.isDirectory()) {
            File[] files = folder.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isDirectory()) {
                        // 递归删除子文件夹
                        deleteFolderRecursively(file);
                    } else {
                        // 删除文件
                        file.delete();
                    }
                }
            }
        }
        // 删除空文件夹或文件
        return folder.delete();
    }

    private void deleteProject(ProjectItem item) {
        projectList.remove(item);
        filteredList.remove(item);
        savePinnedPaths(); // 清理已删除项目的置顶记录
        displayCards();
        //Toast.makeText(getContext(), "项目已删除", Toast.LENGTH_SHORT).show();
    }

    // 添加新项目的方法
    public void addProject(String title, String description,String path,String type, long lastModified) {
        ProjectItem newItem = new ProjectItem(title, description,path,type, lastModified);
        projectList.add(newItem);
        filteredList.add(newItem);
        sortProjectList();
        filterProjects(""); // 刷新显示
    }

    // 移除项目的方法
    public void removeProject(int position) {
        if (position >= 0 && position < filteredList.size()) {
            ProjectItem item = filteredList.get(position);
            projectList.remove(item);
            filteredList.remove(position);
            displayCards();
        }
    }

    //检查必要目录是否存在
    //获取系统自带状态栏高度
    public static int getStatusBarHeight(Context context) {
        int result = 0;
        int resourceId = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resourceId > 0) {
            result = context.getResources().getDimensionPixelSize(resourceId);
        }
        return result;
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
