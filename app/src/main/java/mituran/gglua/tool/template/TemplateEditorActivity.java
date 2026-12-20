package mituran.gglua.tool.template;

import mituran.gglua.tool.SheetBuilder;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Environment;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import mituran.gglua.tool.R;

public class TemplateEditorActivity extends AppCompatActivity {

    private static final String TEMPLATES_DIR = "/GGtool/templates";

    private TextInputEditText nameEditText;
    private TextInputEditText versionEditText;
    private EditText codeEditText;
    private TextView lineNumberView;
    private TextView charCountText;
    private TextView lineCountText;
    private TextView errorOverlay;
    private TextView fabSave;
    private TextInputLayout nameLayout;
    private TextInputLayout versionLayout;
    private ScrollView lineNumberScrollView;
    private ScrollView codeScrollView;
    private RadioGroup languageGroup;

    private String originalName;
    private String currentLanguage = "lua";
    private boolean isEditMode = false;
    private boolean isCodeValid = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_template_editor);

        initViews();
        setupToolbar();
        loadTemplateData();
        setupCodeEditor();
        setupSymbols();
    }

    private void initViews() {
        nameEditText = findViewById(R.id.nameEditText);
        versionEditText = findViewById(R.id.versionEditText);
        codeEditText = findViewById(R.id.codeEditText);
        lineNumberView = findViewById(R.id.lineNumberView);
        charCountText = findViewById(R.id.charCountText);
        lineCountText = findViewById(R.id.lineCountText);
        errorOverlay = findViewById(R.id.errorOverlay);
        fabSave = findViewById(R.id.fabSave);
        nameLayout = findViewById(R.id.nameLayout);
        versionLayout = findViewById(R.id.versionLayout);
        lineNumberScrollView = findViewById(R.id.lineNumberScrollView);
        codeScrollView = findViewById(R.id.codeScrollView);
        languageGroup = findViewById(R.id.languageGroup);

        // 语言切换监听
        languageGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.rb_language_cpp) {
                currentLanguage = "cpp";
            } else {
                currentLanguage = "lua";
            }
        });

        // 设置FAB点击事件
        fabSave.setOnClickListener(v -> saveTemplate());

        // 添加文本变化监听，实时验证
        nameEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                validateName();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });
    }

    private void setupToolbar() {
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setDisplayShowHomeEnabled(true);
        }

        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
    }

    private void loadTemplateData() {
        Intent intent = getIntent();
        if (intent.hasExtra("template_name")) {
            isEditMode = true;
            originalName = intent.getStringExtra("template_name");
            String version = intent.getStringExtra("template_version");
            String code = intent.getStringExtra("template_code");
            String lang = intent.getStringExtra("template_language");
            if (lang != null) {
                currentLanguage = lang;
            }

            nameEditText.setText(originalName);
            versionEditText.setText(version);
            codeEditText.setText(code);

            setTitle("编辑模板");
            fabSave.setText("保存");
        } else {
            setTitle("新建模板");
            fabSave.setText("创建");
            versionEditText.setText("1.0");
        }

        // 设置语言选择
        if ("cpp".equals(currentLanguage)) {
            languageGroup.check(R.id.rb_language_cpp);
        } else {
            languageGroup.check(R.id.rb_language_lua);
        }
    }

    private void setupSymbols() {
        android.widget.LinearLayout strip = findViewById(R.id.template_symbols);
        int width = Math.round(40 * getResources().getDisplayMetrics().density);
        for (String key : new String[]{"⇥", "(", ")", "[", "]", "{", "}", "=", ".", ",", ":", "\"", "'", "+", "-"}) {
            TextView button = new TextView(this);
            button.setGravity(android.view.Gravity.CENTER);
            button.setText(key);
            button.setTextSize(16);
            button.setTextColor(getColor(key.equals("⇥") ? R.color.accent_blue : R.color.ink));
            button.setTypeface(android.graphics.Typeface.MONOSPACE);
            if (key.equals("⇥")) button.setContentDescription("缩进");
            button.setOnClickListener(v -> {
                codeEditText.requestFocus();
                int start = Math.max(0, codeEditText.getSelectionStart());
                int end = Math.max(0, codeEditText.getSelectionEnd());
                codeEditText.getText().replace(Math.min(start, end), Math.max(start, end),
                        key.equals("⇥") ? "    " : key);
            });
            strip.addView(button, width, -1);
        }
    }

    private static final java.util.regex.Pattern TOKENS = java.util.regex.Pattern.compile(
            "(--[^\\n]*|//[^\\n]*)|(\"[^\"\\n]*\"|'[^'\\n]*')|"
            + "\\b(local|if|then|else|elseif|end|for|while|do|in|return|function|int|void|const|auto|bool|class|true|false)\\b"
            + "|\\b([a-zA-Z_]\\w*)(?=\\()");

    private static final class SyntaxColor extends android.text.style.ForegroundColorSpan {
        SyntaxColor(int color) { super(color); }
    }

    private void colorCode(Editable code) {
        for (SyntaxColor old : code.getSpans(0, code.length(), SyntaxColor.class)) code.removeSpan(old);
        if (code.length() > 24000) return;
        java.util.regex.Matcher match = TOKENS.matcher(code);
        while (match.find()) {
            int color = match.group(1) != null ? getColor(R.color.muted)
                    : match.group(2) != null ? 0xff007760
                    : match.group(3) != null ? 0xff7134bc : getColor(R.color.accent_blue);
            code.setSpan(new SyntaxColor(color), match.start(), match.end(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private void setupCodeEditor() {
        colorCode(codeEditText.getText());
        // 更新行号和统计
        updateLineNumbers();
        updateStatistics();

        // 监听代码变化
        codeEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateLineNumbers();
                updateStatistics();
                validateCode(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) { colorCode(s); }
        });

        // 同步滚动 - 改进的滚动同步机制
        codeScrollView.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override
            public void onScrollChange(View v, int scrollX, int scrollY, int oldScrollX, int oldScrollY) {
                // 同步行号滚动
                lineNumberScrollView.scrollTo(0, scrollY);
            }
        });

        // 确保EditText可以获取焦点并正常滚动
        codeEditText.setOnTouchListener((v, event) -> {
            v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
    }

    private void updateLineNumbers() {
        String code = codeEditText.getText().toString();
        String[] lines = code.split("\n", -1);

        StringBuilder lineNumbers = new StringBuilder();
        for (int i = 1; i <= lines.length; i++) {
            if (i > 1) lineNumbers.append("\n");
            lineNumbers.append(String.format("%3d", i));
        }

        lineNumberView.setText(lineNumbers.toString());
    }

    private void updateStatistics() {
        String code = codeEditText.getText().toString();
        int charCount = code.length();
        int lineCount = code.isEmpty() ? 0 : code.split("\n", -1).length;

        charCountText.setText(charCount + " 字符");
        lineCountText.setText(lineCount + " 行");
    }

    private void validateCode(String code) {
        // 验证代码是否以非空格和换行的字符开头
        if (code.isEmpty()) {
            isCodeValid = true;
            errorOverlay.setVisibility(View.GONE);
            fabSave.setEnabled(true);
            fabSave.setAlpha(1f);
            return;
        }

        // 检查是否以空格、换行、制表符等空白字符开头
        char firstChar = code.charAt(0);
        if (Character.isWhitespace(firstChar)) {
            isCodeValid = false;
            errorOverlay.setVisibility(View.VISIBLE);
            errorOverlay.setText("模板内容不能以空格、换行或其他空白字符开头");

            // 禁用保存按钮并改变颜色
            fabSave.setEnabled(false);
            fabSave.setAlpha(.45f);
        } else {
            isCodeValid = true;
            errorOverlay.setVisibility(View.GONE);
            fabSave.setEnabled(true);
            fabSave.setAlpha(1f);
        }
    }

    private boolean validateName() {
        String name = nameEditText.getText().toString().trim();

        if (name.isEmpty()) {
            nameLayout.setError("模板名称不能为空");
            return false;
        }

        // 检查文件名是否合法
        if (name.contains("/") || name.contains("\\") || name.contains(":") ||
                name.contains("*") || name.contains("?") || name.contains("\"") ||
                name.contains("<") || name.contains(">") || name.contains("|")) {
            nameLayout.setError("模板名称包含非法字符");
            return false;
        }

        // 检查是否重名（编辑模式下允许同名）
        if (!isEditMode || !name.equals(originalName)) {
            File file = new File(Environment.getExternalStorageDirectory() + TEMPLATES_DIR + name + ".json");
            if (file.exists()) {
                nameLayout.setError("模板名称已存在");
                return false;
            }
        }

        nameLayout.setError(null);
        return true;
    }

    private void saveTemplate() {
        // 验证名称
        if (!validateName()) {
            Toast.makeText(this, "请检查模板名称", Toast.LENGTH_SHORT).show();
            return;
        }

        // 验证代码内容
        String code = codeEditText.getText().toString();
        if (!isCodeValid) {
            Toast.makeText(this, "模板内容不能以空白字符开头", Toast.LENGTH_LONG).show();
            return;
        }

        // 二次确认代码内容（防止某些边缘情况）
        if (!code.isEmpty() && Character.isWhitespace(code.charAt(0))) {
            new SheetBuilder(this)
                    .setTitle("警告")
                    .setMessage("模板内容以空白字符开头，这可能导致模板无法正常使用。是否移除开头的空白字符？")
                    .setPositiveButton("移除并保存", (dialog, which) -> {
                        String trimmedCode = code.replaceAll("^\\s+", "");
                        codeEditText.setText(trimmedCode);
                        performSave();
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }

        performSave();
    }

    private void performSave() {
        String name = nameEditText.getText().toString().trim();
        String version = versionEditText.getText().toString().trim();
        String code = codeEditText.getText().toString();

        if (version.isEmpty()) {
            version = "1.0";
        }

        try {
            File dir = new File(Environment.getExternalStorageDirectory(),
                    TEMPLATES_DIR + "/" + currentLanguage + "/");
            if (!dir.exists()) {
                dir.mkdirs();
            }

            File file = new File(dir, name + ".json");
            if (file.exists() && (!isEditMode || !name.equals(originalName))) {
                Toast.makeText(this, "同名模板已存在，请更换名称", Toast.LENGTH_SHORT).show();
                return;
            }

            JSONObject json = new JSONObject();
            json.put("version", version);
            json.put("code", code);
            json.put("language", currentLanguage);
            json.put("createTime", System.currentTimeMillis());
            json.put("updateTime", System.currentTimeMillis());

            mituran.gglua.tool.storage.SafeFileWriter.writeAtomic(file,
                    json.toString(4).getBytes(StandardCharsets.UTF_8));

            // Remove the old name only after the new file is durably written.
            boolean oldFileRemovalFailed = false;
            if (isEditMode && !name.equals(originalName)) {
                File oldFile = new File(dir, originalName + ".json");
                oldFileRemovalFailed = oldFile.exists() && !oldFile.delete();
            }

            String successMessage = oldFileRemovalFailed
                    ? "模板已保存，旧文件未能删除" : (isEditMode ? "模板更新成功" : "模板创建成功");
            Toast.makeText(this, successMessage, Toast.LENGTH_SHORT).show();

            // 返回结果
            setResult(RESULT_OK);
            finish();

        } catch (Exception e) {
            e.printStackTrace();
            Toast.makeText(this, "保存失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_template_editor, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();

        if (id == R.id.action_format) {
            formatCode();
            return true;
        } else if (id == R.id.action_clear) {
            new SheetBuilder(this)
                    .setTitle("确认清空")
                    .setMessage("确定要清空所有代码吗？")
                    .setPositiveButton("确定", (dialog, which) -> {
                        codeEditText.setText("");
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return true;
        } else if (id == R.id.action_insert_snippet) {
            showSnippetDialog();
            return true;
        } else if (id == R.id.action_trim) {
            trimCode();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    private void formatCode() {
        String code = codeEditText.getText().toString();
        // 移除每行末尾的空白字符
        String[] lines = code.split("\n");
        StringBuilder formatted = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) formatted.append("\n");
            formatted.append(lines[i].replaceAll("\\s+$", ""));
        }
        codeEditText.setText(formatted.toString());
        Toast.makeText(this, "代码已格式化", Toast.LENGTH_SHORT).show();
    }

    private void trimCode() {
        String code = codeEditText.getText().toString();
        // 移除开头和结尾的空白字符
        String trimmed = code.trim();
        if (!code.equals(trimmed)) {
            codeEditText.setText(trimmed);
            Toast.makeText(this, "已移除首尾空白字符", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "没有需要移除的空白字符", Toast.LENGTH_SHORT).show();
        }
    }

    private void showSnippetDialog() {
        String[] titles;
        String[] snippets;

        if ("cpp".equals(currentLanguage)) {
            titles = new String[]{"基础函数", "循环结构", "条件判断", "函数定义"};
            snippets = new String[]{
                    "// 函数框架\nint main() {\n    // 在此处编写代码\n    return 0;\n}",
                    "// 循环示例\nfor (int i = 0; i < 10; i++) {\n    printf(\"%d\\n\", i);\n}",
                    "// 条件判断\nif (condition) {\n    // 条件为真时执行\n} else {\n    // 条件为假时执行\n}",
                    "// 函数定义\nint myFunction(int param1, int param2) {\n    // 函数体\n    return result;\n}"
            };
        } else {
            titles = new String[]{"基础函数", "循环结构", "条件判断", "函数定义"};
            snippets = new String[]{
                    "-- 函数框架\nfunction main()\n    -- 在此处编写代码\nend",
                    "-- 循环示例\nfor i = 1, 10 do\n    print(i)\nend",
                    "-- 条件判断\nif condition then\n    -- 条件为真时执行\nelse\n    -- 条件为假时执行\nend",
                    "-- 函数定义\nlocal function myFunction(param1, param2)\n    -- 函数体\n    return result\nend"
            };
        }

        new SheetBuilder(this)
                .setTitle("插入代码片段")
                .setItems(titles,
                        (dialog, which) -> {
                            int position = codeEditText.getSelectionStart();
                            codeEditText.getText().insert(position, snippets[which]);
                        })
                .show();
    }
}
