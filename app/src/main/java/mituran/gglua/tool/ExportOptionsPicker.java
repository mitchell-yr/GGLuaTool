package mituran.gglua.tool;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Consumer;
import mituran.gglua.tool.LuaEncryptionModule.EncryptionOption;
import mituran.gglua.tool.LuaEncryptionModule.Group;

/** 本页在副本上编辑，只有“完成”回传本次导出选择。 */
final class ExportOptionsPicker extends Dialog {
    private final ExportProfiles profiles;
    private final Consumer<EnumSet<EncryptionOption>> onApply;
    private final EnumSet<EncryptionOption> selected;
    private final EnumSet<Group> collapsed = EnumSet.noneOf(Group.class);
    private final OptionsAdapter adapter = new OptionsAdapter();
    private EditText search;
    private CheckBox selectedOnly;
    private TextView apply;
    private TextView empty;
    private ListView list;

    ExportOptionsPicker(Context context, ExportProfiles profiles, EnumSet<EncryptionOption> initial,
                        Consumer<EnumSet<EncryptionOption>> onApply) {
        super(context, R.style.BlueprintDialog);
        this.profiles = profiles;
        this.onApply = onApply;
        selected = initial.clone();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_export_options_picker);
        SheetBuilder.position(this, true);
        search = findViewById(R.id.option_search);
        selectedOnly = findViewById(R.id.selected_only);
        apply = findViewById(R.id.apply_options);
        empty = findViewById(R.id.options_empty);
        list = findViewById(R.id.encryption_options_list);
        list.setEmptyView(empty);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            Object row = adapter.getItem(position);
            if (row instanceof Group group) {
                if (!collapsed.remove(group)) collapsed.add(group);
            } else if (row instanceof EncryptionOption option && option.isAvailable()) {
                ExportOptions.toggle(selected, option);
            }
            refresh(false);
        });
        View clear = findViewById(R.id.clear_option_search);
        clear.setOnClickListener(v -> search.setText(""));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                clear.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
                refresh(true);
            }
        });
        selectedOnly.setOnCheckedChangeListener((button, checked) -> refresh(true));
        findViewById(R.id.option_profiles).setOnClickListener(v ->
                profiles.show(getContext(), selected, this::replace));
        findViewById(R.id.reset_options).setOnClickListener(v -> replace(ExportOptions.defaults()));
        apply.setOnClickListener(v -> {
            onApply.accept(selected.clone());
            dismiss();
        });
        refresh(true);
    }

    private void replace(EnumSet<EncryptionOption> options) {
        selected.clear();
        selected.addAll(options);
        collapsed.clear();
        selectedOnly.setChecked(false);
        search.setText("");
        refresh(true);
    }

    private boolean filtering() {
        return selectedOnly.isChecked() || !search.getText().toString().trim().isEmpty();
    }

    private void refresh(boolean scrollToTop) {
        apply.setText("完成 · 已选 " + selected.size() + " 项");
        apply.setEnabled(!selected.isEmpty());
        apply.setAlpha(apply.isEnabled() ? 1f : .45f);
        empty.setText(selectedOnly.isChecked()
                ? selected.isEmpty() ? "还未选择选项，请取消「只看已选」" : "已选项中没有匹配结果"
                : "没有匹配的选项，请换个关键词");
        adapter.rebuild();
        if (scrollToTop) list.setSelection(0);
    }

    private final class OptionsAdapter extends BaseAdapter {
        private final List<Object> rows = new ArrayList<>();

        void rebuild() {
            rows.clear();
            for (Group group : Group.values()) {
                List<EncryptionOption> matches = ExportOptions.filter(group, search.getText().toString(),
                        selectedOnly.isChecked(), selected);
                if (matches.isEmpty()) continue;
                rows.add(group);
                // 搜索和只看已选时临时展开，清除筛选后恢复原来的折叠状态。
                if (filtering() || !collapsed.contains(group)) rows.addAll(matches);
            }
            notifyDataSetChanged();
        }

        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) { return getItem(position) instanceof Group ? 0 : 1; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int position) {
            Object row = getItem(position);
            return row instanceof EncryptionOption option ? option.isAvailable() : !filtering();
        }

        @Override public View getView(int position, View view, ViewGroup parent) {
            Context context = getContext();
            Object row = getItem(position);
            if (row instanceof Group group) {
                TextView heading = (TextView) view;
                if (heading == null) {
                    heading = new TextView(context);
                    heading.setGravity(Gravity.CENTER_VERTICAL);
                    heading.setTypeface(Typeface.DEFAULT_BOLD);
                    heading.setTextColor(context.getColor(R.color.accent_blue));
                    heading.setBackgroundResource(R.color.blue_wash);
                    heading.setTextSize(14);
                    heading.setAccessibilityHeading(true);
                    int gap = SheetBuilder.px(context, 20);
                    heading.setPadding(gap, 0, gap, 0);
                    heading.setMinHeight(SheetBuilder.px(context, 48));
                }
                int total = 0, count = 0;
                for (EncryptionOption option : EncryptionOption.values()) {
                    if (option.group != group || !option.isAvailable()) continue;
                    total++;
                    if (selected.contains(option)) count++;
                }
                heading.setText(group.title + "   " + count + " / " + total);
                int arrow = filtering() ? 0 : collapsed.contains(group)
                        ? R.drawable.bp_chevronright : R.drawable.bp_chevrondown;
                heading.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, arrow, 0);
                return heading;
            }
            EncryptionOption option = (EncryptionOption) row;
            if (view == null) view = getLayoutInflater().inflate(R.layout.row_export_option, parent, false);
            TextView title = view.findViewById(R.id.option_title);
            TextView note = view.findViewById(R.id.option_description);
            CheckBox check = view.findViewById(R.id.option_checked);
            title.setText(option.getName());
            title.setTextColor(context.getColor(option.isAvailable() ? R.color.ink : R.color.muted));
            note.setText(selected.contains(EncryptionOption.LOCAL_VM) && option != EncryptionOption.LOCAL_VM
                    && option.isAvailable() ? "选择此项将退出本地 VM 保护。" + option.getDescription()
                    : option.getDescription());
            check.setEnabled(option.isAvailable());
            check.setAlpha(option.isAvailable() ? 1f : .3f);
            check.setChecked(selected.contains(option));
            check.setContentDescription(option.getName());
            return view;
        }
    }
}
