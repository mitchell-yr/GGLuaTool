package mituran.gglua.tool;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.widget.TextView;

import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import mituran.gglua.tool.LuaEncryptionModule.EncryptionOption;

public class EncryptionOptionsDialog extends Dialog {
    private final boolean bundle;
    private final ExportProfiles profiles;
    private EnumSet<EncryptionOption> selected;
    private OnExportListener listener;
    private SwitchMaterial enabled;
    private TextInputEditText filename;

    public interface OnExportListener {
        void onExport(String filename, boolean encrypt, Set<EncryptionOption> options);
    }

    public EncryptionOptionsDialog(Context context, boolean bundle) {
        super(context, R.style.BlueprintDialog);
        this.bundle = bundle;
        profiles = new ExportProfiles(context);
        selected = profiles.lastUsed();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_encryption_options);
        SheetBuilder.position(this, false);

        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date());
        filename = findViewById(R.id.edit_output_filename);
        filename.setText(bundle ? "output_" + timestamp + ".zip" : "compiled_" + timestamp + ".luac");
        enabled = findViewById(R.id.switch_enable_encryption);
        enabled.setOnCheckedChangeListener((view, checked) -> render());
        findViewById(R.id.manage_encryption_options).setOnClickListener(v ->
                new ExportOptionsPicker(getContext(), profiles, selected, result -> {
                    selected = result;
                    render();
                }).show());
        findViewById(R.id.btn_cancel).setOnClickListener(v -> cancel());
        findViewById(R.id.btn_export).setOnClickListener(v -> export());
        render();
    }

    private void render() {
        boolean encrypt = enabled.isChecked();
        findViewById(R.id.encryption_options_container).setVisibility(encrypt ? View.VISIBLE : View.GONE);
        TextView notice = findViewById(R.id.export_notice);
        String contents = !bundle ? "仅导出 .luac 字节码。" : encrypt
                ? "不打包明文源码，仅含字节码和说明。" : "包含明文源码、字节码和说明。";
        notice.setText(contents + "不覆盖同名文件。");

        TextView count = findViewById(R.id.option_count);
        count.setText("管理加密选项  ·  已选 " + selected.size() + " 项");
        ((TextView) findViewById(R.id.option_summary)).setText(ExportOptions.summary(selected));
        TextView warning = findViewById(R.id.option_warning);
        String message = selected.isEmpty() ? "请至少选择一项，或关闭脚本加密。" :
                selected.contains(EncryptionOption.LOCAL_VM)
                        ? "本地 VM 原型支持 GG 101.1 的完整 gg 接口与 Lua 标准库，仍有少量明确的语法上限；遇到不支持的内容会停止导出。动态 load 的代码由宿主执行，不受 VM 保护；真实调用和参数仍可能被记录。" :
                selected.contains(EncryptionOption.ANTI_LOAD) ? EncryptionOption.ANTI_LOAD.getDescription() : "";
        warning.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        warning.setText(message);
        View export = findViewById(R.id.btn_export);
        export.setEnabled(!encrypt || !selected.isEmpty());
        export.setAlpha(export.isEnabled() ? 1f : .45f);
    }

    private void export() {
        String name;
        try {
            name = NewOutput.filename(filename.getText().toString(), bundle ? ".zip" : ".luac");
        } catch (IOException invalid) {
            filename.setError(invalid.getMessage());
            return;
        }
        boolean encrypt = enabled.isChecked();
        if (encrypt && selected.isEmpty()) return;
        OnExportListener target = listener;
        EnumSet<EncryptionOption> chosen = encrypt ? selected.clone() : EnumSet.noneOf(EncryptionOption.class);
        dismiss();
        if (target != null) target.onExport(name, encrypt, chosen);
    }

    public void setOnExportListener(OnExportListener listener) {
        this.listener = listener;
    }
}
