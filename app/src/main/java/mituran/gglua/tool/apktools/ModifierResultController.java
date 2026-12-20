package mituran.gglua.tool.apktools;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.StrictMode;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.core.content.FileProvider;

import java.io.File;

import mituran.gglua.tool.SheetBuilder;

/** Owns post-modification output, installation, and result feedback. */
final class ModifierResultController {

    private final Activity activity;
    private final ActivityResultLauncher<Intent> installPermissionLauncher;
    private String pendingInstallPath;

    ModifierResultController(Activity activity,
                             ActivityResultLauncher<Intent> installPermissionLauncher) {
        this.activity = activity;
        this.installPermissionLauncher = installPermissionLauncher;
    }

    void showSuccess(String outputPath) {
        new SheetBuilder(activity)
                .setTitle("修改成功")
                .setMessage("修改后的APK保存在:\n" + outputPath)
                .setPositiveButton("打开目录", (dialog, which) -> openFileDirectory(outputPath))
                .setNeutralButton("安装APK", (dialog, which) -> installApk(outputPath))
                .setNegativeButton("完成", (dialog, which) -> activity.finish())
                .show();
    }

    void showError(String error) {
        new SheetBuilder(activity)
                .setTitle("修改失败")
                .setMessage(error)
                .setPositiveButton("确定", null)
                .show();
    }

    void onInstallPermissionResult() {
        if (pendingInstallPath != null) installApk(pendingInstallPath);
    }

    private void installApk(String apkFilePath) {
        try {
            File apkFile = new File(apkFilePath);
            if (!apkFile.exists()) {
                Toast.makeText(activity, "APK文件不存在: " + apkFilePath, Toast.LENGTH_SHORT).show();
                return;
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    !activity.getPackageManager().canRequestPackageInstalls()) {
                pendingInstallPath = apkFilePath;
                new SheetBuilder(activity)
                        .setTitle("需要安装权限")
                        .setMessage("请允许本应用安装未知来源应用，授权后将自动安装。")
                        .setPositiveButton("去设置", (dialog, which) -> {
                            Intent settingsIntent = new Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName()));
                            installPermissionLauncher.launch(settingsIntent);
                        })
                        .setNegativeButton("取消", (dialog, which) -> pendingInstallPath = null)
                        .show();
                return;
            }

            pendingInstallPath = null;
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Uri apkUri;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                try {
                    apkUri = FileProvider.getUriForFile(activity,
                            activity.getPackageName() + ".fileprovider", apkFile);
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (IllegalArgumentException e) {
                    StrictMode.VmPolicy.Builder builder = new StrictMode.VmPolicy.Builder();
                    StrictMode.setVmPolicy(builder.build());
                    apkUri = Uri.fromFile(apkFile);
                }
            } else {
                apkUri = Uri.fromFile(apkFile);
            }
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            activity.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "安装失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
            e.printStackTrace();
        }
    }

    private void openFileDirectory(String filePath) {
        File file = new File(filePath);
        File directory = file.getParentFile();
        if (directory == null || !directory.exists()) {
            Toast.makeText(activity, "目录不存在", Toast.LENGTH_SHORT).show();
            return;
        }

        String dirPath = directory.getAbsolutePath();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                String relativePath = dirPath
                        .replaceFirst("^/storage/emulated/0/", "")
                        .replaceFirst("^/sdcard/", "");
                Uri dirUri = DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents", "primary:" + relativePath);
                Intent intent = new Intent(Intent.ACTION_VIEW);
                intent.setDataAndType(dirUri, "vnd.android.document/directory");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                if (intent.resolveActivity(activity.getPackageManager()) != null) {
                    activity.startActivity(intent);
                    return;
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        if (tryOpenDirectory(Uri.parse("file://" + dirPath), "resource/folder")) return;
        if (tryOpenDirectory(Uri.parse("file://" + dirPath + "/"), "*/*")) return;

        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(Uri.parse("content://com.android.externalstorage.documents/root/primary"));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (intent.resolveActivity(activity.getPackageManager()) != null) {
                activity.startActivity(intent);
                Toast.makeText(activity, "请导航到: " + dirPath, Toast.LENGTH_LONG).show();
                return;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        copyDirectoryPath(dirPath);
    }

    private boolean tryOpenDirectory(Uri uri, String mimeType) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, mimeType);
            if (intent.resolveActivity(activity.getPackageManager()) != null) {
                activity.startActivity(intent);
                return true;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }

    private void copyDirectoryPath(String dirPath) {
        try {
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Activity.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("APK目录路径", dirPath));
                Toast.makeText(activity, "无法打开目录，路径已复制到剪贴板:\n" + dirPath,
                        Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(activity, "文件保存在: " + dirPath, Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(activity, "文件保存在: " + dirPath, Toast.LENGTH_LONG).show();
        }
    }
}
