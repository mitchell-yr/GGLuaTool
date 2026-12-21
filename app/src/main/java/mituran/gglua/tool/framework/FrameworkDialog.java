package mituran.gglua.tool.framework;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;

import mituran.gglua.tool.R;
import mituran.gglua.tool.SheetBuilder;

import java.io.File;
import androidx.core.content.FileProvider;

public final class FrameworkDialog extends DialogFragment {
    private FrameworkInstaller installer;
    private ActivityResultLauncher<String[]> picker;
    private ActivityResultLauncher<Intent> framework;
    private ActivityResultLauncher<Intent> packageInstaller;
    private ActivityResultLauncher<Intent> permissionSettings;
    private String requestId;
    private String pendingRequest;
    private String pendingStatus;
    private String pendingMessage;
    private boolean installInProgress;
    private boolean importSelection;

    public static void show(androidx.fragment.app.FragmentManager manager) {
        if (manager.isStateSaved() || manager.findFragmentByTag("uframe-dialog") != null) return;
        new FrameworkDialog().show(manager, "uframe-dialog");
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        installer = new ViewModelProvider(requireActivity()).get(FrameworkInstaller.class);
        if (state != null) {
            requestId = state.getString("request_id");
            pendingRequest = state.getString("pending_request");
            pendingStatus = state.getString("pending_status");
            pendingMessage = state.getString("pending_message");
            installInProgress = state.getBoolean("install_in_progress");
            importSelection = state.getBoolean("import_selection");
        }
        picker = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri == null || getActivity() == null) {
                importSelection = false;
                return;
            }
            if (importSelection) {
                importSelection = false;
                try {
                    launch(FrameworkPluginClient.createImportApkIntent(uri, requestId));
                } catch (IllegalArgumentException | SecurityException failure) {
                    showMessage("无法安全地将所选 APK 交给 UFrame Lite。");
                }
            } else {
                installer.prepare(uri);
                render();
            }
        });
        framework = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (pendingRequest == null) return;
            String expected = pendingRequest;
            pendingRequest = null;
            FrameworkPluginClient.Result parsed = FrameworkPluginClient.parseActivityResult(
                    result.getResultCode(), result.getData(), expected);
            if (!parsed.valid) {
                showMessage(parsed.validationError);
                return;
            }
            if ("cancelled".equals(parsed.status)) {
                showMessage(parsed.message == null ? "已取消框架操作。" : parsed.message);
            } else if ("ok".equals(parsed.status)) {
                showMessage(parsed.message == null ? "框架已完成请求。" : parsed.message);
            } else {
                showMessage(parsed.message == null ? "框架未能完成请求。" : parsed.message);
            }
        });
        packageInstaller = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            installer.discard();
            installer.checking = false;
            installInProgress = false;
            pendingStatus = null;
            pendingMessage = null;
            FrameworkPluginClient.PluginInfo installed =
                    FrameworkPluginClient.discover(requireContext());
            if (installed.canOpen()) showMessage("UFrame Lite 已安装，可以打开框架。");
            else showMessage("安装未完成。你可以重新选择 UFrame Lite 安装包后重试。");
            render();
        });
        permissionSettings = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (android.os.Build.VERSION.SDK_INT < 26
                            || requireContext().getPackageManager().canRequestPackageInstalls()) {
                        installStaged();
                    } else {
                        showMessage("尚未允许助手安装应用。安装包仍保留，可授权后重新点安装。");
                    }
                });
        installer.outcome.observe(this, outcome -> {
            if (outcome == null) {
                render();
            } else if (outcome.isEmpty()) {
                render();
                installStaged();
            } else {
                showMessage(outcome);
            }
        });
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle state) {
        Dialog dialog = new Dialog(requireContext(), R.style.BlueprintDialog);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.bp_framework);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnShowListener(ignored -> {
            SheetBuilder.position(dialog, true);
            dialog.findViewById(R.id.sheet_close).setOnClickListener(v -> dismiss());
            render();
        });
        dialog.findViewById(R.id.framework_tutorials).setOnClickListener(v -> {
            dismiss();
            mituran.gglua.tool.communityFragment.TutorialDirectory.show(requireContext());
        });
        dialog.findViewById(R.id.framework_settings).setOnClickListener(v -> {
            installer.outcome.setValue(null);
            render();
        });
        dialog.findViewById(R.id.framework_primary_action).setOnClickListener(v -> primary());
        dialog.findViewById(R.id.framework_import_apk).setOnClickListener(v -> {
            importSelection = true;
            requestId = FrameworkPluginClient.newRequestId();
            picker.launch(new String[]{"application/vnd.android.package-archive"});
        });
        installer.outcome.observe(this, outcome -> {
            if (outcome != null && !outcome.isEmpty()) {
                text().setText(outcome);
            }
        });
        render();
        return dialog;
    }

    private void render() {
        if (!isAdded() || getDialog() == null) return;
        FrameworkPluginClient.PluginInfo info = FrameworkPluginClient.discover(requireContext());
        TextView title = getDialog().findViewById(R.id.framework_status_title);
        TextView message = text();
        View primary = getDialog().findViewById(R.id.framework_primary_action);
        View importer = getDialog().findViewById(R.id.framework_import_apk);
        if (info.state == FrameworkPluginClient.State.NOT_INSTALLED) {
            title.setText("尚未安装虚拟框架");
            primary.setEnabled(true);
            ((TextView) primary).setText("安装虚拟框架");
            importer.setVisibility(View.GONE);
        } else {
            title.setText(info.state == FrameworkPluginClient.State.UNTRUSTED
                    ? "签名校验未通过" : info.canOpen() ? "UFrame Lite · " + info.versionName : "虚拟框架不可用");
            primary.setEnabled(info.canOpen());
            ((TextView) primary)
                    .setText(info.canOpen() ? "打开虚拟框架" : "暂不可打开");
            importer.setVisibility(info.canImportApk() ? View.VISIBLE : View.GONE);
        }
        if (installer.checking) {
            primary.setEnabled(false);
            message.setText("正在读取并校验 UFrame Lite 安装包…");
        } else if (installer.pending() != null) {
            primary.setEnabled(false);
            message.setText("安装包已校验。请完成系统安装确认。");
        } else if (installer.outcome.getValue() != null && !installer.outcome.getValue().isEmpty()) {
            message.setText(installer.outcome.getValue());
        } else {
            message.setText(info.getUserMessage());
        }
        getDialog().findViewById(R.id.framework_settings).setVisibility(info.state == FrameworkPluginClient.State.NOT_INSTALLED
                || installer.checking || installer.pending() != null ? View.GONE : View.VISIBLE);
    }

    private TextView text() {
        return getDialog().findViewById(R.id.framework_status_message);
    }

    private void primary() {
        FrameworkPluginClient.PluginInfo info = FrameworkPluginClient.discover(requireContext());
        if (info.state != FrameworkPluginClient.State.NOT_INSTALLED) {
            if (!info.canOpen()) {
                showMessage(info.getUserMessage());
                return;
            }
            requestId = FrameworkPluginClient.newRequestId();
            Intent intent;
            if (info.state == FrameworkPluginClient.State.OPEN_ONLY) {
                intent = new Intent(Intent.ACTION_MAIN).setClassName(
                        FrameworkPluginClient.PLUGIN_PACKAGE, FrameworkPluginClient.LEGACY_ACTIVITY)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(intent);
                    dismiss();
                } catch (ActivityNotFoundException | SecurityException failure) {
                    showMessage("UFrame Lite 打开失败，请重新检查框架状态。");
                }
                return;
            } else {
                intent = FrameworkPluginClient.createOpenIntent(requestId);
            }
            launch(intent);
            return;
        }
        if (installer.pending() != null) {
            installStaged();
            return;
        }
        requestId = FrameworkPluginClient.newRequestId();
        importSelection = false;
        picker.launch(new String[]{"application/vnd.android.package-archive"});
    }

    private void launch(Intent intent) {
        try {
            pendingRequest = requestId;
            framework.launch(intent);
        } catch (ActivityNotFoundException e) {
            pendingRequest = null;
            showMessage("UFrame Lite 入口不可用，请重新检查或安装框架。");
        } catch (SecurityException e) {
            pendingRequest = null;
            showMessage("助手与框架签名不一致，受保护的对接入口拒绝了请求。");
        }
    }

    private void installStaged() {
        File file = installer.pending();
        if (!isAdded() || file == null || installInProgress) return;
        if (android.os.Build.VERSION.SDK_INT >= 26
                && !requireContext().getPackageManager().canRequestPackageInstalls()) {
            try {
                permissionSettings.launch(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + requireContext().getPackageName())));
            } catch (ActivityNotFoundException e) {
                showMessage("请在系统设置中允许安装此来源的应用。");
            }
            return;
        }
        Uri uri = FileProvider.getUriForFile(requireContext(),
                requireContext().getPackageName() + ".fileprovider", file);
        Intent install = new Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true);
        try {
            installInProgress = true;
            packageInstaller.launch(install);
        } catch (ActivityNotFoundException | SecurityException e) {
            installInProgress = false;
            showMessage("系统无法打开安装确认界面。请手动安装已校验的 UFrame Lite APK。");
        }
    }

    private void showMessage(String copy) {
        if (!isAdded() || getActivity() == null) return;
        Toast.makeText(requireContext(), copy, Toast.LENGTH_LONG).show();
        render();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle out) {
        out.putString("request_id", requestId);
        out.putString("pending_request", pendingRequest);
        out.putString("pending_status", pendingStatus);
        out.putString("pending_message", pendingMessage);
        out.putBoolean("install_in_progress", installInProgress);
        out.putBoolean("import_selection", importSelection);
        super.onSaveInstanceState(out);
    }

    @Override
    public void onDismiss(@NonNull android.content.DialogInterface dialog) {
        super.onDismiss(dialog);
    }
}
