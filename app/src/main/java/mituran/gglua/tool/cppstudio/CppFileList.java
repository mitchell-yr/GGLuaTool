package mituran.gglua.tool.cppstudio;

import android.annotation.SuppressLint;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import mituran.gglua.tool.R;

/** A shared, filterable index for the source and output tabs. */
final class CppFileList extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    private enum Group {
        MODULE("模块", "新建模块"), HEADER("头文件", "新建头文件"), OUTPUT("动态库", "导入 SO");
        final String title, action;
        Group(String title, String action) { this.title = title; this.action = action; }
    }

    private static final int SECTION = 0, FILE = 1, EMPTY = 2;
    private final CppProjectActivity host;
    private final CppProject project;
    private final List<Item> rows = new ArrayList<>();
    private final List<String> headers = new ArrayList<>();
    private final Map<String, String> states = new HashMap<>();
    private CppBuildInputs.Status inputs;
    private boolean checkingHeaders;
    private final boolean[] folded = new boolean[Group.values().length];
    private String headerError, activeId, query = "";
    private boolean busy, artifacts, searching;
    private int plugin;

    private static final class Item {
        final int type;
        final Group group;
        final CppProject.Module module;
        final String label;
        boolean first, last;

        Item(int type, Group group, CppProject.Module module, String label) {
            this.type = type;
            this.group = group;
            this.module = module;
            this.label = label;
        }
    }

    CppFileList(CppProjectActivity host, CppProject project) {
        this.host = host;
        this.project = project;
    }

    void refresh(String activeId, boolean busy, int plugin) {
        this.activeId = activeId;
        this.busy = busy;
        this.plugin = plugin;
        states.clear();
        headers.clear();
        headerError = null;
        File[] current = null;
        try {
            current = project.headerFiles();
            for (File header : current) {
                headers.add(project.includeDir.toPath().relativize(header.toPath()).toString()
                        .replace(File.separatorChar, '/'));
            }
        } catch (IOException e) {
            headerError = "无法读取头文件：" + e.getMessage();
        }
        inputs = new CppBuildInputs.Status(current);
        checkingHeaders = false;
        for (CppProject.Module module : project.modules) {
            if (!module.sourceSha256.startsWith(CppBuildInputs.PREFIX)) continue;
            checkingHeaders = true;
            CppBuildInputs.Status snapshot = inputs;
            new Thread(() -> {
                snapshot.readHeaders(project);
                host.runOnUiThread(() -> {
                    if (snapshot != inputs || host.isDestroyed() || host.isFinishing()) return;
                    checkingHeaders = false;
                    rebuild();
                });
            }, "cpp-check-headers").start();
            break;
        }
        rebuild();
    }

    void filter(boolean artifacts, boolean searching, String text) {
        this.artifacts = artifacts;
        this.searching = searching;
        query = text.trim().toLowerCase(Locale.ROOT);
        rebuild();
    }

    int reveal(String key) {
        folded[key.startsWith("include/") ? Group.HEADER.ordinal() : Group.MODULE.ordinal()] = false;
        rebuild();
        for (int i = 0; i < rows.size(); i++) {
            Item row = rows.get(i);
            if (row.type == FILE && key.equals(row.module != null ? row.module.id : "include/" + row.label)) return i;
        }
        return -1;
    }

    private boolean matches(String value) {
        return query.isEmpty() || value.toLowerCase(Locale.ROOT).contains(query);
    }

    @SuppressLint("NotifyDataSetChanged")
    private void rebuild() {
        rows.clear();
        if (!artifacts || searching) {
            List<Item> modules = new ArrayList<>();
            for (CppProject.Module m : project.modules) {
                String path = m.hasSource() ? "src/" + m.source : m.artifactName();
                if (matches(m.name) || matches(path)) modules.add(new Item(FILE, Group.MODULE, m, path));
            }
            section(Group.MODULE, modules, "还没有模块，点「新建模块」开始编写。");
            List<Item> files = new ArrayList<>();
            for (String path : headers) {
                if (matches("include/" + path)) files.add(new Item(FILE, Group.HEADER, null, path));
            }
            section(Group.HEADER, files, headerError == null ? "新建的头文件可在多个模块中使用。" : headerError);
        }
        if (artifacts || searching) {
            List<Item> outputs = new ArrayList<>();
            for (CppProject.Module m : project.modules) {
                if ((matches(m.name) || matches("artifacts/" + m.artifactName())) && project.artifact(m).length() > 0)
                    outputs.add(new Item(FILE, Group.OUTPUT, m, m.artifactName()));
            }
            section(Group.OUTPUT, outputs, "暂无动态库\n编译模块或导入 SO 后，文件会显示在这里。");
        }
        if (rows.isEmpty()) rows.add(new Item(EMPTY, null, null, "未找到匹配项\n试试模块名或文件名"));
        notifyDataSetChanged();
    }

    private void section(Group group, List<Item> items, String empty) {
        if (searching && items.isEmpty()) return;
        rows.add(new Item(SECTION, group, null, group.title + "  " + items.size()));
        if (!searching && folded[group.ordinal()]) return;
        if (items.isEmpty()) items.add(new Item(EMPTY, group, null, empty));
        items.get(0).first = true;
        items.get(items.size() - 1).last = true;
        rows.addAll(items);
    }

    @Override public int getItemCount() { return rows.size(); }
    @Override public int getItemViewType(int position) { return rows.get(position).type; }

    @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        if (type == EMPTY) {
            TextView hint = CppUi.text(host, "", 14, CppUi.MUTED, false);
            hint.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            hint.setPadding(dp(18), dp(28), dp(18), dp(28));
            hint.setGravity(Gravity.CENTER);
            hint.setLineSpacing(dp(5), 1);
            return new RecyclerView.ViewHolder(hint) {};
        }
        View view = LayoutInflater.from(host).inflate(type == SECTION
                ? R.layout.cpp_file_section : R.layout.cpp_file_row, parent, false);
        return type == SECTION ? new RecyclerView.ViewHolder(view) {} : new FileHolder(view);
    }

    @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Item item = rows.get(position);
        View v = holder.itemView;
        if (item.type == SECTION) {
            bindSection(v, item);
            return;
        }
        float a = item.first ? dp(15) : 0, b = item.last ? dp(15) : 0;
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(item.group == null ? Color.TRANSPARENT : Color.WHITE);
        surface.setCornerRadii(new float[]{a,a,a,a,b,b,b,b});
        v.setBackground(surface);
        if (item.last) v.setForeground(null);
        else {
            android.graphics.drawable.ShapeDrawable rule = new android.graphics.drawable.ShapeDrawable();
            rule.getPaint().setColor(0xffe3e9f2);
            rule.setIntrinsicHeight(Math.max(1, dp(1) / 2));
            v.setForegroundGravity(Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
            v.setForeground(new android.graphics.drawable.InsetDrawable(rule, dp(62), 0, dp(12), 0));
        }
        if (item.type == EMPTY) {
            ((TextView) v).setText(item.label);
        } else {
            ((FileHolder) holder).bind(item);
        }
    }

    private void bindSection(View v, Item item) {
        Group g = item.group;
        TextView label = v.findViewById(R.id.cpp_section_name);
        TextView action = v.findViewById(R.id.cpp_section_action);
        SpannableString title = new SpannableString(item.label);
        title.setSpan(new ForegroundColorSpan(CppUi.MUTED), g.title.length(), title.length(), 0);
        label.setText(title);
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(searching ? 0 :
                folded[g.ordinal()] ? R.drawable.bp_chevronright : R.drawable.bp_chevrondown, 0, 0, 0);
        label.setOnClickListener(view -> {
            folded[g.ordinal()] = !folded[g.ordinal()];
            rebuild();
        });
        label.setClickable(!searching);
        action.setVisibility(searching ? View.GONE : View.VISIBLE);
        action.setText(g.action);
        action.setCompoundDrawablesRelativeWithIntrinsicBounds(
                g == Group.OUTPUT ? R.drawable.bp_fileinput : R.drawable.bp_plus, 0, 0, 0);
        action.setOnClickListener(view -> {
            if (g == Group.MODULE) host.addSourceModule();
            else if (g == Group.HEADER) host.createHeader();
            else host.importLibrary();
        });
        enable(action, !busy);
    }

    private int dp(int value) { return CppUi.dp(host, value); }

    static void enable(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : 0.45f);
    }

    static void dot(TextView text, int color) {
        GradientDrawable mark = new GradientDrawable();
        mark.setShape(GradientDrawable.OVAL);
        mark.setColor(color);
        int size = CppUi.dp(text.getContext(), 7);
        mark.setBounds(0, 0, size, size);
        text.setCompoundDrawablesRelative(mark, null, null, null);
    }

    private final class FileHolder extends RecyclerView.ViewHolder {
        final TextView title, path, state, kind, action;
        final ImageButton more;
        final View open;
        FileHolder(View row) {
            super(row);
            open = row.findViewById(R.id.cpp_open_file);
            kind = row.findViewById(R.id.cpp_file_kind);
            title = row.findViewById(R.id.cpp_file_title);
            path = row.findViewById(R.id.cpp_file_path);
            state = row.findViewById(R.id.cpp_file_state);
            action = row.findViewById(R.id.cpp_file_action);
            more = row.findViewById(R.id.cpp_file_more);
        }

        void bind(Item row) {
            CppProject.Module m = row.module;
            boolean header = row.group == Group.HEADER, output = row.group == Group.OUTPUT;
            boolean module = !header && !output;
            boolean binary = output || (module && !m.hasSource());
            int tint = header ? 0xff007868 : binary ? 0xff7044bc : CppUi.ACCENT;
            kind.setText(header ? "H" : binary ? "SO" : "C++");
            kind.setTextColor(tint);
            kind.setBackgroundTintList(ColorStateList.valueOf(tint));
            String name = header ? new File(row.label).getName() : m.name;
            title.setText(name);
            path.setText(header ? "include/" + row.label : row.label);
            state.setVisibility(header ? View.GONE : View.VISIBLE);
            action.setVisibility(module ? View.VISIBLE : View.GONE);
            more.setImageResource(module ? R.drawable.bp_ellipsis : header
                    ? R.drawable.bp_pencil : R.drawable.bp_chevronright);
            more.setColorFilter(module ? CppUi.MUTED : header ? CppUi.ACCENT : CppUi.MUTED);
            more.setVisibility(View.VISIBLE);
            more.setContentDescription((module ? "管理模块 " : header ? "编辑头文件 " : "产物详情 ") + name);
            View.OnClickListener show = v -> {
                if (header) host.editHeader(row.label);
                else if (output) host.showDetails(m);
                else if (m.hasSource()) host.editModule(m);
                else host.showDetails(m);
            };
            open.setOnClickListener(show);
            more.setOnClickListener(module ? v -> host.moduleActions(m) : show);
            enable(more, !busy || output);
            open.setEnabled(!busy || output);
            state.setOnClickListener(null);
            state.setClickable(false);
            if (header) return;

            boolean active = m.id.equals(activeId);
            String value = checkingHeaders && m.sourceSha256.startsWith(CppBuildInputs.PREFIX)
                    ? "正在校验头文件…" : states.computeIfAbsent(m.id, id -> m.state(project, inputs));
            int color = value.contains("失败") ? CppUi.ERROR : value.startsWith("已") ? CppUi.OK
                    : value.equals("等待编译") ? CppUi.MUTED : CppUi.WARN;
            if (active && !output) { value = "编译中…"; color = CppUi.ACCENT; }
            if (output) value = CppProjectActivity.human(project.artifact(m).length()) + "  ·  " + value;
            state.setText(value);
            state.setTextColor(color);
            dot(state, color);
            if (output) return;
            if (!active && !m.buildError.isEmpty()) {
                state.setText(host.getString(R.string.cpp_ui_failure_detail, value));
                state.setOnClickListener(v -> host.showDetails(m));
            }

            action.setBackgroundResource(R.drawable.cpp_build_action);
            action.setPadding(dp(10), 0, dp(10), 0);
            androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(action, ColorStateList.valueOf(CppUi.ACCENT));
            action.setText(!m.hasSource() ? "关联" : active ? "日志" : "编译");
            action.setCompoundDrawablesRelativeWithIntrinsicBounds(!m.hasSource() ? 0 :
                    active ? R.drawable.bp_squareterminal : R.drawable.bp_hammer, 0, 0, 0);
            action.setContentDescription(action.getText() + " " + name);
            action.setOnClickListener(v -> host.moduleAction(m));
            enable(action, !busy || active);
            if (!busy && m.hasSource() && plugin != 2) action.setAlpha(.6f);
        }
    }
}
