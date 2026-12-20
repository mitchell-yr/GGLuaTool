package mituran.gglua.tool.apktools;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;

import com.apk.axml.aXMLDecoder;
import com.apk.axml.serializableItems.XMLEntry;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.textfield.TextInputEditText;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import mituran.gglua.tool.R;
import mituran.gglua.tool.SheetBuilder;

/** Owns source APK selection and the supporting icon, script, and manifest state. */
final class ModifierSourceController {

    private final Activity activity;
    private final ActivityResultLauncher<Intent> apkPicker;
    private final ActivityResultLauncher<Intent> iconPicker;
    private final ActivityResultLauncher<Intent> scriptPicker;

    private final ImageView appIcon;
    private final TextInputEditText appName;
    private final TextInputEditText packageName;
    private final TextInputEditText versionName;
    private final MaterialCheckBox deleteEntryCheckBox;
    private final RadioGroup entryTypeGroup;
    private final RadioButton keepHardwareEntry;
    private final RadioButton keepSoftwareEntry;
    private final TextView apkLabel;
    private final TextView scriptButton;

    private String apkPath;
    private String iconPath;
    private String scriptPath;
    private boolean hasMultipleLauncherEntries;
    private String hardwareLauncherActivityName;
    private String softwareLauncherActivityName;

    ModifierSourceController(Activity activity,
                             ActivityResultLauncher<Intent> apkPicker,
                             ActivityResultLauncher<Intent> iconPicker,
                             ActivityResultLauncher<Intent> scriptPicker) {
        this.activity = activity;
        this.apkPicker = apkPicker;
        this.iconPicker = iconPicker;
        this.scriptPicker = scriptPicker;
        this.appIcon = activity.findViewById(R.id.img_app_icon);
        this.appName = activity.findViewById(R.id.et_app_name);
        this.packageName = activity.findViewById(R.id.et_package_name);
        this.versionName = activity.findViewById(R.id.et_version_name);
        this.deleteEntryCheckBox = activity.findViewById(R.id.cb_delete_entry);
        this.entryTypeGroup = activity.findViewById(R.id.rg_entry_type);
        this.keepHardwareEntry = activity.findViewById(R.id.rb_hw_accel);
        this.keepSoftwareEntry = activity.findViewById(R.id.rb_sw_accel);
        this.apkLabel = activity.findViewById(R.id.apk_label);
        this.scriptButton = activity.findViewById(R.id.btn_select_script);
    }

    String getApkPath() {
        return apkPath;
    }

    String getIconPath() {
        return iconPath;
    }

    String getScriptPath() {
        return scriptPath;
    }

    String getHardwareLauncherActivityName() {
        return hardwareLauncherActivityName;
    }

    String getSoftwareLauncherActivityName() {
        return softwareLauncherActivityName;
    }

    void showSourceSelectionDialog() {
        String[] options = {"选择已安装应用", "选择本地APK文件"};
        new SheetBuilder(activity)
                .icons(R.drawable.bp_box, R.drawable.bp_folderopen)
                .setTitle("安装包来源")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) selectInstalledApp();
                    else if (which == 1) selectLocalApk();
                })
                .setCancelable(false)
                .setNegativeButton("取消", (dialog, which) -> {
                    if (apkPath == null) activity.finish();
                })
                .show();
    }

    private void selectInstalledApp() {
        PackageManager packageManager = activity.getPackageManager();
        List<PackageInfo> packages = packageManager.getInstalledPackages(0);
        if (packages == null || packages.isEmpty()) {
            Toast.makeText(activity, "未找到已安装应用", Toast.LENGTH_SHORT).show();
            showSourceSelectionDialog();
            return;
        }

        Collections.sort(packages, (left, right) -> {
            String leftName = left.applicationInfo.loadLabel(packageManager).toString();
            String rightName = right.applicationInfo.loadLabel(packageManager).toString();
            return leftName.compareToIgnoreCase(rightName);
        });

        View dialogView = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_installed_app_picker, null);
        EditText searchField = dialogView.findViewById(R.id.et_search);
        ListView appsList = dialogView.findViewById(R.id.lv_apps);
        InstalledAppAdapter adapter = new InstalledAppAdapter(packages, packageManager);
        appsList.setAdapter(adapter);

        Dialog dialog = new Dialog(activity, R.style.BlueprintDialog);
        dialog.setContentView(dialogView);
        ((TextView) dialogView.findViewById(R.id.tv_installed_count))
                .setText(packages.size() + " 个应用");
        dialog.setCancelable(true);
        dialog.setOnCancelListener(ignored -> showSourceSelectionDialog());
        dialogView.findViewById(R.id.picker_back).setOnClickListener(v -> dialog.cancel());
        appsList.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            onInstalledAppSelected(adapter.getItem(position).packageName);
        });
        searchField.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.filter(s.toString().trim());
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {}
        });
        dialog.show();
        SheetBuilder.position(dialog, true);
    }

    void onInstalledAppSelected(String packageName) {
        try {
            PackageInfo packageInfo = activity.getPackageManager().getPackageInfo(packageName, 0);
            apkPath = packageInfo.applicationInfo.sourceDir;
            apkLabel.setText(packageInfo.packageName);
            loadApkInfoToForm(packageInfo);
            Toast.makeText(activity, "已选择: " + packageName, Toast.LENGTH_SHORT).show();
        } catch (PackageManager.NameNotFoundException e) {
            Toast.makeText(activity, "无法获取应用信息", Toast.LENGTH_SHORT).show();
            e.printStackTrace();
        }
    }

    private void selectLocalApk() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("application/vnd.android.package-archive");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            apkPicker.launch(Intent.createChooser(intent, "选择APK文件"));
        } catch (Exception e) {
            Toast.makeText(activity, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
            e.printStackTrace();
        }
    }

    void handleApkSelected(Uri uri) {
        try {
            File cacheDir = new File(activity.getCacheDir(), "apk_temp");
            if (!cacheDir.exists()) cacheDir.mkdirs();
            File destination = new File(cacheDir, "temp_" + System.currentTimeMillis() + ".apk");
            copyUriToFile(uri, destination);
            apkPath = destination.getAbsolutePath();
            parseAndLoadApkInfo(apkPath);
            Toast.makeText(activity, "APK已加载", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(activity, "无法读取APK文件: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            e.printStackTrace();
            showSourceSelectionDialog();
        }
    }

    private void parseAndLoadApkInfo(String path) {
        try {
            PackageInfo packageInfo = activity.getPackageManager().getPackageArchiveInfo(path, 0);
            if (packageInfo == null) {
                Toast.makeText(activity, "无法解析APK信息", Toast.LENGTH_SHORT).show();
                return;
            }
            packageInfo.applicationInfo.sourceDir = path;
            packageInfo.applicationInfo.publicSourceDir = path;
            loadApkInfoToForm(packageInfo);
        } catch (Exception e) {
            Toast.makeText(activity, "解析APK失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            e.printStackTrace();
        }
    }

    private void loadApkInfoToForm(PackageInfo packageInfo) {
        PackageManager packageManager = activity.getPackageManager();
        try {
            Drawable icon = packageInfo.applicationInfo.loadIcon(packageManager);
            appIcon.setImageDrawable(icon);
            CharSequence label = packageInfo.applicationInfo.loadLabel(packageManager);
            apkLabel.setText(label);
            appName.setText(label);
            packageName.setText(packageInfo.packageName);
            versionName.setText(packageInfo.versionName);
        } catch (Exception e) {
            e.printStackTrace();
        }
        if (apkPath != null) analyzeManifest(apkPath);
    }

    private void analyzeManifest(String path) {
        hasMultipleLauncherEntries = false;
        hardwareLauncherActivityName = null;
        softwareLauncherActivityName = null;
        try (ZipFile zipFile = new ZipFile(path)) {
            ZipEntry manifest = zipFile.getEntry("AndroidManifest.xml");
            if (manifest == null) {
                updateEntryDeleteUi(false, false, false);
                return;
            }

            byte[] manifestBytes;
            try (InputStream input = zipFile.getInputStream(manifest);
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) > 0) output.write(buffer, 0, count);
                manifestBytes = output.toByteArray();
            }

            aXMLDecoder decoder = new aXMLDecoder(new ByteArrayInputStream(manifestBytes));
            List<XMLEntry> entries = decoder.decode();
            ManifestModifier.LauncherEntryInfo info =
                    new ManifestModifier(entries).analyzeLauncherEntries();
            ManifestModifier.LauncherActivity hardware = info.getHwEntry();
            ManifestModifier.LauncherActivity software = info.getSwEntry();
            boolean hasHardware = hardware != null;
            boolean hasSoftware = software != null;
            hasMultipleLauncherEntries = info.hasMultipleEntries;
            hardwareLauncherActivityName = hasHardware ? hardware.activityName : null;
            softwareLauncherActivityName = hasSoftware ? software.activityName : null;
            updateEntryDeleteUi(info.hasMultipleEntries, hasHardware, hasSoftware);
        } catch (Exception e) {
            updateEntryDeleteUi(false, false, false);
            e.printStackTrace();
        }
    }

    private void updateEntryDeleteUi(boolean hasMultiple, boolean hasHardware, boolean hasSoftware) {
        if (!hasMultiple) {
            deleteEntryCheckBox.setEnabled(false);
            deleteEntryCheckBox.setChecked(false);
            entryTypeGroup.setVisibility(View.GONE);
            return;
        }

        deleteEntryCheckBox.setEnabled(true);
        keepHardwareEntry.setEnabled(hasHardware);
        keepSoftwareEntry.setEnabled(hasSoftware);
        if (hasHardware && !hasSoftware) {
            keepHardwareEntry.setChecked(true);
        } else if (!hasHardware && hasSoftware) {
            keepSoftwareEntry.setChecked(true);
        } else {
            keepHardwareEntry.setChecked(true);
        }
        entryTypeGroup.setVisibility(hasHardware && hasSoftware && deleteEntryCheckBox.isChecked()
                ? View.VISIBLE : View.GONE);
    }

    void updateEntrySelectionVisibility(boolean checked) {
        boolean canChooseEntry = hasMultipleLauncherEntries &&
                hardwareLauncherActivityName != null && softwareLauncherActivityName != null;
        if (checked && canChooseEntry) {
            entryTypeGroup.setVisibility(View.VISIBLE);
            if (entryTypeGroup.getCheckedRadioButtonId() == -1) keepHardwareEntry.setChecked(true);
        } else {
            entryTypeGroup.setVisibility(View.GONE);
        }
    }

    void selectIcon() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        iconPicker.launch(Intent.createChooser(intent, "选择新图标"));
    }

    void handleIconSelected(Uri uri) {
        try {
            File cacheDir = new File(activity.getCacheDir(), "icon_temp");
            if (!cacheDir.exists()) cacheDir.mkdirs();
            File destination = new File(cacheDir, "icon_" + System.currentTimeMillis() + ".png");
            copyUriToFile(uri, destination);
            iconPath = destination.getAbsolutePath();
            appIcon.setImageURI(Uri.fromFile(destination));
            Toast.makeText(activity, "图标已更换", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(activity, "图标加载失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            e.printStackTrace();
        }
    }

    void selectScript() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        scriptPicker.launch(Intent.createChooser(intent, "选择Lua脚本文件"));
    }

    void handleScriptSelected(Uri uri) {
        try {
            String fileName = getFileName(uri);
            if (fileName == null || !fileName.toLowerCase().endsWith(".lua")) {
                Toast.makeText(activity, "请选择.lua脚本文件", Toast.LENGTH_SHORT).show();
                return;
            }
            File cacheDir = new File(activity.getCacheDir(), "script_temp");
            if (!cacheDir.exists()) cacheDir.mkdirs();
            File destination = new File(cacheDir, fileName);
            copyUriToFile(uri, destination);
            scriptPath = destination.getAbsolutePath();
            scriptButton.setText("已选择: " + fileName);
            Toast.makeText(activity, "脚本已加载", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(activity, "脚本加载失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            e.printStackTrace();
        }
    }

    void clearScriptSelection() {
        scriptPath = null;
        scriptButton.setText("选择脚本文件 (.lua)");
    }

    void applyIconPath(String path) {
        iconPath = path;
        if (path == null) return;
        File iconFile = new File(path);
        if (iconFile.exists()) appIcon.setImageURI(Uri.fromFile(iconFile));
    }

    void applyScriptPath(String path) {
        scriptPath = path;
        scriptButton.setText("已选择: " + new File(path).getName());
    }

    private void copyUriToFile(Uri uri, File destination) throws Exception {
        try (InputStream input = activity.getContentResolver().openInputStream(uri);
             FileOutputStream output = new FileOutputStream(destination)) {
            if (input == null) throw new IllegalStateException("无法读取文件");
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        }
    }

    private String getFileName(Uri uri) {
        String result = null;
        if ("content".equals(uri.getScheme())) {
            try (android.database.Cursor cursor = activity.getContentResolver()
                    .query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    if (index >= 0) result = cursor.getString(index);
                }
            }
        }
        return result != null ? result : uri.getLastPathSegment();
    }

    private final class InstalledAppAdapter extends BaseAdapter {
        private final List<PackageInfo> allApps;
        private final List<PackageInfo> filteredApps;
        private final PackageManager packageManager;

        InstalledAppAdapter(List<PackageInfo> apps, PackageManager packageManager) {
            this.allApps = apps;
            this.filteredApps = new ArrayList<>(apps);
            this.packageManager = packageManager;
        }

        void filter(String text) {
            filteredApps.clear();
            if (text.isEmpty()) {
                filteredApps.addAll(allApps);
            } else {
                String lowerText = text.toLowerCase();
                for (PackageInfo info : allApps) {
                    String label = info.applicationInfo.loadLabel(packageManager).toString().toLowerCase();
                    if (label.contains(lowerText) || info.packageName.toLowerCase().contains(lowerText)) {
                        filteredApps.add(info);
                    }
                }
            }
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return filteredApps.size();
        }

        @Override
        public PackageInfo getItem(int position) {
            return filteredApps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder holder;
            if (convertView == null) {
                convertView = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_installed_app, parent, false);
                holder = new ViewHolder();
                holder.icon = convertView.findViewById(R.id.iv_app_icon);
                holder.name = convertView.findViewById(R.id.tv_app_name);
                holder.packageName = convertView.findViewById(R.id.tv_app_package);
                convertView.setTag(holder);
            } else {
                holder = (ViewHolder) convertView.getTag();
            }
            PackageInfo info = filteredApps.get(position);
            holder.icon.setImageDrawable(info.applicationInfo.loadIcon(packageManager));
            holder.name.setText(info.applicationInfo.loadLabel(packageManager));
            holder.packageName.setText(info.packageName);
            return convertView;
        }
    }

    private static final class ViewHolder {
        ImageView icon;
        TextView name;
        TextView packageName;
    }
}
