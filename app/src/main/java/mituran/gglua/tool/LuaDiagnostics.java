package mituran.gglua.tool;

import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ClickableSpan;
import android.view.View;
import android.widget.TextView;

import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.rosemoe.sora.event.ContentChangeEvent;
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticDetail;
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticRegion;
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.style.DiagnosticIndicatorStyle;
import mituran.gglua.tool.luaTool.LuaSyntaxChecker;
import mituran.gglua.tool.luaTool.LuaSyntaxChecker.CheckResult;

final class LuaDiagnostics {
    private static final Pattern LOCATION = Pattern.compile("(?:code\\.lua|script(?:\\.lua)?|\\[string \"script(?:\\.lua)?\"\\]):(\\d+)(?=:|\\s|$)");
    private final CodeEditorLua activity;
    private final CodeEditor editor;
    private final TextView status;
    private final LuaSyntaxChecker checker = new LuaSyntaxChecker();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable check = () -> submit(false);
    private volatile int revision;
    private CheckResult result;
    private int errorStart = -1;
    private int errorEnd;

    LuaDiagnostics(CodeEditorLua activity, CodeEditor editor) {
        this.activity = activity;
        this.editor = editor;
        status = activity.findViewById(R.id.lua_issues);
        status.setOnClickListener(v -> show());
        editor.setDiagnosticIndicatorStyle(DiagnosticIndicatorStyle.WAVY_LINE);
        editor.subscribeAlways(ContentChangeEvent.class, event -> changed());
        editor.subscribeAlways(io.github.rosemoe.sora.event.ClickEvent.class, event -> {
            if (errorStart >= 0 && event.getIndex() >= errorStart && event.getIndex() < errorEnd) {
                android.widget.Toast.makeText(activity, result.getErrorMessage().split("\n", 2)[0],
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        changed();
    }

    private void changed() {
        revision++;
        result = null;
        errorStart = -1;
        status.setText("检查中");
        status.setTextColor(activity.getColor(R.color.muted));
        editor.setDiagnostics(null);
        editor.removeCallbacks(check);
        editor.postDelayedInLifecycle(check, 500);
    }

    void show() {
        if (result != null) display(result);
        else {
            editor.removeCallbacks(check);
            submit(true);
        }
    }

    private void submit(boolean dialog) {
        int expected = revision;
        String text = editor.getText().toString();
        if (worker.isShutdown()) return;
        worker.execute(() -> {
            if (expected != revision) return;
            CheckResult checked = text.trim().isEmpty() ? new CheckResult(true) : checker.checkSyntax(text);
            editor.postInLifecycle(() -> {
                if (expected != revision || activity.isFinishing() || activity.isDestroyed()) return;
                result = checked;
                status.setText(checked.isValid() ? "0 错误" : "1 错误");
                status.setTextColor(activity.getColor(checked.isValid() ? R.color.muted : R.color.bp_danger));
                if (!checked.isValid()) mark(checked);
                if (dialog) display(checked);
            });
        });
    }

    private void mark(CheckResult checked) {
        int line = Math.min(checked.getErrorLine(), editor.getLineCount()) - 1;
        if (line < 0 || editor.getText().length() == 0) return;
        while (line > 0 && editor.getText().getLineString(line).trim().isEmpty()) line--;
        int start = editor.getText().getCharIndex(line, 0);
        int end = start + editor.getText().getColumnCount(line);
        while (end > start && Character.isWhitespace(editor.getText().charAt(end - 1))) end--;
        if (start == end) return;
        // LuaJ reports a line and a nearby token, not a column. Avoid underlining the whole line.
        String raw = checked.getErrorMessage();
        Matcher near = Pattern.compile("near '([^']+)'").matcher(raw);
        int column = near.find() ? editor.getText().getLineString(line).lastIndexOf(near.group(1)) : -1;
        if (column >= 0) {
            start += column;
            end = start + near.group(1).length();
        } else {
            int token = end - 1;
            if (Character.isLetterOrDigit(editor.getText().charAt(token))) {
                while (token > start && Character.isJavaIdentifierPart(editor.getText().charAt(token - 1))) token--;
            }
            start = token;
        }
        errorStart = start;
        errorEnd = end;
        String message = checked.getErrorMessage();
        DiagnosticDetail detail = new DiagnosticDetail(message.split("\n", 2)[0], message, Collections.emptyList(), null);
        DiagnosticsContainer issues = new DiagnosticsContainer();
        issues.addDiagnostic(new DiagnosticRegion(start, end, DiagnosticRegion.SEVERITY_ERROR, 1, detail));
        editor.setDiagnostics(issues);
    }

    private void display(CheckResult checked) {
        LuaCheckResultDialog dialog = new LuaCheckResultDialog(activity);
        dialog.setOnJumpToErrorListener(this::jump);
        dialog.showResult(checked);
    }

    void jump(int oneBased) {
        if (oneBased < 1) return;
        int line = Math.min(oneBased, editor.getLineCount()) - 1;
        editor.requestFocus();
        editor.setSelection(line, 0);
        editor.ensurePositionVisible(line, 0);
    }

    SpannableStringBuilder link(CharSequence text) {
        SpannableStringBuilder output = new SpannableStringBuilder(text);
        Matcher matcher = LOCATION.matcher(text);
        while (matcher.find()) {
            if (matcher.group(1).length() > 9) continue;
            int line = Integer.parseInt(matcher.group(1));
            output.setSpan(new ClickableSpan() {
                @Override public void onClick(View view) {
                    activity.closeLog();
                    jump(line);
                }
            }, matcher.start(), matcher.end(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return output;
    }

    void close() {
        revision++;
        editor.removeCallbacks(check);
        worker.shutdownNow();
    }
}
