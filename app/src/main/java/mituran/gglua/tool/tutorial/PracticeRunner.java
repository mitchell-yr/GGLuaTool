package mituran.gglua.tool.tutorial;

import android.graphics.Rect;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import mituran.gglua.tool.R;

/** Controls one editable example. Only a tap on Run starts a new session. */
final class PracticeRunner {
    static final class Draft {
        final String example;
        String code, output;
        boolean error;

        Draft(String example) {
            this.example = code = example;
        }
    }

    final View panel;
    final EditText editor;
    private final TextView status, output;
    private final Button run;
    private final Draft draft;
    private PracticeSession session;

    PracticeRunner(MarkdownPreview parent, Draft draft) {
        this.draft = draft;
        panel = LayoutInflater.from(parent.getContext()).inflate(R.layout.markdown_runner, parent, false);
        parent.addView(panel);
        editor = panel.findViewById(R.id.practice_source);
        output = panel.findViewById(R.id.practice_output);
        status = panel.findViewById(R.id.practice_status);
        run = panel.findViewById(R.id.practice_run);
        editor.setText(draft.code);
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                draft.code = s.toString();
                clear();
            }
        });
        panel.findViewById(R.id.practice_reset).setOnClickListener(v -> editor.setText(draft.example));
        run.setOnClickListener(v -> {
            if (session != null) {
                stop();
                return;
            }
            parent.stop();
            editor.clearFocus();
            panel.getContext().getSystemService(InputMethodManager.class)
                    .hideSoftInputFromWindow(editor.getWindowToken(), 0);
            String error = PracticeLua.inputError(draft.code);
            if (error != null) {
                finish(error, true);
                return;
            }
            draft.output = null;
            session = new PracticeSession(parent.getContext());
            update();
            session.start(draft.code, this::finish);
        });
        update();
    }

    private void clear() {
        if (session != null) session.cancel();
        session = null;
        draft.output = null;
        update();
    }

    void stop() {
        if (session == null) return;
        session.cancel();
        session = null;
        draft.output = "已停止运行";
        draft.error = false;
        update();
    }

    private void finish(String result, boolean error) {
        session = null;
        draft.output = result;
        draft.error = error;
        update();
        output.post(() -> {
            // Keep the controls and the first lines visible even for long output.
            if (output.isShown()) output.requestRectangleOnScreen(
                    new Rect(0, -run.getHeight(), output.getWidth(),
                            Math.min(output.getHeight(), output.getLineHeight() * 4)));
        });
    }

    private void update() {
        boolean running = session != null;
        boolean hasOutput = draft.output != null;
        boolean failed = hasOutput && draft.error;
        run.setText(running ? "停止" : "运行");
        status.setText(running ? "正在运行…" : !hasOutput ? "本地练习 · 限时 3 秒"
                : failed ? "运行出错" : "运行结果");
        status.setTextColor(panel.getContext().getColor(failed ? R.color.bp_danger : R.color.muted));
        output.setVisibility(hasOutput ? View.VISIBLE : View.GONE);
        output.setTextColor(panel.getContext().getColor(failed ? R.color.bp_danger : R.color.ink));
        output.setText(draft.output);
    }
}
