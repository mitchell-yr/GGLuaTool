package mituran.gglua.tool.apktools;

import android.app.Activity;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import mituran.gglua.tool.SheetBuilder;
import mituran.gglua.tool.apktools.apksign.KeyStoreGenerator;
import mituran.gglua.tool.apktools.apksign.SignatureConfig;

/** Owns the APK signing-choice and keystore configuration dialogs. */
final class ModifierSignatureController {

    interface ProgressHost {
        void show(String message);
        void dismiss();
    }

    private final Activity activity;
    private final ProgressHost progressHost;

    ModifierSignatureController(Activity activity, ProgressHost progressHost) {
        this.activity = activity;
        this.progressHost = progressHost;
    }

    void showSelection(ApkModifier.SignatureSelectionCallback callback) {
        SignatureConfig signatureConfig = new SignatureConfig(activity);
        AlertDialog.Builder builder = new SheetBuilder(activity);
        builder.setTitle("选择签名方式");
        builder.setCancelable(false);
        builder.setItems(new String[]{"使用默认测试签名", "使用自定义签名", "创建新签名"}, (dialog, which) -> {
            switch (which) {
                case 0:
                    useDefaultSignature(callback);
                    break;
                case 1:
                    selectCustomSignature(signatureConfig, callback);
                    break;
                case 2:
                    createNewSignature(signatureConfig, callback);
                    break;
            }
        });
        builder.setNegativeButton("取消", (dialog, which) -> callback.onCancelled());
        builder.setOnCancelListener(dialog -> callback.onCancelled());
        builder.show();
    }

    private void useDefaultSignature(ApkModifier.SignatureSelectionCallback callback) {
        SignatureConfig signatureConfig = new SignatureConfig(activity);
        SignatureConfig.Config config = signatureConfig.getDefaultTestConfig();
        if (!SignatureConfig.validateConfig(config)) {
            showToast("默认签名文件不存在，正在重新生成...");
            if (SignatureConfig.initDefaultKeystore(activity)) {
                callback.onSignatureSelected(config);
            } else {
                showToast("生成默认签名失败");
                showSelection(callback);
            }
            return;
        }
        callback.onSignatureSelected(config);
    }

    private void selectCustomSignature(SignatureConfig signatureConfig,
                                       ApkModifier.SignatureSelectionCallback callback) {
        java.util.List<SignatureConfig.Config> configs = signatureConfig.getAllConfigs();
        if (configs.isEmpty()) {
            showToast("暂无自定义签名，请先创建");
            createNewSignature(signatureConfig, callback);
            return;
        }

        String[] configNames = new String[configs.size()];
        for (int i = 0; i < configs.size(); i++) {
            configNames[i] = configs.get(i).name + " (" + configs.get(i).keyAlias + ")";
        }

        AlertDialog.Builder builder = new SheetBuilder(activity);
        builder.setTitle("选择自定义签名");
        builder.setItems(configNames, (dialog, which) -> {
            SignatureConfig.Config config = configs.get(which);
            if (!SignatureConfig.validateConfig(config)) {
                showToast("签名文件无效: " + config.name);
                selectCustomSignature(signatureConfig, callback);
                return;
            }
            callback.onSignatureSelected(config);
        });
        builder.setNegativeButton("返回", (dialog, which) -> showSelection(callback));
        builder.show();
    }

    private void createNewSignature(SignatureConfig signatureConfig,
                                    ApkModifier.SignatureSelectionCallback callback) {
        AlertDialog.Builder builder = new SheetBuilder(activity);
        builder.setTitle("创建新签名");
        builder.setItems(new String[]{"选择现有密钥库", "生成新密钥库"}, (dialog, which) -> {
            if (which == 0) {
                selectExistingKeystore(signatureConfig, callback);
            } else if (which == 1) {
                generateNewKeystore(signatureConfig, callback);
            }
        });
        builder.setNegativeButton("返回", (dialog, which) -> showSelection(callback));
        builder.show();
    }

    private void selectExistingKeystore(SignatureConfig signatureConfig,
                                        ApkModifier.SignatureSelectionCallback callback) {
        android.widget.LinearLayout layout = new android.widget.LinearLayout(activity);
        layout.setOrientation(android.widget.LinearLayout.VERTICAL);
        layout.setPadding(50, 40, 50, 10);

        final android.widget.EditText nameEdit = new android.widget.EditText(activity);
        nameEdit.setHint("配置名称");
        layout.addView(nameEdit);
        final android.widget.EditText pathEdit = new android.widget.EditText(activity);
        pathEdit.setHint("密钥库路径（如 /sdcard/my.keystore）");
        layout.addView(pathEdit);
        final android.widget.EditText keystorePassEdit = new android.widget.EditText(activity);
        keystorePassEdit.setHint("密钥库密码");
        keystorePassEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        layout.addView(keystorePassEdit);
        final android.widget.EditText aliasEdit = new android.widget.EditText(activity);
        aliasEdit.setHint("密钥别名");
        layout.addView(aliasEdit);
        final android.widget.EditText keyPassEdit = new android.widget.EditText(activity);
        keyPassEdit.setHint("密钥密码");
        keyPassEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        layout.addView(keyPassEdit);

        AlertDialog.Builder builder = new SheetBuilder(activity);
        builder.setTitle("输入密钥库信息");
        builder.setView(layout);
        builder.setPositiveButton("确定", (dialog, which) -> {
            String name = nameEdit.getText().toString().trim();
            String path = pathEdit.getText().toString().trim();
            String keystorePass = keystorePassEdit.getText().toString().trim();
            String alias = aliasEdit.getText().toString().trim();
            String keyPass = keyPassEdit.getText().toString().trim();

            if (name.isEmpty() || path.isEmpty() || keystorePass.isEmpty() ||
                    alias.isEmpty() || keyPass.isEmpty()) {
                showToast("请填写所有字段");
                selectExistingKeystore(signatureConfig, callback);
                return;
            }

            progressHost.show("验证密钥库...");
            new Thread(() -> {
                boolean valid = KeyStoreGenerator.validateKeyStore(path, keystorePass, alias, keyPass);
                activity.runOnUiThread(() -> {
                    progressHost.dismiss();
                    if (!valid) {
                        showToast("密钥库验证失败，请检查路径和密码");
                        selectExistingKeystore(signatureConfig, callback);
                        return;
                    }

                    SignatureConfig.Config config = new SignatureConfig.Config(
                            name, path, keystorePass, alias, keyPass, false);
                    if (signatureConfig.saveConfig(config)) {
                        showToast("签名配置已保存");
                        callback.onSignatureSelected(config);
                    } else {
                        showToast("保存失败");
                        showSelection(callback);
                    }
                });
            }).start();
        });
        builder.setNegativeButton("取消", (dialog, which) -> createNewSignature(signatureConfig, callback));
        builder.show();
    }

    private void generateNewKeystore(SignatureConfig signatureConfig,
                                     ApkModifier.SignatureSelectionCallback callback) {
        android.widget.LinearLayout layout = new android.widget.LinearLayout(activity);
        layout.setOrientation(android.widget.LinearLayout.VERTICAL);
        layout.setPadding(50, 40, 50, 10);

        final android.widget.EditText nameEdit = new android.widget.EditText(activity);
        nameEdit.setHint("配置名称");
        layout.addView(nameEdit);
        final android.widget.EditText filenameEdit = new android.widget.EditText(activity);
        filenameEdit.setHint("密钥库文件名（如 my.keystore）");
        layout.addView(filenameEdit);
        final android.widget.EditText keystorePassEdit = new android.widget.EditText(activity);
        keystorePassEdit.setHint("密钥库密码（至少6位）");
        keystorePassEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        layout.addView(keystorePassEdit);
        final android.widget.EditText aliasEdit = new android.widget.EditText(activity);
        aliasEdit.setHint("密钥别名");
        layout.addView(aliasEdit);
        final android.widget.EditText keyPassEdit = new android.widget.EditText(activity);
        keyPassEdit.setHint("密钥密码（至少6位）");
        keyPassEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        layout.addView(keyPassEdit);
        final android.widget.EditText dnEdit = new android.widget.EditText(activity);
        dnEdit.setHint("证书DN名称");
        dnEdit.setText("CN=Android,O=MyOrg,C=CN");
        layout.addView(dnEdit);

        AlertDialog.Builder builder = new SheetBuilder(activity);
        builder.setTitle("生成新密钥库");
        builder.setView(layout);
        builder.setPositiveButton("生成", (dialog, which) -> {
            String name = nameEdit.getText().toString().trim();
            String filename = filenameEdit.getText().toString().trim();
            String keystorePass = keystorePassEdit.getText().toString().trim();
            String alias = aliasEdit.getText().toString().trim();
            String keyPass = keyPassEdit.getText().toString().trim();
            String dn = dnEdit.getText().toString().trim();

            if (name.isEmpty() || filename.isEmpty() || keystorePass.isEmpty() ||
                    alias.isEmpty() || keyPass.isEmpty() || dn.isEmpty()) {
                showToast("请填写所有字段");
                generateNewKeystore(signatureConfig, callback);
                return;
            }
            if (keystorePass.length() < 6 || keyPass.length() < 6) {
                showToast("密码至少需要6位");
                generateNewKeystore(signatureConfig, callback);
                return;
            }

            String keystorePath = "/sdcard/GGtool/keystore/" + filename;
            progressHost.show("正在生成密钥库，请稍候...");
            new Thread(() -> {
                java.io.File keystoreFile = new java.io.File(keystorePath);
                java.io.File parentDir = keystoreFile.getParentFile();
                if (parentDir != null && !parentDir.exists()) parentDir.mkdirs();

                KeyStoreGenerator generator = new KeyStoreGenerator();
                boolean success = generator.generateKeyStore(keystorePath, keystorePass,
                        alias, keyPass, dn, 25);
                activity.runOnUiThread(() -> {
                    progressHost.dismiss();
                    if (success) {
                        SignatureConfig.Config config = new SignatureConfig.Config(
                                name, keystorePath, keystorePass, alias, keyPass, false);
                        if (signatureConfig.saveConfig(config)) {
                            showToast("密钥库生成成功并已保存配置");
                            callback.onSignatureSelected(config);
                        } else {
                            showToast("密钥库生成成功但保存配置失败");
                            showSelection(callback);
                        }
                    } else {
                        showToast("密钥库生成失败");
                        generateNewKeystore(signatureConfig, callback);
                    }
                });
            }).start();
        });
        builder.setNegativeButton("取消", (dialog, which) -> createNewSignature(signatureConfig, callback));
        builder.show();
    }

    private void showToast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }
}
