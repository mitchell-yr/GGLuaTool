package mituran.gglua.tool;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckedTextView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import java.util.ArrayList;

/** Shared sheet for app actions, choices and confirmations. Keeps AlertDialog callbacks intact. */
public final class SheetBuilder extends AlertDialog.Builder {
    private boolean cancellable = true;
    private boolean fullScreen;
    private boolean destructive;
    private int[] icons;

    public SheetBuilder(Context context) {
        super(context, R.style.BlueprintDialog);
    }

    public SheetBuilder fullScreen() { fullScreen = true; return this; }
    public SheetBuilder destructive() { destructive = true; return this; }
    public SheetBuilder icons(int... ids) { icons = ids; return this; }

    @Override public SheetBuilder setCancelable(boolean value) {
        cancellable = value;
        super.setCancelable(value);
        return this;
    }

    @Override public SheetBuilder setItems(CharSequence[] labels, DialogInterface.OnClickListener listener) {
        setAdapter(new Options(getContext(), labels, false, icons), listener);
        return this;
    }

    @Override public SheetBuilder setSingleChoiceItems(CharSequence[] labels, int selected,
                                                        DialogInterface.OnClickListener listener) {
        super.setSingleChoiceItems(new Options(getContext(), labels, true, null), selected, listener);
        return this;
    }

    @Override public AlertDialog create() {
        AlertDialog dialog = super.create();
        dialog.setOnShowListener(d -> {
            position(dialog, fullScreen);
            View close = dialog.findViewById(R.id.sheet_close);
            if (close != null) {
                close.setVisibility(cancellable ? View.VISIBLE : View.GONE);
                close.setOnClickListener(v -> dialog.cancel());
            }
            View grip = dialog.findViewById(R.id.sheet_grip);
            if (grip != null && fullScreen) grip.setVisibility(View.GONE);
            ListView list = dialog.getListView();
            if (list != null) {
                list.setDivider(new ColorDrawable(getContext().getColor(R.color.hairline)));
                list.setDividerHeight(1);
                list.setPadding(px(getContext(), 20), 0, px(getContext(), 20), px(getContext(), 8));
                list.setClipToPadding(false);
            }
            Button primary = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
            if (primary != null && (destructive || primary.getText().toString().matches("^(删除|清空|覆盖).*"))) primary.setBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(getContext().getColor(R.color.bp_danger)));
            Button neutral = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
            if (neutral != null && neutral.getVisibility() == View.VISIBLE && primary != null &&
                    primary.getVisibility() == View.VISIBLE) {
                LinearLayout bar = dialog.findViewById(R.id.buttonPanel);
                bar.setOrientation(LinearLayout.VERTICAL);
                bar.setMinimumHeight(px(getContext(), 182));
                for (int i = 0; i < bar.getChildCount(); i++) {
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.topMargin = px(getContext(), 3);
                    bar.getChildAt(i).setLayoutParams(lp);
                }
            }
        });
        return dialog;
    }

    static int px(Context context, int dp) {
        return Math.round(context.getResources().getDisplayMetrics().density * dp);
    }

    public static void position(Dialog dialog, boolean fullScreen) {
        Window w = dialog.getWindow();
        if (w == null) return;
        Context c = dialog.getContext();
        int width = c.getResources().getDisplayMetrics().widthPixels;
        w.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        w.setDimAmount(.32f);
        w.setBackgroundDrawableResource(fullScreen ? R.color.white : R.drawable.bp_sheet);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        w.setLayout(fullScreen || width <= px(c, 600) ? -1 : px(c, 560), fullScreen ? -1 : -2);
        View close = dialog.findViewById(R.id.sheet_close);
        if (close != null) close.setOnClickListener(v -> dialog.cancel());
    }

    private static final class Options extends ArrayAdapter<CharSequence> {
        final boolean radio;
        final int[] icons;
        Options(Context c, CharSequence[] entries, boolean radio, int[] icons) {
            super(c, radio ? R.layout.bp_choice : R.layout.bp_action, entries);
            this.radio = radio;
            this.icons = icons;
        }
        @Override public View getView(int position, View reuse, ViewGroup parent) {
            TextView label = (TextView) super.getView(position, reuse, parent);
            if (!radio) {
                boolean danger = label.getText().toString().startsWith("删除") || label.getText().toString().startsWith("清空");
                label.setTextColor(getContext().getColor(danger ? R.color.bp_danger : R.color.ink));
                int icon = icons != null && position < icons.length ? icons[position] : 0;
                if (icon == 0) icon = menuIcon(label.getText().toString());
                label.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, R.drawable.bp_chevronright, 0);
            }
            return label;
        }
    }

    public static void chooseTemplate(Context context, String language, String[] labels,
                                      java.util.function.BiConsumer<Integer, Boolean> insert) {
        if (labels.length == 0) return;
        View form = android.view.LayoutInflater.from(context).inflate(R.layout.bp_template_import, null);
        ((TextView) form.findViewById(R.id.template_language_hint)).setText("仅显示 " + language + " 模板");
        android.widget.RadioGroup choices = form.findViewById(R.id.import_templates);
        for (int i = 0; i < labels.length; i++) {
            android.widget.RadioButton choice = new android.widget.RadioButton(context);
            choice.setId(View.generateViewId());
            choice.setTag(i);
            choice.setText(labels[i]);
            choice.setTextSize(16);
            choice.setTextColor(context.getColor(R.color.ink));
            choice.setMinimumHeight(px(context, 50));
            choices.addView(choice);
        }
        choices.check(choices.getChildAt(0).getId());
        android.widget.RadioGroup position = form.findViewById(R.id.import_position);
        position.check(R.id.at_cursor);
        new SheetBuilder(context).setTitle("导入模板").setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton("插入模板", (dialog, which) -> {
                    View selected = choices.findViewById(choices.getCheckedRadioButtonId());
                    if (selected != null) insert.accept((Integer) selected.getTag(),
                            position.getCheckedRadioButtonId() == R.id.at_cursor);
                }).show();
    }

    private static int menuIcon(String name) {
        if (name.contains("备份")) return R.drawable.bp_history;
        if (name.startsWith("导入")) return R.drawable.bp_fileinput;
        if (name.startsWith("导出")) return R.drawable.bp_fileoutput;
        if (name.contains("保存") || name.startsWith("另存")) return R.drawable.bp_save;
        if (name.startsWith("删除") || name.startsWith("清空")) return R.drawable.bp_trash2;
        if (name.startsWith("运行")) return R.drawable.bp_play;
        if (name.startsWith("预览")) return R.drawable.bp_eye;
        if (name.startsWith("复制")) return R.drawable.bp_copy;
        if (name.startsWith("关于")) return R.drawable.bp_info;
        if (name.endsWith("设置")) return R.drawable.bp_settings2;
        return 0;
    }

    /** Uses the existing MenuItems, including nested editor settings. */
    public static final class MenuSheet extends PopupMenu {
        private final Context context;
        private final String title;
        private OnMenuItemClickListener listener;
        public MenuSheet(Context context, View anchor, String title) {
            super(context, anchor);
            this.context = context;
            this.title = title;
        }
        @Override public void setOnMenuItemClickListener(OnMenuItemClickListener listener) {
            this.listener = listener;
        }
        @Override public void show() { open(getMenu(), title); }
        private void open(Menu menu, CharSequence title) {
            ArrayList<MenuItem> items = new ArrayList<>();
            for (int i=0; i<menu.size(); i++) if (menu.getItem(i).isVisible()) items.add(menu.getItem(i));
            CharSequence[] labels = new CharSequence[items.size()];
            for (int i=0; i<items.size(); i++) labels[i] = items.get(i).getTitle();
            new SheetBuilder(context).setTitle(title).setItems(labels, (dialog, index) -> {
                MenuItem item = items.get(index);
                if (!item.isEnabled()) return;
                if (item.hasSubMenu()) open(item.getSubMenu(), item.getTitle());
                else if (listener != null) listener.onMenuItemClick(item);
            }).show();
        }
    }
}
