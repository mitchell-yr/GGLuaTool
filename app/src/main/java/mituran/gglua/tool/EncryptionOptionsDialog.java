package mituran.gglua.tool;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.card.MaterialCardView;

public class EncryptionOptionsDialog extends Dialog {

    private Context context;
    private OnExportListener listener;
    private SwitchMaterial switchEncryption;
    private LinearLayout optionsContainer;
    private LinearLayout optionsList;
    private TextInputEditText editFilename;
    private MaterialButton btnCancel, btnExport;

    private CheckBox[] checkBoxes;
    private boolean isPackageExport; // 是否是导出包

    public interface OnExportListener {
        void onExport(String filename, boolean encrypt, boolean[] encryptionOptions);
    }

    public EncryptionOptionsDialog(Context context, boolean isPackageExport) {
        super(context, R.style.BlueprintDialog);
        this.context = context;
        this.isPackageExport = isPackageExport;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_encryption_options);

        // 设置对话框背景透明
        SheetBuilder.position(this, false);

        initViews();
        setupListeners();
        createEncryptionOptions();
    }

    private void initViews() {
        switchEncryption = findViewById(R.id.switch_enable_encryption);
        optionsContainer = findViewById(R.id.encryption_options_container);
        optionsList = findViewById(R.id.encryption_options_list);
        editFilename = findViewById(R.id.edit_output_filename);
        btnCancel = findViewById(R.id.btn_cancel);
        btnExport = findViewById(R.id.btn_export);

        // 设置默认文件名
        String timestamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss")
                .format(new java.util.Date());

        if (isPackageExport) {
            editFilename.setText("output_" + timestamp + ".zip");
        } else {
            editFilename.setText("compiled_" + timestamp + ".luac");
        }
    }

    private void setupListeners() {
        TextView hint = findViewById(R.id.export_notice);
        hint.setText(isPackageExport ? "包含明文源码、字节码和编译说明。已有文件不会被覆盖。" : "仅导出 .luac 字节码。已有文件不会被覆盖。");
        switchEncryption.setOnCheckedChangeListener((buttonView, isChecked) -> {
            toggleEncryptionOptions(isChecked);
            if (isPackageExport) hint.setText(isChecked
                    ? "仅包含字节码和说明，不打包明文源码。已有文件不会被覆盖。"
                    : "包含明文源码、字节码和编译说明。已有文件不会被覆盖。");
        });

        // 取消按钮
        btnCancel.setOnClickListener(v -> dismiss());

        // 导出按钮
        btnExport.setOnClickListener(v -> {
            String filename = editFilename.getText().toString().trim();
            try {
                filename = NewOutput.filename(filename, isPackageExport ? ".zip" : ".luac");
            } catch (java.io.IOException invalid) {
                editFilename.setError(invalid.getMessage());
                return;
            }

            boolean encrypt = switchEncryption.isChecked();
            boolean[] options = new boolean[checkBoxes.length];

            if (encrypt) {
                for (int i = 0; i < checkBoxes.length; i++) {
                    options[i] = checkBoxes[i].isChecked();
                }
            }

            if (listener != null) {
                listener.onExport(filename, encrypt, options);
            }
            dismiss();
        });
    }

    private void createEncryptionOptions() {
        LuaEncryptionModule.EncryptionOption[] options =
                LuaEncryptionModule.EncryptionOption.values();

        checkBoxes = new CheckBox[options.length];

        for (int i = 0; i < options.length; i++) {
            View optionView = createOptionView(options[i], i);
            optionsList.addView(optionView);
        }
    }

    private View createOptionView(LuaEncryptionModule.EncryptionOption option, int index) {
        // 创建内部布局
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        int gap = SheetBuilder.px(context, 10);
        layout.setMinimumHeight(SheetBuilder.px(context, 58));
        layout.setPadding(0, gap, gap, gap);
        layout.setBackgroundResource(R.drawable.bp_underline);
        layout.setGravity(android.view.Gravity.CENTER_VERTICAL);

        // 复选框
        CheckBox checkBox = new CheckBox(context);
        checkBox.setButtonTintList(context.getColorStateList(R.color.purple_500));
        checkBoxes[index] = checkBox;

        // 文本容器
        LinearLayout textLayout = new LinearLayout(context);
        textLayout.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1
        );
        textParams.setMargins(16, 0, 0, 0);
        textLayout.setLayoutParams(textParams);

        // 标题
        TextView title = new TextView(context);
        title.setText(option.getName());
        title.setTextSize(16);
        title.setTextColor(context.getColor(R.color.ink));

        // 描述
        TextView description = new TextView(context);
        description.setText(option.getDescription());
        description.setTextSize(13);
        description.setTextColor(context.getColor(R.color.muted));

        textLayout.addView(title);
        textLayout.addView(description);

        layout.addView(checkBox);
        layout.addView(textLayout);

        layout.setOnClickListener(v -> checkBox.toggle());
        if (index == 1 ) {
            checkBox.setChecked(true);
        }

        return layout;
    }

    private void toggleEncryptionOptions(boolean show) {
        if (show) {
            optionsContainer.setVisibility(View.VISIBLE);
            // 添加展开动画
            Animation slideDown = AnimationUtils.loadAnimation(context, android.R.anim.fade_in);
            optionsContainer.startAnimation(slideDown);
        } else {
            // 添加收起动画
            Animation slideUp = AnimationUtils.loadAnimation(context, android.R.anim.fade_out);
            optionsContainer.startAnimation(slideUp);
            optionsContainer.setVisibility(View.GONE);
        }
    }

    public void setOnExportListener(OnExportListener listener) {
        this.listener = listener;
    }
}