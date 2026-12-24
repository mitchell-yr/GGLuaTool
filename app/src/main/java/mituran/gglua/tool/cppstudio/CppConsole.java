package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import mituran.gglua.tool.R;

/** The output panel owns its scroll position independently of the project list. */
final class CppConsole {
    private final Activity host;
    private final View bar, copy, clear;
    private final ImageView toggle;
    private final TextView status, text, error;
    private final ScrollView scroll;

    CppConsole(Activity host, Bundle saved) {
        this.host = host;
        bar = host.findViewById(R.id.cpp_console_bar);
        copy = host.findViewById(R.id.cpp_console_copy);
        clear = host.findViewById(R.id.cpp_console_clear);
        toggle = host.findViewById(R.id.cpp_console_toggle);
        text = host.findViewById(R.id.cpp_console_text);
        scroll = host.findViewById(R.id.cpp_console_scroll);
        status = host.findViewById(R.id.cpp_console_state);
        error = host.findViewById(R.id.cpp_console_error);
        text.setSaveEnabled(false);
        bar.setOnClickListener(v -> expand(!expanded()));
        copy.setOnClickListener(v -> {
            ClipboardManager clipboard = host.getSystemService(ClipboardManager.class);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("构建日志", text.getText().toString()));
                Toast.makeText(host, "已复制日志", Toast.LENGTH_SHORT).show();
            }
        });
        clear.setOnClickListener(v -> {
            text.setText("");
            diagnostic("", null);
            status("", CppUi.MUTED);
            expand(false);
        });
        if (saved != null) {
            text.setText(saved.getString("output", ""));
            status(saved.getString("summary", ""), saved.getInt("summaryColor", CppUi.MUTED));
        }
        expand(saved != null && saved.getBoolean("console"));
    }

    void save(Bundle out) {
        out.putString("output", text.getText().toString());
        out.putString("summary", status.getText().toString());
        out.putInt("summaryColor", status.getCurrentTextColor());
        out.putBoolean("console", expanded());
    }

    private boolean expanded() { return scroll.getVisibility() == View.VISIBLE; }

    boolean collapse() {
        if (!expanded()) return false;
        expand(false);
        return true;
    }

    void expand(boolean visible) {
        scroll.setVisibility(visible ? View.VISIBLE : View.GONE);
        toggle.setImageResource(visible ? R.drawable.bp_chevrondown : R.drawable.bp_chevronup);
        bar.setContentDescription((visible ? "收起" : "展开") + "构建日志 " + status.getText());
        updateActions();
        if (visible) {
            resize();
            scroll.post(() -> scroll.scrollTo(0, text.getBottom()));
        }
    }

    void resize() {
        int available = host.getResources().getConfiguration().screenHeightDp;
        int height = Math.min(260, Math.min(available / 3, Math.max(88, available - 260)));
        scroll.getLayoutParams().height = CppUi.dp(host, height);
        scroll.requestLayout();
    }

    private void updateActions() {
        boolean actions = expanded() && text.length() > 0;
        copy.setVisibility(actions ? View.VISIBLE : View.GONE);
        clear.setVisibility(actions ? View.VISIBLE : View.GONE);
        error.setVisibility(expanded() && error.length() > 0 ? View.VISIBLE : View.GONE);
    }

    void status(String summary, int color) {
        status.setText(summary);
        status.setTextColor(color);
        bar.setContentDescription((expanded() ? "收起" : "展开") + "构建日志 " + summary);
    }

    void diagnostic(String label, View.OnClickListener jump) {
        error.setText(label);
        error.setOnClickListener(jump);
        updateActions();
    }

    void start(String first) {
        diagnostic("", null);
        text.setText("");
        status(first.trim(), CppUi.ACCENT);
        append(first);
    }

    void append(String line) {
        boolean atEnd = !scroll.canScrollVertically(1);
        if (text.length() + line.length() > 24000) {
            String all = text.getText().toString() + line;
            text.setText(all.substring(all.length() - 20000));
        } else {
            text.append(line);
        }
        updateActions();
        if (expanded() && atEnd) scroll.post(() -> scroll.scrollTo(0, text.getBottom()));
    }
}
