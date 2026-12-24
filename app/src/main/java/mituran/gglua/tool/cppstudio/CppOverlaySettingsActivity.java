package mituran.gglua.tool.cppstudio;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import mituran.gglua.tool.R;
import mituran.gglua.tool.SheetBuilder;

/**
 * Version 2 visual designer for one project's overlay preset.
 *
 * <p>Follows the updated C++ studio vocabulary (blue-grey canvas, white rounded
 * cards, cobalt selection, quiet captions) and separates the live preview from
 * two focused tabs: interface pages/widgets and appearance. All edits are held
 * in a draft; the project JSON changes only when the user saves.</p>
 */
public final class CppOverlaySettingsActivity extends AppCompatActivity {
    private static final String STATE_DRAFT = "overlayDraft";
    private static final String STATE_PAGE = "overlayPage";
    private static final String STATE_TAB = "overlayEditorTab";
    private static final int REQ_PICK_ICON = 181;
    private static final int TAB_INTERFACE = 0, TAB_APPEARANCE = 1;
    private static final int MAX_ICON_EDGE = 160;
    private static final int MAX_ICON_RESULT = CppOverlaySettings.MAX_IMAGE_BASE64;

    private File projectDir;
    private CppProject project;
    private CppOverlaySettings original;
    private CppOverlaySettings draft;
    private String projectName;
    private ScrollView mainScroll;
    private FrameLayout previewStage;
    private TextView previewModeHint;
    private LinearLayout previewBody;
    private TextView tabInterface, tabAppearance;
    private boolean previewExpanded;
    private int editorTab = TAB_INTERFACE;
    private int selectedPage;
    private boolean previewRunning;
    private final Map<String, String> previewValues = new LinkedHashMap<>();
    private String previewLastEvent = "";
    private final List<Runnable> choiceRefreshers = new ArrayList<>();
    private Bitmap cachedIcon;
    private String cachedIconSource = "";
    private int previewRequest;

    private interface ValueGetter { String get(); }
    private interface ValueSetter { void set(String value); }
    private interface NameSave { void save(String value) throws Exception; }

    private static final class Palette {
        final int card, accent, onAccent, text, muted, ok, error, track, control;

        Palette(int card, int accent, int onAccent, int text, int muted, int ok, int error, int track) {
            this.card = card;
            this.accent = accent;
            this.onAccent = onAccent;
            this.text = text;
            this.muted = muted;
            this.ok = ok;
            this.error = error;
            this.track = track;
            this.control = blend(card, accent, 0.18f);
        }

        static Palette of(String name) {
            if (CppOverlaySettings.AURORA.equals(name))
                return new Palette(0xFF10282B, 0xFF5EEAD4, 0xFF10282B, 0xFFE7FFFB, 0xFF9BC8C2,
                        0xFF86EFAC, 0xFFFB7185, 0xFF31575A);
            if (CppOverlaySettings.CONTRAST.equals(name))
                return new Palette(0xFF000000, 0xFFFFD400, 0xFF000000, 0xFFFFFFFF, 0xFFE0E0E0,
                        0xFF5CFF9D, 0xFFFF6B6B, 0xFF555555);
            if (CppOverlaySettings.DAYLIGHT.equals(name))
                return new Palette(0xFFF8FAFC, 0xFF0B5FFF, 0xFFFFFFFF, 0xFF0F172A, 0xFF475569,
                        0xFF047857, 0xFFB91C1C, 0xFFC4D3E3);
            return new Palette(0xFF121C2B, 0xFFFFB454, 0xFF121C2B, 0xFFE8F0FA, 0xFF94A3B8,
                    0xFF6EE7B7, 0xFFF87171, 0xFF3C4E63);
        }

        static int blend(int a, int b, float ratio) {
            int r = Math.round(((a >> 16) & 255) * (1 - ratio) + ((b >> 16) & 255) * ratio);
            int g = Math.round(((a >> 8) & 255) * (1 - ratio) + ((b >> 8) & 255) * ratio);
            int bl = Math.round((a & 255) * (1 - ratio) + (b & 255) * ratio);
            return 0xFF000000 | (r << 16) | (g << 8) | bl;
        }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String path = getIntent() == null ? null : getIntent().getStringExtra("path");
        if (path == null || path.isEmpty()) { finish(); return; }
        projectDir = new File(path);
        try {
            project = CppProject.open(projectDir);
            projectName = projectDir.getName();
            draft = project.overlay.copy().normalized();
            original = draft.copy();
            if (state != null) {
                String saved = state.getString(STATE_DRAFT);
                if (saved != null) draft = CppOverlaySettings.fromJson(new JSONObject(saved));
                selectedPage = state.getInt(STATE_PAGE, 0);
                editorTab = state.getInt(STATE_TAB, TAB_INTERFACE);
                previewExpanded = state.getBoolean("overlayPreviewExpanded", false);
            }
        } catch (Exception failure) {
            Toast.makeText(this, "无法读取悬浮窗样式：" + failure.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        selectedPage = Math.max(0, Math.min(draft.pages.size() - 1, selectedPage));
        rebuildScreen();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        try { state.putString(STATE_DRAFT, draft.normalized().toJson().toString()); }
        catch (Exception ignored) { }
        state.putInt(STATE_PAGE, selectedPage);
        state.putInt(STATE_TAB, editorTab);
        state.putBoolean("overlayPreviewExpanded", previewExpanded);
    }

    // ---- Page frame. -->

    private void rebuildScreen() { rebuildScreen(0, false); }

    private void rebuildPreservingScroll() {
        int y = mainScroll == null ? 0 : mainScroll.getScrollY();
        rebuildScreen(y, true);
    }

    private void rebuildScreen(int scrollY, boolean restore) {
        choiceRefreshers.clear();
        previewRequest++;
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(CppUi.BG);
        page.setFitsSystemWindows(true);

        page.addView(buildAppBar());
        page.addView(CppUi.divider(this));

        mainScroll = new ScrollView(this);
        mainScroll.setFillViewport(true);
        mainScroll.setClipToPadding(false);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(12), dp(14), dp(22));
        mainScroll.addView(content, new ViewGroup.LayoutParams(-1, -2));

        content.addView(buildPreviewCard(), CppUi.marginParams(-1, -2, 0, 0, 0, dp(11)));
        content.addView(buildEditorTabs(), CppUi.marginParams(-1, dp(46), 0, 0, 0, dp(11)));
        if (editorTab == TAB_INTERFACE) content.addView(buildInterfaceTab(), new LinearLayout.LayoutParams(-1, -2));
        else content.addView(buildAppearanceTab(), new LinearLayout.LayoutParams(-1, -2));

        page.addView(mainScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        page.addView(buildBottomBar());
        setContentView(page);
        refreshChoices();
        previewStage.post(new Runnable() {
            @Override public void run() { if (previewStage != null) renderPreview(); }
        });
        if (restore) mainScroll.post(new Runnable() {
            @Override public void run() { if (mainScroll != null) mainScroll.scrollTo(0, scrollY); }
        });
    }

    private View buildAppBar() {
        LinearLayout bar = CppUi.row(this);
        bar.setBackgroundColor(Color.WHITE);
        bar.setPadding(dp(5), dp(5), dp(8), dp(5));
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.bp_arrowleft);
        back.setColorFilter(CppUi.INK);
        back.setScaleType(ImageView.ScaleType.CENTER);
        back.setContentDescription("返回");
        back.setOnClickListener(v -> attemptClose());
        bar.addView(back, new LinearLayout.LayoutParams(dp(46), dp(48)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(3), 0, dp(6), 0);
        titles.addView(CppUi.text(this, "悬浮窗样式", 19, CppUi.INK, true));
        TextView subtitle = CppUi.text(this, projectName + "  ·  实时预览  ·  草稿", 11.5f, CppUi.MUTED, false);
        subtitle.setPadding(0, dp(1), 0, 0);
        titles.addView(subtitle);
        bar.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        TextView bindings = CppUi.text(this, "C++接口", 12.5f, CppUi.ACCENT, true);
        bindings.setGravity(Gravity.CENTER);
        bindings.setMinHeight(dp(44));
        bindings.setPadding(dp(9), 0, dp(9), 0);
        bindings.setContentDescription("预览并生成 C++ 控件绑定头文件");
        bindings.setOnClickListener(v -> showBindingsPreview());
        bar.addView(bindings, new LinearLayout.LayoutParams(-2, dp(44)));
        TextView save = CppUi.text(this, "保存", 14, CppUi.ACCENT, true);
        save.setGravity(Gravity.CENTER);
        save.setMinHeight(dp(44));
        save.setPadding(dp(14), 0, dp(12), 0);
        save.setBackground(press(rounded(Color.WHITE, dp(20), 0, 0), 0x22073FFD));
        save.setContentDescription("保存悬浮窗样式");
        save.setOnClickListener(v -> saveSettings());
        bar.addView(save, new LinearLayout.LayoutParams(-2, dp(44)));
        return bar;
    }

    private void showBindingsPreview() {
        final CppBindings.Result generated;
        final File target = new File(project.includeDir, CppBindings.FILE_NAME);
        final String previous;
        try {
            generated = CppBindings.generate(draft);
            previous = target.isFile() ? CppProject.readText(target) : null;
        } catch (Exception failure) {
            new AlertDialog.Builder(this).setTitle("无法生成 C++ 接口")
                    .setMessage(failure.getMessage()).setPositiveButton("知道了", null).show();
            return;
        }
        boolean same = generated.content.equals(previous);
        String summary = (previous == null ? "将新增" : same ? "内容已是最新" : "将更新")
                + " include/" + CppBindings.FILE_NAME + "\n\n"
                + "包含 " + generated.controls + " 个交互控件的 ID、事件名和适用的单选值。"
                + " 页面与控件按样式中的顺序生成，保留原始字符串。\n\n"
                + (previous == null ? "当前没有文件会被覆盖。"
                : same ? "文件内容与当前草稿一致，不需要写入。"
                : "差异摘要：" + CppBindings.diffSummary(previous, generated.content)
                        + "。确认后将以临时文件安全替换，其他源码不会改动。")
                + "\n\n头文件显式加入后，编译源码可写 #include \"ggui_bindings.h\"。";
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("生成 C++ 控件接口")
                .setMessage(summary).setNegativeButton("取消", null)
                .setPositiveButton(same ? "打开文件" : previous == null ? "生成文件" : "确认更新", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!same) {
                try {
                    CppBindings.write(target, generated);
                } catch (Exception failure) {
                    new AlertDialog.Builder(this).setTitle("保存失败")
                            .setMessage("原文件保持不变。\n" + failure.getMessage())
                            .setPositiveButton("知道了", null).show();
                    return;
                }
                toast("已生成 include/" + CppBindings.FILE_NAME);
            }
            dialog.dismiss();
            Intent intent = new Intent(this, CppSourceEditorActivity.class)
                    .putExtra("project", projectDir.getAbsolutePath())
                    .putExtra("relative", "include/" + CppBindings.FILE_NAME)
                    .putExtra("title", CppBindings.FILE_NAME);
            startActivity(intent);
        }));
        dialog.show();
    }

    private View buildBottomBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.WHITE);
        bar.setPadding(dp(14), dp(9), dp(14), dp(9));
        bar.setElevation(dp(6));
        TextView reset = compactButton("恢复推荐默认", false);
        reset.setContentDescription("恢复推荐默认");
        reset.setOnClickListener(v -> confirmReset());
        bar.addView(reset, new LinearLayout.LayoutParams(0, dp(46), 1));
        TextView save = compactButton("保存方案", true);
        save.setContentDescription("保存方案");
        save.setOnClickListener(v -> saveSettings());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(46), 1.25f);
        sp.leftMargin = dp(9);
        bar.addView(save, sp);
        return bar;
    }

    private TextView compactButton(String label, boolean primary) {
        TextView button = CppUi.text(this, label, 13, primary ? Color.WHITE : CppUi.ACCENT, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(44));
        button.setClickable(true);
        Drawable background = rounded(primary ? CppUi.ACCENT : Color.WHITE, dp(12),
                primary ? 0 : CppUi.LINE, dp(1));
        button.setBackground(press(background, primary ? 0x33FFFFFF : 0x22073FFD));
        return button;
    }

    // ---- Live preview. -->

    private LinearLayout buildPreviewCard() {
        LinearLayout card = CppUi.card(this);
        LinearLayout head = CppUi.row(this);
        head.addView(CppUi.text(this, "实时预览", 15, CppUi.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1));
        TextView draftBadge = CppUi.text(this, "草稿", 10.5f, CppUi.ACCENT, true);
        draftBadge.setGravity(Gravity.CENTER);
        draftBadge.setPadding(dp(9), dp(3), dp(9), dp(3));
        draftBadge.setBackground(rounded(CppUi.SOFT, dp(10), 0, 0));
        LinearLayout.LayoutParams badge = new LinearLayout.LayoutParams(-2, -2);
        badge.rightMargin = dp(8);
        head.addView(draftBadge, badge);
        final TextView iconMode = previewModeButton("图标");
        final TextView panelMode = previewModeButton("展开");
        iconMode.setOnClickListener(v -> { previewExpanded = false; renderPreview(); });
        panelMode.setOnClickListener(v -> { previewExpanded = true; renderPreview(); });
        head.addView(iconMode);
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(-2, dp(34));
        panelLp.leftMargin = dp(5);
        head.addView(panelMode, panelLp);
        card.addView(head);
        TextView hint = CppUi.text(this, "按实际 dp 绘制；控件只在本预览中响应，不会执行 C++。", 11, CppUi.MUTED, false);
        hint.setPadding(0, dp(4), 0, dp(8));
        card.addView(hint);
        previewStage = new FrameLayout(this);
        previewStage.setClipChildren(false);
        GradientDrawable stage = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(236, 242, 250), Color.rgb(220, 231, 245)});
        stage.setCornerRadius(dp(16));
        previewStage.setBackground(stage);
        card.addView(previewStage, new LinearLayout.LayoutParams(-1, dp(120)));
        previewModeHint = CppUi.text(this, "", 11, CppUi.MUTED, false);
        previewModeHint.setPadding(0, dp(7), 0, 0);
        card.addView(previewModeHint);
        choiceRefreshers.add(new Runnable() {
            @Override public void run() {
                stylePreviewMode(iconMode, !previewExpanded);
                stylePreviewMode(panelMode, previewExpanded);
            }
        });
        return card;
    }

    private TextView previewModeButton(String label) {
        TextView view = CppUi.text(this, label, 12, CppUi.ACCENT, true);
        view.setGravity(Gravity.CENTER);
        view.setMinWidth(dp(54));
        view.setMinHeight(dp(32));
        view.setPadding(dp(11), 0, dp(11), 0);
        view.setClickable(true);
        return view;
    }

    private void stylePreviewMode(TextView view, boolean selected) {
        view.setTextColor(selected ? Color.WHITE : CppUi.ACCENT);
        view.setBackground(rounded(selected ? CppUi.ACCENT : CppUi.SOFT, dp(11),
                selected ? 0 : Color.rgb(206, 218, 255), dp(1)));
    }

    private View buildEditorTabs() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setBackground(rounded(Color.rgb(232, 238, 248), dp(13), 0, 0));
        wrap.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabInterface = editorTabButton("界面与控件");
        tabAppearance = editorTabButton("外观与布局");
        tabInterface.setOnClickListener(v -> switchEditorTab(TAB_INTERFACE));
        tabAppearance.setOnClickListener(v -> switchEditorTab(TAB_APPEARANCE));
        wrap.addView(tabInterface, new LinearLayout.LayoutParams(0, dp(40), 1));
        wrap.addView(tabAppearance, new LinearLayout.LayoutParams(0, dp(40), 1));
        choiceRefreshers.add(new Runnable() {
            @Override public void run() {
                styleEditorTab(tabInterface, editorTab == TAB_INTERFACE);
                styleEditorTab(tabAppearance, editorTab == TAB_APPEARANCE);
            }
        });
        return wrap;
    }

    private TextView editorTabButton(String label) {
        TextView view = CppUi.text(this, label, 13, CppUi.MUTED, true);
        view.setGravity(Gravity.CENTER);
        view.setClickable(true);
        return view;
    }

    private void styleEditorTab(TextView view, boolean selected) {
        view.setTextColor(selected ? CppUi.INK : CppUi.MUTED);
        view.setBackground(selected ? rounded(Color.WHITE, dp(10), CppUi.LINE, dp(0.7f)) : null);
        view.setAlpha(selected ? 1f : .82f);
    }

    private void switchEditorTab(int tab) {
        if (editorTab == tab) return;
        editorTab = tab;
        // Keep the destination visibly useful: a tall expanded preview would
        // otherwise push the newly selected tab entirely below the fold.
        previewExpanded = false;
        rebuildScreen();
    }

    private void renderPreview() {
        if (previewStage == null) return;
        CppOverlaySettings value = draft.normalized();
        Palette palette = Palette.of(value.palette);
        previewStage.removeAllViews();
        int stageWidth = previewStage.getWidth();
        if (stageWidth <= 0) stageWidth = getResources().getDisplayMetrics().widthPixels - dp(28) - dp(32);
        String suffix = previewLastEvent.isEmpty() ? "" : "  ·  " + previewLastEvent;
        if (!previewExpanded) {
            previewModeHint.setText("图标态 · 48dp 徽标 / 56dp 触控热区 · 点击上方“展开”查看面板" + suffix);
            FrameLayout icon = previewBubble(value, palette, false);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(56), dp(56), anchorGravity(value));
            lp.setMargins(dp(10), dp(10), dp(10), dp(10));
            previewStage.addView(icon, lp);
            setPreviewHeight(dp(120));
        } else {
            previewModeHint.setText("展开态 · 拖标题栏移动，点标题栏折叠；松手/点按会发送事件" + suffix);
            int width = Math.min(dp(value.panelWidthDp()), Math.max(dp(220), stageWidth - dp(12)));
            LinearLayout panel = previewPanel(value, palette, width);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, -2, anchorGravity(value));
            lp.setMargins(dp(6), dp(6), dp(6), dp(6));
            previewStage.addView(panel, lp);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            setPreviewHeight(Math.max(dp(120), panel.getMeasuredHeight() + dp(16)));
        }
        refreshChoices();
    }

    private void setPreviewHeight(int height) {
        ViewGroup.LayoutParams params = previewStage.getLayoutParams();
        if (params != null && params.height != height) {
            params.height = height;
            previewStage.setLayoutParams(params);
        }
    }

    private int anchorGravity(CppOverlaySettings value) {
        int vertical = CppOverlaySettings.TOP_RIGHT.equals(value.anchor)
                || CppOverlaySettings.TOP_LEFT.equals(value.anchor) ? Gravity.TOP : Gravity.BOTTOM;
        int horizontal = CppOverlaySettings.TOP_RIGHT.equals(value.anchor)
                || CppOverlaySettings.BOTTOM_RIGHT.equals(value.anchor) ? Gravity.END : Gravity.START;
        return vertical | horizontal;
    }

    private FrameLayout previewBubble(CppOverlaySettings value, Palette palette, boolean running) {
        FrameLayout bubble = new FrameLayout(this);
        Bitmap bitmap = previewIconBitmap(value);
        if (bitmap != null) {
            ImageView image = new ImageView(this);
            image.setImageBitmap(bitmap);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setPadding(dp(4), dp(4), dp(4), dp(4));
            image.setBackground(oval(palette.card, palette.accent, dp(2)));
            image.setElevation(dp(3));
            bubble.addView(image, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
        } else {
            TextView mark = new TextView(this);
            mark.setText(value.icon);
            mark.setGravity(Gravity.CENTER);
            mark.setIncludeFontPadding(false);
            mark.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(22));
            mark.setTypeface(Typeface.DEFAULT_BOLD);
            mark.setTextColor(palette.accent);
            mark.setBackground(oval(palette.card, palette.accent, dp(2)));
            mark.setElevation(dp(3));
            bubble.addView(mark, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
        }
        if (value.stateDot) {
            View dot = new View(this);
            dot.setBackground(oval(running ? palette.ok : palette.muted, palette.card, dp(2)));
            FrameLayout.LayoutParams dotParams = new FrameLayout.LayoutParams(dp(11), dp(11), Gravity.END | Gravity.BOTTOM);
            dotParams.setMargins(0, 0, dp(4), dp(4));
            bubble.addView(dot, dotParams);
            dot.setElevation(dp(6));
        }
        return bubble;
    }

    private Bitmap previewIconBitmap(CppOverlaySettings value) {
        String source = value.normalized().iconImage;
        if (source.isEmpty()) { cachedIcon = null; cachedIconSource = ""; return null; }
        if (source.equals(cachedIconSource) && cachedIcon != null) return cachedIcon;
        try {
            byte[] bytes = Base64.decode(source, Base64.DEFAULT);
            cachedIcon = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            cachedIconSource = source;
            return cachedIcon;
        } catch (Throwable ignored) {
            cachedIcon = null;
            cachedIconSource = source;
            return null;
        }
    }

    private LinearLayout previewPanel(final CppOverlaySettings value, final Palette palette, int width) {
        final float scale = value.fontScale();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable background = new GradientDrawable();
        int alpha = Math.round(value.opacity * 255f / 100f);
        background.setColor((alpha << 24) | (palette.card & 0x00FFFFFF));
        background.setCornerRadius(dp(18));
        background.setStroke(dp(1), palette.accent);
        card.setBackground(background);
        card.setElevation(dp(8));

        LinearLayout header = CppUi.row(this);
        TextView grip = CppUi.text(this, "⋮⋮", 15f * scale, palette.muted, true);
        grip.setPadding(0, dp(4), dp(6), dp(4));
        header.addView(grip);
        TextView title = CppUi.text(this, value.resolvedTitle(projectName), 14f * scale, palette.accent, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView count = CppUi.text(this, project.modules.size() + " 个模块", 10f * scale, palette.muted, false);
        count.setPadding(dp(6), 0, 0, 0);
        header.addView(count);
        card.addView(header);

        LinearLayout masterRow = CppUi.row(this);
        masterRow.setPadding(0, dp(5), 0, dp(2));
        masterRow.addView(CppUi.text(this, "启用注入", 15f * scale, palette.text, true),
                new LinearLayout.LayoutParams(0, -2, 1));
        Switch master = previewSwitch(palette, previewRunning);
        master.setOnCheckedChangeListener((button, checked) -> {
            previewRunning = checked;
            previewLastEvent = "";
            renderPreviewKeepingScroll();
        });
        masterRow.addView(master, new LinearLayout.LayoutParams(dp(54), dp(42)));
        card.addView(masterRow);

        int enabled = project.modules.size();
        if (value.summary) {
            TextView summary = CppUi.text(this, (previewRunning ? "运行中" : "已停止") + " · 已选择 "
                            + (previewRunning ? enabled : 0) + "/" + enabled
                            + (previewRunning ? "" : " · OFF 只停止后续调用"),
                    11f * scale, previewRunning ? palette.accent : palette.muted, false);
            summary.setPadding(0, 0, 0, dp(5));
            card.addView(summary);
        }
        View divider = new View(this);
        divider.setBackgroundColor(palette.track);
        card.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));

        CppOverlaySettings.Page page = value.pages.get(Math.max(0, Math.min(value.pages.size() - 1, selectedPage)));
        if (value.pages.size() > 1) {
            LinearLayout tabs = new LinearLayout(this);
            tabs.setOrientation(LinearLayout.HORIZONTAL);
            tabs.setPadding(0, dp(8), 0, dp(3));
            for (int i = 0; i < value.pages.size(); i++) {
                final int index = i;
                CppOverlaySettings.Page p = value.pages.get(i);
                boolean active = i == selectedPage;
                TextView tab = CppUi.text(this, p.title, 11.5f * scale, active ? palette.onAccent : palette.muted, true);
                tab.setGravity(Gravity.CENTER);
                tab.setSingleLine(true);
                tab.setMinHeight(dp(32));
                tab.setPadding(dp(11), 0, dp(11), 0);
                tab.setBackground(rounded(active ? palette.accent : palette.control, dp(16),
                        active ? 0 : palette.track, dp(1)));
                tab.setOnClickListener(v -> selectEditedPage(index));
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, dp(32));
                tp.rightMargin = dp(6);
                tabs.addView(tab, tp);
            }
            card.addView(tabs);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows, new ViewGroup.LayoutParams(-1, -2));
        if (page.widgets.isEmpty()) {
            TextView empty = CppUi.text(this, "这一页还没有控件", 12f * scale, palette.muted, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(20), 0, dp(20));
            rows.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        } else {
            for (CppOverlaySettings.Widget widget : page.widgets) addPreviewWidget(rows, widget, value, palette, scale);
        }
        int inner = Math.max(dp(180), width - dp(28));
        rows.measure(View.MeasureSpec.makeMeasureSpec(inner, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int shownHeight = Math.min(dp(270), Math.max(dp(46), rows.getMeasuredHeight() + dp(2)));
        card.addView(scroll, new LinearLayout.LayoutParams(inner, shownHeight));
        card.setMinimumWidth(width);
        card.setLayoutParams(new LinearLayout.LayoutParams(width, -2));
        return card;
    }

    private void renderPreviewKeepingScroll() {
        int y = mainScroll == null ? 0 : mainScroll.getScrollY();
        renderPreview();
        if (mainScroll != null) mainScroll.post(() -> { if (mainScroll != null) mainScroll.scrollTo(0, y); });
    }

    private void addPreviewWidget(LinearLayout parent, final CppOverlaySettings.Widget widget,
                                  CppOverlaySettings value, final Palette palette, float scale) {
        if (CppOverlaySettings.TYPE_MODULES.equals(widget.type)) {
            if (project.modules.isEmpty()) {
                TextView empty = CppUi.text(this, "注入包中没有模块", 12f * scale, palette.muted, false);
                empty.setPadding(0, dp(12), 0, dp(8));
                parent.addView(empty);
                return;
            }
            int show = Math.min(3, project.modules.size());
            for (int i = 0; i < show; i++) {
                CppProject.Module module = project.modules.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(0, dp(8), 0, dp(5));
                LinearLayout head = CppUi.row(this);
                TextView name = CppUi.text(this, module.name, 13f * scale, palette.text, true);
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.END);
                head.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
                head.addView(previewSwitch(palette, true), new LinearLayout.LayoutParams(dp(52), dp(38)));
                row.addView(head);
                boolean failure = previewRunning && i == 1;
                String state;
                if (!previewRunning) state = "已停止 · OFF 只停止后续调用";
                else if (failure) state = "失败 · 第 1 次\n示例错误：完整诊断信息始终保留";
                else state = "运行中 · 第 2 次" + (CppOverlaySettings.DETAIL_CONCISE.equals(value.detail)
                        ? "" : "\nMODULE:overlay-on rc=0");
                String stateText = state + (module.intervalMs > 0 ? "  ·  每 " + module.intervalMs + " ms" : "  ·  单次");
                TextView status = CppUi.text(this, stateText, 11f * scale,
                        failure ? palette.error : (previewRunning && i == 0 ? palette.ok : palette.muted), false);
                status.setLineSpacing(0f, 1.08f);
                status.setPadding(0, 0, dp(30), 0);
                row.addView(status);
                parent.addView(row);
            }
            if (project.modules.size() > show) {
                TextView more = CppUi.text(this, "另有 " + (project.modules.size() - show) + " 个模块也会完整显示",
                        10f * scale, palette.muted, false);
                more.setPadding(0, dp(4), 0, dp(3));
                parent.addView(more);
            }
            return;
        }
        if (CppOverlaySettings.TYPE_TEXT.equals(widget.type)) {
            boolean section = CppOverlaySettings.STYLE_SECTION.equals(widget.style);
            boolean caption = CppOverlaySettings.STYLE_CAPTION.equals(widget.style);
            TextView text = CppUi.text(this, widget.text, (section ? 12f : caption ? 11f : 12.5f) * scale,
                    section ? palette.accent : caption ? palette.muted : palette.text, section);
            text.setLineSpacing(0f, 1.18f);
            text.setPadding(0, dp(section ? 12 : 7), 0, dp(caption ? 5 : 3));
            parent.addView(text);
            return;
        }
        if (CppOverlaySettings.TYPE_BUTTON.equals(widget.type)) {
            TextView button = CppUi.text(this, widget.label, 12.5f * scale,
                    CppOverlaySettings.STYLE_PRIMARY.equals(widget.style) ? palette.onAccent : palette.accent, true);
            button.setGravity(Gravity.CENTER);
            button.setMinHeight(dp(42));
            button.setPadding(dp(10), dp(6), dp(10), dp(6));
            button.setBackground(rounded(CppOverlaySettings.STYLE_PRIMARY.equals(widget.style)
                            ? palette.accent : palette.control, dp(12),
                    CppOverlaySettings.STYLE_PRIMARY.equals(widget.style) ? 0 : palette.accent, dp(1)));
            button.setOnClickListener(v -> { previewLastEvent = "按钮 " + widget.eventName + " · " + widget.id + " = 1（未执行）"; previewModeHint.setText(previewLastEvent + "  ·  " + previewSummaryText(value, palette)); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(7); lp.bottomMargin = dp(5);
            parent.addView(button, lp);
            return;
        }
        if (CppOverlaySettings.TYPE_TOGGLE.equals(widget.type)) {
            LinearLayout row = CppUi.row(this);
            row.setPadding(0, dp(4), 0, dp(2));
            row.addView(CppUi.text(this, widget.label, 13f * scale, palette.text, false),
                    new LinearLayout.LayoutParams(0, -2, 1));
            Switch toggle = previewSwitch(palette, previewBool(widget));
            toggle.setOnCheckedChangeListener((button, checked) -> previewControlChanged(widget, Boolean.toString(checked)));
            row.addView(toggle, new LinearLayout.LayoutParams(dp(52), dp(40)));
            parent.addView(row);
            return;
        }
        if (CppOverlaySettings.TYPE_CHECKBOX.equals(widget.type)) {
            CheckBox box = new CheckBox(this);
            box.setText(widget.label);
            box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * scale);
            box.setTextColor(palette.text);
            box.setButtonTintList(ColorStateList.valueOf(palette.accent));
            box.setChecked(previewBool(widget));
            box.setPadding(0, dp(3), 0, dp(3));
            box.setOnCheckedChangeListener((button, checked) -> previewControlChanged(widget, Boolean.toString(checked)));
            parent.addView(box);
            return;
        }
        if (CppOverlaySettings.TYPE_INPUT.equals(widget.type)) {
            LinearLayout block = new LinearLayout(this);
            block.setOrientation(LinearLayout.VERTICAL);
            block.setPadding(0, dp(6), 0, dp(3));
            TextView label = CppUi.text(this, widget.label, 12f * scale, palette.text, true);
            label.setPadding(0, 0, 0, dp(4));
            block.addView(label);
            EditText field = new EditText(this);
            field.setSingleLine(true);
            field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * scale);
            field.setTextColor(palette.text);
            field.setHintTextColor(palette.muted);
            field.setHint(widget.hint);
            field.setBackground(rounded(palette.control, dp(10), palette.track, dp(1)));
            field.setPadding(dp(10), dp(7), dp(10), dp(7));
            field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(256)});
            if (CppOverlaySettings.INPUT_NUMBER.equals(widget.inputType))
                field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
            else if (CppOverlaySettings.INPUT_PASSWORD.equals(widget.inputType))
                field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            else field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setText(previewText(widget));
            field.setSelection(field.getText().length());
            field.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
                @Override public void afterTextChanged(Editable s) { previewValues.put(widget.id, s.toString()); }
            });
            block.addView(field);
            parent.addView(block);
            return;
        }
        if (CppOverlaySettings.TYPE_SLIDER.equals(widget.type)) {
            LinearLayout block = new LinearLayout(this);
            block.setOrientation(LinearLayout.VERTICAL);
            block.setPadding(0, dp(6), 0, dp(3));
            LinearLayout head = CppUi.row(this);
            head.addView(CppUi.text(this, widget.label, 12f * scale, palette.text, true),
                    new LinearLayout.LayoutParams(0, -2, 1));
            final TextView display = CppUi.text(this, "", 12f * scale, palette.accent, true);
            head.addView(display);
            block.addView(head);
            final int current = sliderPreviewValue(widget, previewText(widget));
            final SeekBar seek = new SeekBar(this);
            seek.setMax(Math.max(1, (widget.max - widget.min) / Math.max(1, widget.step)));
            seek.setProgress((current - widget.min) / Math.max(1, widget.step));
            seek.setProgressTintList(ColorStateList.valueOf(palette.accent));
            seek.setProgressBackgroundTintList(ColorStateList.valueOf(palette.track));
            seek.setThumbTintList(ColorStateList.valueOf(palette.accent));
            display.setText(sliderPreviewLabel(widget, current));
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    int actual = widget.min + progress * Math.max(1, widget.step);
                    display.setText(sliderPreviewLabel(widget, actual));
                    if (fromUser) previewControlChanged(widget, Integer.toString(actual));
                }
                @Override public void onStartTrackingTouch(SeekBar bar) { }
                @Override public void onStopTrackingTouch(SeekBar bar) { }
            });
            block.addView(seek);
            parent.addView(block);
            return;
        }
        if (CppOverlaySettings.TYPE_RADIO.equals(widget.type)) {
            LinearLayout block = new LinearLayout(this);
            block.setOrientation(LinearLayout.VERTICAL);
            block.setPadding(0, dp(6), 0, dp(3));
            block.addView(CppUi.text(this, widget.label, 12f * scale, palette.text, true));
            android.widget.RadioGroup group = new android.widget.RadioGroup(this);
            String current = previewText(widget);
            for (CppOverlaySettings.Option option : widget.options) {
                android.widget.RadioButton button = new android.widget.RadioButton(this);
                button.setText(option.label);
                button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * scale);
                button.setTextColor(palette.text);
                button.setButtonTintList(ColorStateList.valueOf(palette.accent));
                button.setChecked(option.value.equals(current));
                button.setOnCheckedChangeListener((cb, checked) -> {
                    if (checked) previewControlChanged(widget, option.value);
                });
                group.addView(button);
            }
            block.addView(group);
            parent.addView(block);
        }
    }

    private String previewSummaryText(CppOverlaySettings value, Palette palette) {
        return (previewRunning ? "运行中" : "已停止") + " · " + (value.summary ? "总览已显示" : "总览已隐藏");
    }

    private void previewControlChanged(CppOverlaySettings.Widget widget, String value) {
        previewValues.put(widget.id, value);
        previewLastEvent = "预览事件 " + widget.eventName + " · " + widget.id + " = " + value + "（未执行）";
        if (previewModeHint != null) previewModeHint.setText("展开态 · 控件只在预览中响应，不会执行 C++  ·  " + previewLastEvent);
    }

    private boolean previewBool(CppOverlaySettings.Widget widget) {
        return "true".equalsIgnoreCase(previewText(widget));
    }

    private String previewText(CppOverlaySettings.Widget widget) {
        String value = previewValues.get(widget.id);
        if (value == null) {
            value = widget.value == null ? "" : widget.value;
            previewValues.put(widget.id, value);
        }
        return value;
    }

    private int sliderPreviewValue(CppOverlaySettings.Widget widget, String raw) {
        return CppOverlaySettings.sliderValue(widget, raw);
    }

    private String sliderPreviewLabel(CppOverlaySettings.Widget widget, int value) {
        return value + (widget.unit == null || widget.unit.isEmpty() ? "" : " " + widget.unit);
    }

    private Switch previewSwitch(Palette palette, boolean checked) {
        Switch toggle = new Switch(this);
        toggle.setChecked(checked);
        toggle.setShowText(false);
        toggle.setThumbTintList(ColorStateList.valueOf(palette.accent));
        toggle.setTrackTintList(ColorStateList.valueOf(palette.track));
        return toggle;
    }

    private void selectEditedPage(int index) {
        if (index < 0 || index >= draft.pages.size()) return;
        selectedPage = index;
        rebuildPreservingScroll();
    }

    // ---- Interface tab: pages and widgets. -->

    private View buildInterfaceTab() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        CppOverlaySettings value = draft.normalized();
        selectedPage = Math.max(0, Math.min(value.pages.size() - 1, selectedPage));
        body.addView(buildPagesCard(value), CppUi.marginParams(-1, -2, 0, 0, 0, dp(10)));
        body.addView(buildWidgetsCard(value), CppUi.marginParams(-1, -2, 0, 0, 0, dp(10)));
        TextView note = CppUi.text(this, "· 每个值控件都有独立的 C++ 键，随每次模块调用发送完整快照。\n"
                + "· 按钮、值改变还会发送事件；事件交给该控件的“接收模块”。\n"
                + "· 交互控件需要在 C++ 中包含 ggui.h，用 ggtool::ui::Input 读取。",
                11.5f, CppUi.MUTED, false);
        note.setLineSpacing(dp(3), 1.08f);
        note.setPadding(dp(5), dp(2), dp(5), dp(4));
        body.addView(note);
        return body;
    }

    private LinearLayout buildPagesCard(CppOverlaySettings value) {
        LinearLayout card = CppUi.card(this);
        LinearLayout head = CppUi.row(this);
        head.addView(CppUi.text(this, "页面菜单", 15, CppUi.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1));
        TextView count = CppUi.text(this, value.pages.size() + " / " + CppOverlaySettings.MAX_PAGES, 11.5f, CppUi.MUTED, false);
        count.setPadding(0, 0, dp(8), 0);
        head.addView(count);
        TextView add = miniAction("新建", R.drawable.bp_plus);
        add.setContentDescription("新建页面");
        add.setOnClickListener(v -> showAddPage());
        head.addView(add, new LinearLayout.LayoutParams(-2, dp(36)));
        card.addView(head);
        TextView caption = CppUi.text(this, "分页显示菜单。点一页选中并预览，右侧菜单可改名、排序或删除。", 11.5f, CppUi.MUTED, false);
        caption.setPadding(0, dp(4), 0, dp(7));
        card.addView(caption);
        for (int i = 0; i < value.pages.size(); i++) {
            final int index = i;
            final CppOverlaySettings.Page page = value.pages.get(i);
            boolean selected = i == selectedPage;
            LinearLayout row = CppUi.row(this);
            row.setMinimumHeight(dp(54));
            row.setPadding(dp(9), dp(5), dp(3), dp(5));
            row.setBackground(selected ? rounded(CppUi.SOFT, dp(12), Color.rgb(190, 208, 255), dp(1))
                    : rounded(Color.WHITE, dp(12), CppUi.LINE, dp(0.7f)));
            row.setClickable(true);
            row.setContentDescription((selected ? "当前页面：" : "选择页面：") + page.title);
            row.setOnClickListener(v -> selectEditedPage(index));
            TextView number = CppUi.text(this, String.format(java.util.Locale.ROOT, "%02d", i + 1), 11, CppUi.ACCENT, true);
            number.setGravity(Gravity.CENTER);
            number.setBackground(rounded(Color.WHITE, dp(8), Color.rgb(204, 216, 242), dp(0.7f)));
            row.addView(number, new LinearLayout.LayoutParams(dp(34), dp(28)));
            LinearLayout text = new LinearLayout(this);
            text.setOrientation(LinearLayout.VERTICAL);
            text.setPadding(dp(10), 0, dp(4), 0);
            TextView name = CppUi.text(this, page.title, 13.5f, selected ? CppUi.ACCENT : CppUi.INK, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(name);
            int controls = 0;
            for (CppOverlaySettings.Widget w : page.widgets) if (w.interactive()) controls++;
            text.addView(CppUi.text(this, page.widgets.size() + " 个控件" + (controls > 0 ? " · " + controls + " 个可交互" : ""),
                    11, CppUi.MUTED, false));
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            ImageView more = new ImageView(this);
            more.setImageResource(R.drawable.bp_ellipsis);
            more.setColorFilter(CppUi.MUTED);
            more.setScaleType(ImageView.ScaleType.CENTER);
            more.setPadding(dp(8), dp(8), dp(8), dp(8));
            more.setContentDescription("管理页面 " + page.title);
            more.setOnClickListener(v -> showPageMenu(index));
            row.addView(more, new LinearLayout.LayoutParams(dp(42), dp(44)));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            rp.bottomMargin = i == value.pages.size() - 1 ? 0 : dp(6);
            card.addView(row, rp);
        }
        return card;
    }

    private LinearLayout buildWidgetsCard(CppOverlaySettings value) {
        LinearLayout card = CppUi.card(this);
        CppOverlaySettings.Page page = value.pages.get(selectedPage);
        LinearLayout head = CppUi.row(this);
        String pageLabel = page.title.length() > 9 ? page.title.substring(0, 9) + "…" : page.title;
        head.addView(CppUi.text(this, "「" + pageLabel + "」的控件", 15, CppUi.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(CppUi.text(this, page.widgets.size() + " 项", 11.5f, CppUi.MUTED, false));
        card.addView(head);
        TextView caption = CppUi.text(this, "点控件编辑，右侧菜单可复制或调整顺序。改动先进入草稿和实时预览。", 11.5f, CppUi.MUTED, false);
        caption.setPadding(0, dp(4), 0, dp(8));
        card.addView(caption);
        if (page.widgets.isEmpty()) {
            TextView empty = CppUi.text(this, "这一页还是空的\n添加文字、按钮、输入框或滑杆，定制你的调试面板。", 12.5f, CppUi.MUTED, false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(dp(3), 1.04f);
            empty.setPadding(dp(12), dp(20), dp(12), dp(22));
            empty.setBackground(rounded(Color.rgb(247, 249, 253), dp(12), CppUi.LINE, dp(0.7f)));
            card.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        } else {
            for (int i = 0; i < page.widgets.size(); i++) {
                final int index = i;
                final CppOverlaySettings.Widget widget = page.widgets.get(i);
                LinearLayout row = CppUi.row(this);
                row.setMinimumHeight(dp(58));
                row.setPadding(dp(1), dp(7), 0, dp(7));
                row.setClickable(true);
                row.setBackground(press(rounded(Color.TRANSPARENT, dp(10), 0, 0), 0x15073FFD));
                row.setContentDescription("编辑" + CppOverlaySettings.typeLabel(widget.type) + "控件 " + widgetDisplayName(widget));
                row.setOnClickListener(v -> editWidgetDialog(index));
                TextView badge = CppUi.text(this, typeBadge(widget.type), 10.5f, typeColor(widget.type), true);
                badge.setGravity(Gravity.CENTER);
                badge.setBackground(rounded(typeFill(widget.type), dp(8), 0, 0));
                row.addView(badge, new LinearLayout.LayoutParams(dp(44), dp(30)));
                LinearLayout labels = new LinearLayout(this);
                labels.setOrientation(LinearLayout.VERTICAL);
                labels.setPadding(dp(10), 0, dp(4), 0);
                TextView title = CppUi.text(this, widgetDisplayName(widget), 13.5f, CppUi.INK, true);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                labels.addView(title);
                TextView detail = CppUi.text(this, widgetDescription(widget), 11, CppUi.MUTED, false);
                detail.setSingleLine(true);
                detail.setEllipsize(TextUtils.TruncateAt.END);
                labels.addView(detail);
                row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
                ImageView more = new ImageView(this);
                more.setImageResource(R.drawable.bp_ellipsis);
                more.setColorFilter(CppUi.MUTED);
                more.setScaleType(ImageView.ScaleType.CENTER);
                more.setContentDescription("管理控件 " + widgetDisplayName(widget));
                more.setOnClickListener(v -> showWidgetMenu(index));
                row.addView(more, new LinearLayout.LayoutParams(dp(42), dp(44)));
                card.addView(row, new LinearLayout.LayoutParams(-1, -2));
                if (i < page.widgets.size() - 1) card.addView(CppUi.divider(this));
            }
        }
        TextView add = compactButton("＋ 添加控件", false);
        add.setTextColor(CppUi.ACCENT);
        add.setContentDescription("添加控件");
        add.setOnClickListener(v -> showAddWidget());
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, dp(44));
        ap.topMargin = dp(10);
        card.addView(add, ap);
        return card;
    }

    private String widgetDisplayName(CppOverlaySettings.Widget w) {
        if (CppOverlaySettings.TYPE_TEXT.equals(w.type)) {
            int nl = w.text.indexOf('\n');
            String first = nl >= 0 ? w.text.substring(0, nl) : w.text;
            return first.length() > 32 ? first.substring(0, 32) + "…" : first;
        }
        if (CppOverlaySettings.TYPE_MODULES.equals(w.type)) return "模块列表";
        return w.label.isEmpty() ? CppOverlaySettings.typeLabel(w.type) : w.label;
    }

    private String typeBadge(String type) {
        if (CppOverlaySettings.TYPE_TEXT.equals(type)) return "文字";
        if (CppOverlaySettings.TYPE_MODULES.equals(type)) return "模块";
        if (CppOverlaySettings.TYPE_BUTTON.equals(type)) return "按钮";
        if (CppOverlaySettings.TYPE_TOGGLE.equals(type)) return "开关";
        if (CppOverlaySettings.TYPE_CHECKBOX.equals(type)) return "复选";
        if (CppOverlaySettings.TYPE_INPUT.equals(type)) return "输入";
        if (CppOverlaySettings.TYPE_SLIDER.equals(type)) return "滑杆";
        if (CppOverlaySettings.TYPE_RADIO.equals(type)) return "单选";
        return "控件";
    }

    private int typeColor(String type) {
        if (CppOverlaySettings.TYPE_MODULES.equals(type)) return CppUi.OK;
        if (CppOverlaySettings.TYPE_BUTTON.equals(type) || CppOverlaySettings.TYPE_SLIDER.equals(type)) return CppUi.ACCENT;
        if (CppOverlaySettings.TYPE_TEXT.equals(type)) return Color.rgb(71, 85, 105);
        return Color.rgb(109, 40, 217);
    }

    private int typeFill(String type) {
        if (CppOverlaySettings.TYPE_MODULES.equals(type)) return Color.rgb(224, 245, 240);
        if (CppOverlaySettings.TYPE_BUTTON.equals(type) || CppOverlaySettings.TYPE_SLIDER.equals(type)) return CppUi.SOFT;
        if (CppOverlaySettings.TYPE_TEXT.equals(type)) return Color.rgb(238, 242, 247);
        return Color.rgb(241, 235, 255);
    }

    private String widgetDescription(CppOverlaySettings.Widget w) {
        if (CppOverlaySettings.TYPE_TEXT.equals(w.type)) {
            if (CppOverlaySettings.STYLE_SECTION.equals(w.style)) return "静态文本 · 小标题";
            if (CppOverlaySettings.STYLE_CAPTION.equals(w.style)) return "静态文本 · 说明";
            return "静态文本 · 正文";
        }
        if (CppOverlaySettings.TYPE_MODULES.equals(w.type)) return "模块开关、运行状态与完整错误";
        String target = targetLabel(w.target);
        if (CppOverlaySettings.TYPE_BUTTON.equals(w.type))
            return "键 " + w.id + " · " + w.eventName + " → " + target;
        if (CppOverlaySettings.TYPE_TOGGLE.equals(w.type))
            return "键 " + w.id + " · 默认" + ("true".equals(w.value) ? "开" : "关") + " · " + target;
        if (CppOverlaySettings.TYPE_CHECKBOX.equals(w.type))
            return "键 " + w.id + " · 默认" + ("true".equals(w.value) ? "勾选" : "未选") + " · " + target;
        if (CppOverlaySettings.TYPE_INPUT.equals(w.type))
            return "键 " + w.id + " · " + CppOverlaySettings.inputTypeLabel(w.inputType) + " · " + target;
        if (CppOverlaySettings.TYPE_SLIDER.equals(w.type))
            return "键 " + w.id + " · " + w.min + "–" + w.max + " / 步长 " + w.step + " · " + target;
        if (CppOverlaySettings.TYPE_RADIO.equals(w.type))
            return "键 " + w.id + " · " + w.options.size() + " 个选项 · " + target;
        return "";
    }

    private String targetLabel(String target) {
        if (target == null || "auto".equals(target)) return "自动接收";
        for (CppProject.Module module : project.modules) if (module.id.equals(target)) return module.name;
        return "自动接收";
    }

    private TextView miniAction(String label, int icon) {
        TextView view = CppUi.text(this, label, 12, CppUi.ACCENT, true);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(4), 0, dp(4), 0);
        view.setClickable(true);
        view.setCompoundDrawablePadding(dp(3));
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(view, ColorStateList.valueOf(CppUi.ACCENT));
        return view;
    }

    // ---- Appearance tab. -->

    private View buildAppearanceTab() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(buildThemeCard(), CppUi.marginParams(-1, -2, 0, 0, 0, dp(10)));
        body.addView(buildIconCard(), CppUi.marginParams(-1, -2, 0, 0, 0, dp(10)));
        body.addView(buildLayoutCard(), CppUi.marginParams(-1, -2, 0, 0, 0, dp(10)));
        body.addView(buildContentCard(), CppUi.marginParams(-1, -2, 0, 0, 0, dp(10)));
        return body;
    }

    private LinearLayout buildThemeCard() {
        LinearLayout card = CppUi.card(this);
        card.addView(CppUi.text(this, "外观主题", 15, CppUi.INK, true));
        addLabel(card, "配色", "整套背景、强调色、状态点和控件颜色一起切换。");
        final String[] names = {"琥珀工程", "极光青", "高对比黑", "晴空浅色"};
        final String[] values = {CppOverlaySettings.AMBER, CppOverlaySettings.AURORA,
                CppOverlaySettings.CONTRAST, CppOverlaySettings.DAYLIGHT};
        for (int start = 0; start < values.length; start += 2) {
            LinearLayout row = CppUi.row(this);
            row.setClipChildren(false);
            for (int col = 0; col < 2; col++) {
                final int index = start + col;
                final Palette p = Palette.of(values[index]);
                final LinearLayout tile = CppUi.row(this);
                tile.setMinimumHeight(dp(56));
                tile.setPadding(dp(11), 0, dp(8), 0);
                tile.setClickable(true);
                tile.setContentDescription("配色：" + names[index]);
                View swatch = new View(this);
                swatch.setBackground(oval(p.card, p.accent, dp(2)));
                tile.addView(swatch, new LinearLayout.LayoutParams(dp(24), dp(24)));
                TextView label = CppUi.text(this, names[index], 12.5f, CppUi.INK, true);
                label.setPadding(dp(9), 0, 0, 0);
                label.setSingleLine(true);
                tile.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
                tile.setOnClickListener(v -> {
                    draft.palette = values[index];
                    refreshChoices();
                    renderPreviewKeepingScroll();
                });
                choiceRefreshers.add(new Runnable() {
                    @Override public void run() {
                        boolean selected = values[index].equals(draft.palette);
                        tile.setBackground(press(rounded(selected ? CppUi.SOFT : Color.WHITE, dp(13),
                                selected ? CppUi.ACCENT : CppUi.LINE, selected ? dp(1.7f) : dp(1)), 0x15073FFD));
                        label.setTextColor(selected ? CppUi.ACCENT : CppUi.INK);
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(56), 1);
                if (col == 0) lp.rightMargin = dp(6); else lp.leftMargin = dp(6);
                row.addView(tile, lp);
            }
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
            if (start > 0) rowLp.topMargin = dp(7);
            card.addView(row, rowLp);
        }

        addLabel(card, "面板不透明度", "只改变展开面板的背景；文字、图片、控件和状态点保持不透明。");
        LinearLayout opacityRow = CppUi.row(this);
        opacityRow.setPadding(dp(2), dp(2), 0, 0);
        final TextView opacityValue = CppUi.text(this, draft.opacity + "%", 12.5f, CppUi.ACCENT, true);
        opacityValue.setGravity(Gravity.END);
        opacityValue.setMinWidth(dp(52));
        SeekBar opacity = new SeekBar(this);
        opacity.setMax(CppOverlaySettings.MAX_OPACITY - CppOverlaySettings.MIN_OPACITY);
        opacity.setProgress(draft.opacity - CppOverlaySettings.MIN_OPACITY);
        opacity.setContentDescription("面板不透明度");
        opacity.setProgressTintList(ColorStateList.valueOf(CppUi.ACCENT));
        opacity.setProgressBackgroundTintList(ColorStateList.valueOf(Color.rgb(213, 223, 239)));
        opacity.setThumbTintList(ColorStateList.valueOf(CppUi.ACCENT));
        opacity.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                draft.opacity = CppOverlaySettings.MIN_OPACITY + progress;
                opacityValue.setText(draft.opacity + "%");
                if (fromUser) renderPreviewKeepingScroll();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { renderPreviewKeepingScroll(); }
        });
        opacityRow.addView(opacity, new LinearLayout.LayoutParams(0, dp(42), 1));
        opacityRow.addView(opacityValue);
        card.addView(opacityRow);
        return card;
    }

    private LinearLayout buildIconCard() {
        LinearLayout card = CppUi.card(this);
        card.addView(CppUi.text(this, "悬浮窗图标", 15, CppUi.INK, true));
        addLabel(card, "字符图标", "可见徽标始终 48dp；1 个汉字/emoji，或最多 2 个英文字母。上传图片后优先使用图片。");
        final EditText icon = editText(draft.icon, "G", false);
        icon.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2)});
        icon.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        icon.setContentDescription("图标字符");
        icon.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                draft.icon = s.toString();
                renderPreviewKeepingScroll();
            }
        });
        card.addView(icon, CppUi.marginParams(-1, dp(46), dp(1), dp(1), dp(1), dp(2)));

        addLabel(card, "自定义图片", "可选 PNG / WebP / JPG。自动裁成正方形并缩至 " + MAX_ICON_EDGE
                + "px，透明背景会保留；内嵌到新注入包，不联网。");
        LinearLayout imageRow = CppUi.row(this);
        FrameLayout sample = new FrameLayout(this);
        sample.setBackground(rounded(Color.rgb(244, 247, 252), dp(13), CppUi.LINE, dp(1)));
        Bitmap bitmap = previewIconBitmap(draft.normalized());
        if (bitmap != null) {
            ImageView thumb = new ImageView(this);
            thumb.setImageBitmap(bitmap);
            thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
            thumb.setPadding(dp(6), dp(6), dp(6), dp(6));
            sample.addView(thumb, new FrameLayout.LayoutParams(-1, -1));
        } else {
            TextView glyph = CppUi.text(this, draft.icon, 22, CppUi.ACCENT, true);
            glyph.setGravity(Gravity.CENTER);
            sample.addView(glyph, new FrameLayout.LayoutParams(-1, -1));
        }
        imageRow.addView(sample, new LinearLayout.LayoutParams(dp(56), dp(56)));
        TextView choose = compactButton(draft.hasImageIcon() ? "更换图片" : "选择图片", false);
        choose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        choose.setMinHeight(dp(42));
        choose.setOnClickListener(v -> pickIcon());
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(42), 1);
        cp.leftMargin = dp(10);
        imageRow.addView(choose, cp);
        if (draft.hasImageIcon()) {
            TextView remove = CppUi.text(this, "移除", 12.5f, CppUi.ERROR, true);
            remove.setGravity(Gravity.CENTER);
            remove.setMinHeight(dp(42));
            remove.setPadding(dp(10), 0, dp(10), 0);
            remove.setClickable(true);
            remove.setOnClickListener(v -> {
                draft.iconImage = "";
                cachedIcon = null;
                cachedIconSource = "";
                rebuildPreservingScroll();
                toast("已移除图片图标，改用字符图标");
            });
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-2, dp(42));
            rp.leftMargin = dp(2);
            imageRow.addView(remove, rp);
        }
        card.addView(imageRow);
        return card;
    }

    private LinearLayout buildLayoutCard() {
        LinearLayout card = CppUi.card(this);
        card.addView(CppUi.text(this, "布局", 15, CppUi.INK, true));
        addChoices(card, "展开面板宽度", "超出屏幕可用宽度时自动夹紧；内容超出高度时只在面板内部滚动。",
                new String[]{"紧凑 · 276", "标准 · 312", "宽屏 · 360"},
                new String[]{CppOverlaySettings.COMPACT, CppOverlaySettings.STANDARD, CppOverlaySettings.WIDE},
                3, new ValueGetter() { public String get() { return draft.width; } },
                new ValueSetter() { public void set(String value) { draft.width = value; } });
        addChoices(card, "字体大小", "标题、文字和控件文字一起缩放；触控热区不会缩小。",
                new String[]{"小号", "标准", "大号"},
                new String[]{CppOverlaySettings.SMALL, CppOverlaySettings.STANDARD, CppOverlaySettings.LARGE},
                3, new ValueGetter() { public String get() { return draft.fontSize; } },
                new ValueSetter() { public void set(String value) { draft.fontSize = value; } });
        addChoices(card, "初始位置", "首次运行时停靠的角落；之后按横竖屏分别记住拖动位置。",
                new String[]{"左上", "右上", "左下", "右下"},
                new String[]{CppOverlaySettings.TOP_LEFT, CppOverlaySettings.TOP_RIGHT,
                        CppOverlaySettings.BOTTOM_LEFT, CppOverlaySettings.BOTTOM_RIGHT},
                4, new ValueGetter() { public String get() { return draft.anchor; } },
                new ValueSetter() { public void set(String value) { draft.anchor = value; } });
        return card;
    }

    private LinearLayout buildContentCard() {
        LinearLayout card = CppUi.card(this);
        card.addView(CppUi.text(this, "标题与状态", 15, CppUi.INK, true));
        addLabel(card, "面板标题", "留空时使用项目名；最多 12 个字符，过长省略。");
        final EditText title = editText(draft.title, "留空使用项目名：" + projectName, false);
        title.setFilters(new InputFilter[]{new InputFilter.LengthFilter(CppOverlaySettings.MAX_TITLE)});
        title.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        title.setContentDescription("面板标题");
        title.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { draft.title = s.toString(); renderPreviewKeepingScroll(); }
        });
        card.addView(title, CppUi.marginParams(-1, dp(46), dp(1), dp(1), dp(1), dp(2)));
        addChoices(card, "运行状态点", "折叠时也能看出待机、运行中或失败；关闭后徽标更简洁。",
                new String[]{"显示", "隐藏"}, new String[]{"true", "false"}, 2,
                new ValueGetter() { public String get() { return String.valueOf(draft.stateDot); } },
                new ValueSetter() { public void set(String value) { draft.stateDot = Boolean.parseBoolean(value); } });
        addChoices(card, "模块信息详略", "简洁会收起常规返回值和次数；失败与完整错误始终保留。",
                new String[]{"标准", "简洁"}, new String[]{CppOverlaySettings.DETAIL_STANDARD, CppOverlaySettings.DETAIL_CONCISE}, 2,
                new ValueGetter() { public String get() { return draft.detail; } },
                new ValueSetter() { public void set(String value) { draft.detail = value; } });
        addChoices(card, "顶部总览行", "“运行中 · 已选择 x/y”等状态提示；总开关始终显示。",
                new String[]{"显示", "隐藏"}, new String[]{"true", "false"}, 2,
                new ValueGetter() { public String get() { return String.valueOf(draft.summary); } },
                new ValueSetter() { public void set(String value) { draft.summary = Boolean.parseBoolean(value); } });
        return card;
    }

    private void addLabel(LinearLayout card, String title, String detail) {
        TextView label = CppUi.text(this, title, 13, CppUi.INK, true);
        label.setPadding(0, dp(14), 0, dp(2));
        card.addView(label);
        TextView description = CppUi.text(this, detail, 11.5f, CppUi.MUTED, false);
        description.setLineSpacing(dp(1.5f), 1.04f);
        description.setPadding(0, 0, 0, dp(7));
        card.addView(description);
    }

    private void addChoices(LinearLayout card, String title, String detail, String[] labels,
                            String[] values, int columns, final ValueGetter getter, final ValueSetter setter) {
        addLabel(card, title, detail);
        final TextView[] buttons = new TextView[labels.length];
        for (int start = 0; start < labels.length; start += columns) {
            LinearLayout row = CppUi.row(this);
            for (int column = 0; column < columns; column++) {
                int index = start + column;
                if (index < labels.length) {
                    final TextView button = choiceButton(labels[index]);
                    button.setContentDescription(title + "：" + labels[index]);
                    button.setOnClickListener(v -> {
                        setter.set(values[index]);
                        refreshChoices();
                        renderPreviewKeepingScroll();
                    });
                    buttons[index] = button;
                    row.addView(button, new LinearLayout.LayoutParams(0, dp(42), 1));
                } else row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
                if (column < columns - 1) row.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
            }
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            if (start > 0) rp.topMargin = dp(6);
            card.addView(row, rp);
        }
        for (int index = 0; index < labels.length; index++) {
            final int i = index;
            choiceRefreshers.add(new Runnable() {
                @Override public void run() { styleChoice(buttons[i], values[i].equals(getter.get())); }
            });
        }
    }

    private TextView choiceButton(String label) {
        TextView button = CppUi.text(this, label, 12, CppUi.ACCENT, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(40));
        button.setPadding(dp(3), 0, dp(3), 0);
        button.setClickable(true);
        button.setMaxLines(2);
        button.setLineSpacing(0, 1.0f);
        return button;
    }

    private void styleChoice(TextView button, boolean selected) {
        button.setTextColor(selected ? Color.WHITE : CppUi.ACCENT);
        button.setBackground(selected ? rounded(CppUi.ACCENT, dp(11), 0, 0)
                : rounded(Color.rgb(240, 244, 251), dp(11), 0, 0));
        button.setSelected(selected);
    }

    private void refreshChoices() {
        for (Runnable refresher : choiceRefreshers) refresher.run();
    }

    private EditText editText(String value, String hint, boolean multiline) {
        EditText field = new EditText(this);
        field.setSingleLine(!multiline);
        if (multiline) {
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setGravity(Gravity.TOP | Gravity.START);
            field.setMinLines(3);
            field.setMaxLines(6);
        }
        field.setText(value);
        field.setHint(hint);
        field.setHintTextColor(CppUi.MUTED);
        field.setTextColor(CppUi.INK);
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        field.setPadding(dp(12), dp(8), dp(12), dp(8));
        field.setBackground(rounded(Color.rgb(248, 250, 253), dp(11), CppUi.LINE, dp(1)));
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return field;
    }

    // ---- Page actions. -->

    private void showAddPage() {
        if (draft.pages.size() >= CppOverlaySettings.MAX_PAGES) { toast("最多 " + CppOverlaySettings.MAX_PAGES + " 页"); return; }
        nameSheet("新建页面", "页面名称", "页面 " + (draft.pages.size() + 1), "创建", new NameSave() {
            @Override public void save(String value) throws Exception {
                CppOverlaySettings.Page page = new CppOverlaySettings.Page();
                page.id = uniquePageId();
                page.title = CppOverlaySettings.normalizeLine(value, 16, "");
                if (page.title.isEmpty()) throw new Exception("请输入页面名称");
                draft.pages.add(page);
                draft = draft.normalized();
                selectedPage = draft.pages.size() - 1;
                rebuildScreen();
                toast("已新建页面，可添加文字或控件");
            }
        });
    }

    private String uniquePageId() {
        Set<String> used = new HashSet<>();
        for (CppOverlaySettings.Page p : draft.pages) used.add(p.id);
        int n = draft.pages.size() + 1;
        String id = "page_" + n;
        while (used.contains(id)) id = "page_" + (++n);
        return id;
    }

    private void showPageMenu(final int index) {
        final CppOverlaySettings settings = draft.normalized();
        final CppOverlaySettings.Page page = settings.pages.get(index);
        List<String> actions = new ArrayList<>();
        actions.add("重命名");
        if (index > 0) actions.add("上移");
        if (index < settings.pages.size() - 1) actions.add("下移");
        actions.add("删除页面");
        new SheetBuilder(this).setTitle("页面 · " + page.title)
                .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                    String action = actions.get(which);
                    if ("重命名".equals(action)) showRenamePage(index, page.title);
                    else if ("上移".equals(action)) movePage(index, -1);
                    else if ("下移".equals(action)) movePage(index, 1);
                    else showDeletePage(index, page.title);
                }).show();
    }

    private void showRenamePage(final int index, String initial) {
        nameSheet("重命名页面", "页面名称", initial, "保存", new NameSave() {
            @Override public void save(String value) throws Exception {
                String title = CppOverlaySettings.normalizeLine(value, 16, "");
                if (title.isEmpty()) throw new Exception("请输入页面名称");
                draft.pages.get(index).title = title;
                draft = draft.normalized();
                rebuildPreservingScroll();
            }
        });
    }

    private void movePage(int index, int delta) {
        int target = index + delta;
        if (target < 0 || target >= draft.pages.size()) return;
        CppOverlaySettings settings = draft.normalized();
        CppOverlaySettings.Page moved = settings.pages.remove(index);
        settings.pages.add(target, moved);
        draft = settings.normalized();
        selectedPage = target;
        rebuildPreservingScroll();
    }

    private void showDeletePage(final int index, String title) {
        if (draft.pages.size() <= 1) { toast("至少保留一个页面"); return; }
        new AlertDialog.Builder(this).setTitle("删除「" + title + "」？")
                .setMessage("页面上的控件和初始值会一并删除；其他页面不受影响。尚未保存前可直接点返回并选择放弃。")
                .setNegativeButton("取消", null).setPositiveButton("删除", (d, w) -> {
                    CppOverlaySettings settings = draft.normalized();
                    settings.pages.remove(index);
                    draft = settings.normalized();
                    selectedPage = Math.max(0, Math.min(selectedPage, draft.pages.size() - 1));
                    rebuildPreservingScroll();
                }).show();
    }

    private void showAddWidget() {
        final String[] types = {CppOverlaySettings.TYPE_TEXT, CppOverlaySettings.TYPE_BUTTON,
                CppOverlaySettings.TYPE_TOGGLE, CppOverlaySettings.TYPE_CHECKBOX, CppOverlaySettings.TYPE_INPUT,
                CppOverlaySettings.TYPE_SLIDER, CppOverlaySettings.TYPE_RADIO, CppOverlaySettings.TYPE_MODULES};
        String[] labels = {"文字 · 说明、注释或小标题", "按钮 · 点按触发 C++ 事件", "开关 · true / false",
                "复选框 · 独立勾选项", "输入框 · 文本、数字或密码", "滑杆 · 范围内的整数",
                "单选项 · 从选项中选一个", "模块列表 · 原生模块开关与运行状态"};
        int[] icons = {R.drawable.bp_scrolltext, R.drawable.bp_play, R.drawable.bp_settings2,
                R.drawable.bp_check, R.drawable.bp_fileinput, R.drawable.bp_slidershorizontal,
                R.drawable.bp_list, R.drawable.bp_layers};
        new SheetBuilder(this).icons(icons).setTitle("添加控件到「" + draft.pages.get(selectedPage).title + "」")
                .setItems(labels, (dialog, which) -> openNewWidget(types[which])).show();
    }

    private void openNewWidget(String type) {
        if (draft.pages.get(selectedPage).widgets.size() >= CppOverlaySettings.MAX_WIDGETS) {
            toast("每页最多 " + CppOverlaySettings.MAX_WIDGETS + " 个控件"); return;
        }
        if (CppOverlaySettings.TYPE_MODULES.equals(type) && hasModulesWidget()) {
            toast("整个方案只需要一个模块列表控件，可到原页面编辑或移动它"); return;
        }
        String key = CppOverlaySettings.TYPE_MODULES.equals(type) ? "modules" : uniqueWidgetKey(type, false);
        CppOverlaySettings.Widget widget = CppOverlaySettings.newWidget(type, key);
        showWidgetEditor(widget, true, selectedPage, -1);
    }

    private boolean hasModulesWidget() {
        for (CppOverlaySettings.Page page : draft.pages)
            for (CppOverlaySettings.Widget widget : page.widgets)
                if (CppOverlaySettings.TYPE_MODULES.equals(widget.type)) return true;
        return false;
    }

    private String uniqueWidgetKey(String type, boolean copy) {
        Set<String> used = new HashSet<>();
        for (CppOverlaySettings.Page page : draft.pages)
            for (CppOverlaySettings.Widget w : page.widgets) used.add(w.id);
        String base = copy ? type + "_copy" : type;
        base = CppOverlaySettings.normalizeKey(base, "control");
        String candidate = base;
        int n = 1;
        while (used.contains(candidate)) candidate = CppOverlaySettings.normalizeKey(base + "_" + (++n), "control");
        return candidate;
    }

    private void editWidgetDialog(int widgetIndex) {
        CppOverlaySettings.Widget widget = draft.normalized().pages.get(selectedPage).widgets.get(widgetIndex);
        showWidgetEditor(widget.copy(), false, selectedPage, widgetIndex);
    }

    private void showWidgetMenu(final int widgetIndex) {
        final CppOverlaySettings.Page page = draft.pages.get(selectedPage);
        final CppOverlaySettings.Widget widget = page.widgets.get(widgetIndex);
        List<String> actions = new ArrayList<>();
        actions.add("编辑");
        if (!CppOverlaySettings.TYPE_MODULES.equals(widget.type)) actions.add("复制");
        if (widgetIndex > 0) actions.add("上移");
        if (widgetIndex < page.widgets.size() - 1) actions.add("下移");
        actions.add("删除");
        new SheetBuilder(this).setTitle(CppOverlaySettings.typeLabel(widget.type) + " · " + widgetDisplayName(widget))
                .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                    String action = actions.get(which);
                    if ("编辑".equals(action)) editWidgetDialog(widgetIndex);
                    else if ("复制".equals(action)) duplicateWidget(widgetIndex);
                    else if ("上移".equals(action)) moveWidget(widgetIndex, -1);
                    else if ("下移".equals(action)) moveWidget(widgetIndex, 1);
                    else confirmDeleteWidget(widgetIndex);
                }).show();
    }

    private void duplicateWidget(int index) {
        CppOverlaySettings settings = draft.normalized();
        CppOverlaySettings.Widget source = settings.pages.get(selectedPage).widgets.get(index);
        if (settings.pages.get(selectedPage).widgets.size() >= CppOverlaySettings.MAX_WIDGETS) {
            toast("每页最多 " + CppOverlaySettings.MAX_WIDGETS + " 个控件"); return;
        }
        CppOverlaySettings.Widget copy = source.copy();
        if (copy.interactive()) copy.id = uniqueWidgetKey(copy.type, true);
        else copy.id = uniqueWidgetKey(copy.type, true);
        settings.pages.get(selectedPage).widgets.add(index + 1, copy);
        draft = settings.normalized();
        if (copy.interactive()) previewValues.put(copy.id, copy.value);
        rebuildPreservingScroll();
        toast("已复制控件，可点开修改键和文字");
    }

    private void moveWidget(int index, int delta) {
        CppOverlaySettings settings = draft.normalized();
        List<CppOverlaySettings.Widget> widgets = settings.pages.get(selectedPage).widgets;
        int target = index + delta;
        if (target < 0 || target >= widgets.size()) return;
        widgets.add(target, widgets.remove(index));
        draft = settings.normalized();
        rebuildPreservingScroll();
    }

    private void confirmDeleteWidget(int index) {
        CppOverlaySettings.Widget widget = draft.pages.get(selectedPage).widgets.get(index);
        List<String> affected = CppUiConsistency.affectedModules(project, widget.id, widget.eventName);
        String impact = affected.isEmpty() ? ""
                : "\n\n可能受影响的源码模块：\n• " + TextUtils.join("\n• ", affected)
                        + "\n请删除或更新其中的控件 ID / 事件引用。";
        new AlertDialog.Builder(this).setTitle("删除这个" + CppOverlaySettings.typeLabel(widget.type) + "？")
                .setMessage("将从当前页面移除「" + widgetDisplayName(widget) + "」。" + impact)
                .setNegativeButton("取消", null).setPositiveButton("删除", (d, w) -> {
                    CppOverlaySettings settings = draft.normalized();
                    CppOverlaySettings.Widget removed = settings.pages.get(selectedPage).widgets.remove(index);
                    previewValues.remove(removed.id);
                    draft = settings.normalized();
                    rebuildPreservingScroll();
                }).show();
    }

    // ---- Widget editor form. -->

    private static final class ChoiceStrip {
        String value;
        TextView[] views;
        String[] values;
    }

    private static final class WidgetForm {
        EditText key, label, text, hint, defaultValue, min, max, step, unit, eventName, options, radioDefault;
        CheckBox boolDefault;
        Spinner target;
        ChoiceStrip style, inputType;
    }

    private void showWidgetEditor(final CppOverlaySettings.Widget working, final boolean isNew,
                                  final int pageIndex, final int widgetIndex) {
        final WidgetForm form = new WidgetForm();
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(4), dp(20), dp(10));
        String type = working.type;
        TextView typeHint = CppUi.text(this, CppOverlaySettings.typeDescription(type), 11.5f, CppUi.MUTED, false);
        typeHint.setLineSpacing(dp(2), 1.05f);
        typeHint.setPadding(0, dp(3), 0, dp(5));
        body.addView(typeHint);

        if (CppOverlaySettings.TYPE_TEXT.equals(type)) {
            addFormCaption(body, "显示文字（可换行，最多 600 字）");
            form.text = editText(working.text, "输入说明或小标题", true);
            form.text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(600)});
            body.addView(form.text, new LinearLayout.LayoutParams(-1, dp(116)));
            addFormCaption(body, "文字样式");
            form.style = formChoices(body, new String[]{"正文", "说明", "小标题"},
                    new String[]{CppOverlaySettings.STYLE_BODY, CppOverlaySettings.STYLE_CAPTION,
                            CppOverlaySettings.STYLE_SECTION}, working.style);
        } else if (CppOverlaySettings.TYPE_MODULES.equals(type)) {
            TextView info = CppUi.text(this, "整个方案只保留一个模块列表控件。\n"
                    + "它会显示每个模块的名称、单独开关、运行/失败状态和周期；"
                    + "顶部总开关始终独立显示。本控件没有 C++ 键或事件。", 12.5f, CppUi.INK, false);
            info.setLineSpacing(dp(3), 1.06f);
            info.setPadding(dp(12), dp(12), dp(12), dp(12));
            info.setBackground(rounded(Color.rgb(244, 247, 252), dp(12), CppUi.LINE, dp(1)));
            body.addView(info);
            AlertDialog dialog = new SheetBuilder(this).setTitle("模块列表")
                    .setView(scrollableForm(body)).setNegativeButton("取消", null)
                    .setPositiveButton("知道了", null).show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> dialog.dismiss());
            return;
        } else {
            addFormCaption(body, "显示文字");
            form.label = editText(working.label, "控件名称", false);
            form.label.setFilters(new InputFilter[]{new InputFilter.LengthFilter(48)});
            body.addView(form.label, new LinearLayout.LayoutParams(-1, dp(46)));
            if (CppOverlaySettings.TYPE_BUTTON.equals(type)) {
                addFormCaption(body, "按钮样式");
                form.style = formChoices(body, new String[]{"主按钮", "次按钮"},
                        new String[]{CppOverlaySettings.STYLE_PRIMARY, CppOverlaySettings.STYLE_SECONDARY}, working.style);
            } else if (CppOverlaySettings.TYPE_TOGGLE.equals(type) || CppOverlaySettings.TYPE_CHECKBOX.equals(type)) {
                form.boolDefault = new CheckBox(this);
                form.boolDefault.setText("初始为开启 / 勾选");
                form.boolDefault.setTextColor(CppUi.INK);
                form.boolDefault.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                form.boolDefault.setButtonTintList(ColorStateList.valueOf(CppUi.ACCENT));
                form.boolDefault.setChecked("true".equals(working.value));
                form.boolDefault.setPadding(0, dp(5), 0, dp(3));
                body.addView(form.boolDefault);
            } else if (CppOverlaySettings.TYPE_INPUT.equals(type)) {
                addFormCaption(body, "输入提示与初始值");
                form.hint = editText(working.hint, "输入提示", false);
                form.hint.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
                body.addView(form.hint, new LinearLayout.LayoutParams(-1, dp(46)));
                form.defaultValue = editText(working.value, "初始值（留空）", false);
                form.defaultValue.setFilters(new InputFilter[]{new InputFilter.LengthFilter(256)});
                LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-1, dp(46));
                dp.topMargin = dp(6);
                body.addView(form.defaultValue, dp);
                addFormCaption(body, "输入类型");
                form.inputType = formChoices(body, new String[]{"文本", "数字", "密码"},
                        new String[]{CppOverlaySettings.INPUT_TEXT, CppOverlaySettings.INPUT_NUMBER,
                                CppOverlaySettings.INPUT_PASSWORD}, working.inputType);
            } else if (CppOverlaySettings.TYPE_SLIDER.equals(type)) {
                addFormCaption(body, "范围（-1000000 ~ 1000000）与步长");
                LinearLayout nums = CppUi.row(this);
                form.min = editText(Integer.toString(working.min), "最小", false);
                form.max = editText(Integer.toString(working.max), "最大", false);
                form.step = editText(Integer.toString(working.step), "步长", false);
                for (EditText field : new EditText[]{form.min, form.max, form.step}) {
                    field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
                    field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                    nums.addView(field, new LinearLayout.LayoutParams(0, dp(44), 1));
                }
                for (int i = 1; i < nums.getChildCount(); i++) {
                    LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) nums.getChildAt(i).getLayoutParams();
                    lp.leftMargin = dp(6);
                }
                body.addView(nums);
                addFormCaption(body, "初始值");
                LinearLayout valueRow = CppUi.row(this);
                form.defaultValue = editText(working.value, "初始值", false);
                form.defaultValue.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
                valueRow.addView(form.defaultValue, new LinearLayout.LayoutParams(0, dp(46), 1));
                LinearLayout.LayoutParams ullp = new LinearLayout.LayoutParams(dp(92), dp(46));
                ullp.leftMargin = dp(6);
                form.unit = editText(working.unit, "单位，可空", false);
                form.unit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8)});
                valueRow.addView(form.unit, ullp);
                body.addView(valueRow);
            } else if (CppOverlaySettings.TYPE_RADIO.equals(type)) {
                addFormCaption(body, "选项（每行一个；可写  显示文字=发送值）");
                StringBuilder options = new StringBuilder();
                for (int i = 0; i < working.options.size(); i++) {
                    if (i > 0) options.append('\n');
                    CppOverlaySettings.Option option = working.options.get(i);
                    options.append(option.label.equals(option.value) ? option.label : option.label + "=" + option.value);
                }
                form.options = editText(options.toString(), "快速=fast\n稳定=stable", true);
                form.options.setFilters(new InputFilter[]{new InputFilter.LengthFilter(720)});
                body.addView(form.options, new LinearLayout.LayoutParams(-1, dp(112)));
                addFormCaption(body, "默认发送值（留空使用第一项）");
                form.radioDefault = editText(working.value, "例如 fast", false);
                form.radioDefault.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
                body.addView(form.radioDefault, new LinearLayout.LayoutParams(-1, dp(46)));
            }

            addFormCaption(body, "C++ 通信");
            TextView keyHint = CppUi.text(this, "键和事件名以字母开头，只含字母、数字、下划线，最多 24 字符。", 11, CppUi.MUTED, false);
            keyHint.setPadding(0, dp(2), 0, dp(4));
            body.addView(keyHint);
            form.key = editText(working.id, "例如 speed", false);
            form.key.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
            form.key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            body.addView(form.key, new LinearLayout.LayoutParams(-1, dp(46)));
            TextView keyExample = CppUi.text(this, cppUsageHint(working), 11, CppUi.ACCENT, false);
            keyExample.setTypeface(Typeface.MONOSPACE);
            keyExample.setPadding(dp(2), dp(4), 0, dp(2));
            body.addView(keyExample);
            addFormCaption(body, "事件名");
            form.eventName = editText(working.eventName, CppOverlaySettings.TYPE_BUTTON.equals(type) ? "click" : "change", false);
            form.eventName.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
            form.eventName.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            body.addView(form.eventName, new LinearLayout.LayoutParams(-1, dp(46)));
            TextView eventHint = CppUi.text(this, CppOverlaySettings.TYPE_BUTTON.equals(type)
                            ? "点按发送一次此事件；event 为事件名，id 为键，value 为 1。"
                            : "松手、选中或输入完成后发送此事件；每次调用也包含所有当前值。",
                    11, CppUi.MUTED, false);
            eventHint.setPadding(dp(2), dp(4), 0, dp(3));
            body.addView(eventHint);

            addFormCaption(body, "接收模块");
            List<String> targetNames = new ArrayList<>();
            final List<String> targetValues = new ArrayList<>();
            targetNames.add("自动 · 首个已开启模块（否则首个模块）");
            targetValues.add("auto");
            int selectedTarget = 0;
            for (int i = 0; i < project.modules.size(); i++) {
                CppProject.Module module = project.modules.get(i);
                targetNames.add(module.name + "  ·  " + module.id);
                targetValues.add(module.id);
                if (module.id.equals(working.target)) selectedTarget = i + 1;
            }
            form.target = new Spinner(this);
            ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, targetNames);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            form.target.setAdapter(adapter);
            form.target.setSelection(selectedTarget);
            form.target.setContentDescription("接收控件事件的 C++ 模块");
            body.addView(form.target, new LinearLayout.LayoutParams(-1, dp(48)));
            if (project.modules.isEmpty()) {
                TextView none = CppUi.text(this, "项目里还没有模块，控件值会保留，但暂时没有 C++ 模块可接收。", 11.5f, CppUi.WARN, false);
                none.setPadding(dp(2), dp(3), 0, dp(3));
                body.addView(none);
            }
        }

        final ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(body, new ViewGroup.LayoutParams(-1, -2));
        int maxHeight = Math.min(dp(540), Math.round(getResources().getDisplayMetrics().heightPixels * 0.67f));
        scroll.setLayoutParams(new ViewGroup.LayoutParams(-1, maxHeight));
        final AlertDialog dialog = new SheetBuilder(this)
                .setTitle((isNew ? "添加" : "编辑") + CppOverlaySettings.typeLabel(type))
                .setView(scroll).setNegativeButton("取消", null)
                .setPositiveButton(isNew ? "添加" : "保存", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (isNew) {
                if (commitWidgetForm(working, form, true, pageIndex, widgetIndex)) dialog.dismiss();
                return;
            }
            CppOverlaySettings.Widget previous = draft.pages.get(pageIndex).widgets.get(widgetIndex);
            String nextId = form.key == null ? previous.id : form.key.getText().toString().trim();
            String nextEvent = form.eventName == null ? previous.eventName : form.eventName.getText().toString().trim();
            List<String> affected = previous.id.equals(nextId) && previous.eventName.equals(nextEvent)
                    ? new ArrayList<>() : CppUiConsistency.affectedModules(project, previous.id, previous.eventName);
            if (affected.isEmpty()) {
                if (commitWidgetForm(working, form, false, pageIndex, widgetIndex)) dialog.dismiss();
                return;
            }
            new AlertDialog.Builder(this).setTitle("更新控件通信键？")
                    .setMessage("可能受影响的源码模块：\n• " + TextUtils.join("\n• ", affected)
                            + "\n\n保存后请检查并更新这些模块的 ID 或事件引用。")
                    .setNegativeButton("返回修改", null)
                    .setPositiveButton("仍然保存", (d, w) -> {
                        if (commitWidgetForm(working, form, false, pageIndex, widgetIndex)) dialog.dismiss();
                    }).show();
        });
    }

    private View scrollableForm(LinearLayout body) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(body, new ViewGroup.LayoutParams(-1, -2));
        scroll.setLayoutParams(new ViewGroup.LayoutParams(-1,
                Math.min(dp(430), Math.round(getResources().getDisplayMetrics().heightPixels * 0.56f))));
        return scroll;
    }

    private void addFormCaption(LinearLayout body, String text) {
        TextView caption = CppUi.text(this, text, 12, CppUi.INK, true);
        caption.setPadding(0, dp(11), 0, dp(4));
        body.addView(caption);
    }

    private ChoiceStrip formChoices(LinearLayout body, String[] labels, String[] values, String selected) {
        final ChoiceStrip strip = new ChoiceStrip();
        strip.values = values;
        strip.value = selected;
        strip.views = new TextView[labels.length];
        LinearLayout row = CppUi.row(this);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            final TextView button = choiceButton(labels[i]);
            strip.views[i] = button;
            button.setContentDescription(labels[i]);
            button.setOnClickListener(v -> { strip.value = values[index]; styleFormChoices(strip); });
            row.addView(button, new LinearLayout.LayoutParams(0, dp(40), 1));
            if (i < labels.length - 1) row.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        }
        body.addView(row);
        styleFormChoices(strip);
        return strip;
    }

    private void styleFormChoices(ChoiceStrip strip) {
        for (int i = 0; i < strip.views.length; i++) styleChoice(strip.views[i], strip.values[i].equals(strip.value));
    }

    private boolean commitWidgetForm(CppOverlaySettings.Widget working, WidgetForm f, boolean isNew,
                                     int pageIndex, int widgetIndex) {
        try {
            String type = working.type;
            CppOverlaySettings.Widget out = working.copy();
            if (CppOverlaySettings.TYPE_TEXT.equals(type)) {
                String text = CppOverlaySettings.normalizeMultiline(f.text.getText().toString(), 600);
                if (text.isEmpty()) { f.text.setError("请输入要显示的文字"); f.text.requestFocus(); return false; }
                out.text = text;
                out.style = f.style.value;
            } else if (CppOverlaySettings.TYPE_MODULES.equals(type)) {
                return true;
            } else {
                String key = f.key.getText().toString().trim();
                if (!validKey(key)) { f.key.setError("仅字母、数字、下划线；不能数字开头，最多 24 字符"); f.key.requestFocus(); return false; }
                for (int p = 0; p < draft.pages.size(); p++) {
                    List<CppOverlaySettings.Widget> widgets = draft.pages.get(p).widgets;
                    for (int i = 0; i < widgets.size(); i++) {
                        CppOverlaySettings.Widget existing = widgets.get(i);
                        if (!existing.id.equals(key)) continue;
                        boolean editedThis = !isNew && p == pageIndex && i == widgetIndex;
                        if (!editedThis) {
                            f.key.setError("已有控件使用这个键，请换一个"); f.key.requestFocus(); return false;
                        }
                    }
                }
                String label = CppOverlaySettings.normalizeLine(f.label.getText().toString(), 48, "");
                if (label.isEmpty()) { f.label.setError("请输入显示文字"); f.label.requestFocus(); return false; }
                String event = f.eventName.getText().toString().trim();
                if (!validKey(event)) { f.eventName.setError("事件名格式与键相同"); f.eventName.requestFocus(); return false; }
                out.id = key;
                out.label = label;
                out.eventName = event;
                int targetIndex = Math.max(0, Math.min(f.target.getSelectedItemPosition(), project.modules.size()));
                out.target = targetIndex == 0 ? "auto" : project.modules.get(targetIndex - 1).id;

                if (CppOverlaySettings.TYPE_BUTTON.equals(type)) {
                    out.style = f.style.value;
                } else if (CppOverlaySettings.TYPE_TOGGLE.equals(type) || CppOverlaySettings.TYPE_CHECKBOX.equals(type)) {
                    out.value = Boolean.toString(f.boolDefault.isChecked());
                } else if (CppOverlaySettings.TYPE_INPUT.equals(type)) {
                    out.hint = CppOverlaySettings.normalizeLine(f.hint.getText().toString(), 80, "输入内容");
                    out.value = CppOverlaySettings.normalizeInputValue(f.defaultValue.getText().toString(), 256);
                    out.inputType = f.inputType.value;
                } else if (CppOverlaySettings.TYPE_SLIDER.equals(type)) {
                    int min, max, step, initial;
                    try { min = Integer.parseInt(f.min.getText().toString().trim()); }
                    catch (Exception e) { f.min.setError("请输入整数"); f.min.requestFocus(); return false; }
                    try { max = Integer.parseInt(f.max.getText().toString().trim()); }
                    catch (Exception e) { f.max.setError("请输入整数"); f.max.requestFocus(); return false; }
                    try { step = Integer.parseInt(f.step.getText().toString().trim()); }
                    catch (Exception e) { f.step.setError("请输入正整数"); f.step.requestFocus(); return false; }
                    try { initial = Integer.parseInt(f.defaultValue.getText().toString().trim()); }
                    catch (Exception e) { f.defaultValue.setError("请输入整数"); f.defaultValue.requestFocus(); return false; }
                    if (min < -CppOverlaySettings.MAX_SLIDER_SPAN || max > CppOverlaySettings.MAX_SLIDER_SPAN) {
                        f.min.setError("范围需在 ±1000000 内"); f.min.requestFocus(); return false;
                    }
                    if (max <= min) { f.max.setError("最大值必须大于最小值"); f.max.requestFocus(); return false; }
                    if (max - min > CppOverlaySettings.MAX_SLIDER_SPAN) { f.max.setError("范围跨度最大 1000000"); f.max.requestFocus(); return false; }
                    if (step <= 0 || step > max - min) { f.step.setError("步长需为 1 到 " + (max - min)); f.step.requestFocus(); return false; }
                    out.min = min; out.max = max; out.step = step;
                    out.value = Integer.toString(CppOverlaySettings.sliderValue(out, Integer.toString(initial)));
                    out.unit = CppOverlaySettings.normalizeLine(f.unit.getText().toString(), 8, "");
                } else if (CppOverlaySettings.TYPE_RADIO.equals(type)) {
                    List<CppOverlaySettings.Option> parsed = new ArrayList<>();
                    String problem = parseRadioOptions(f.options.getText().toString(), parsed);
                    if (problem != null) { f.options.setError(problem); f.options.requestFocus(); return false; }
                    out.options = parsed;
                    String chosen = f.radioDefault.getText().toString().trim();
                    if (chosen.isEmpty()) chosen = parsed.get(0).value;
                    boolean found = false;
                    for (CppOverlaySettings.Option option : parsed) if (option.value.equals(chosen)) { found = true; break; }
                    if (!found) { f.radioDefault.setError("需与某个选项的发送值完全相同"); f.radioDefault.requestFocus(); return false; }
                    out.value = chosen;
                }
            }
            CppOverlaySettings settings = draft.normalized();
            CppOverlaySettings.Page page = settings.pages.get(pageIndex);
            if (isNew) page.widgets.add(out);
            else page.widgets.set(widgetIndex, out);
            draft = settings.normalized();
            selectedPage = pageIndex;
            CppOverlaySettings.Widget saved = draft.pages.get(pageIndex).widgets.get(isNew ? page.widgets.size() - 1 : widgetIndex);
            if (saved.interactive()) previewValues.put(saved.id, saved.value);
            rebuildPreservingScroll();
            return true;
        } catch (Exception failure) {
            toast("无法保存控件：" + failure.getMessage());
            return false;
        }
    }

    private static boolean validKey(String key) {
        return key != null && key.matches("[A-Za-z][A-Za-z0-9_]{0,23}");
    }

    private static String cppUsageHint(CppOverlaySettings.Widget widget) {
        if (CppOverlaySettings.TYPE_BUTTON.equals(widget.type))
            return "C++：ui.triggered(\"" + widget.eventName + "\")  ·  ui.id()=\"" + widget.id + "\"";
        if (CppOverlaySettings.TYPE_TOGGLE.equals(widget.type)
                || CppOverlaySettings.TYPE_CHECKBOX.equals(widget.type))
            return "C++：ui.boolean(\"" + widget.id + "\")";
        if (CppOverlaySettings.TYPE_SLIDER.equals(widget.type))
            return "C++：ui.integer(\"" + widget.id + "\")";
        return "C++：ui.text(\"" + widget.id + "\")";
    }

    private static String parseRadioOptions(String raw, List<CppOverlaySettings.Option> output) {
        String[] lines = raw.split("\\r?\\n");
        Set<String> values = new HashSet<>();
        for (String line : lines) {
            String entry = line.trim();
            if (entry.isEmpty()) continue;
            if (output.size() >= CppOverlaySettings.MAX_OPTIONS) return "最多 " + CppOverlaySettings.MAX_OPTIONS + " 个选项";
            String label, value;
            int eq = entry.indexOf('=');
            if (eq < 0) { label = entry; value = entry; }
            else { label = entry.substring(0, eq).trim(); value = entry.substring(eq + 1).trim(); }
            if (value.isEmpty()) return "发送值不能为空：" + entry;
            label = CppOverlaySettings.normalizeChoice(label, value);
            value = CppOverlaySettings.normalizeChoice(value, "");
            if (value.isEmpty()) return "发送值为空：" + entry;
            if (!values.add(value)) return "发送值重复：" + value;
            output.add(new CppOverlaySettings.Option(label, value));
        }
        if (output.size() < 2) return "至少填写两个选项，每行一个";
        return null;
    }

    // ---- Name sheets. -->

    private void nameSheet(String label, String hint, String initial, String confirm, final NameSave save) {
        final EditText input = editText(initial, hint, false);
        input.setSelectAllOnFocus(true);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(dp(20), dp(6), dp(20), dp(4));
        wrap.addView(input, new LinearLayout.LayoutParams(-1, dp(48)));
        final AlertDialog dialog = new SheetBuilder(this).setTitle(label).setView(wrap)
                .setNegativeButton("取消", null).setPositiveButton(confirm, null).show();
        final Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        positive.setOnClickListener(v -> {
            String value = input.getText().toString().trim();
            if (value.isEmpty()) { input.setError("请输入名称"); return; }
            try {
                save.save(value);
                dialog.dismiss();
            } catch (Exception e) { input.setError(e.getMessage()); }
        });
        input.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_DONE) { positive.performClick(); return true; }
            return false;
        });
        input.requestFocus();
        input.postDelayed(() -> {
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        }, 130);
    }

    // ---- Icon picker. -->

    private void pickIcon() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, REQ_PICK_ICON);
        } catch (Exception e) { toast("没有可用的图片选择器"); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQ_PICK_ICON || result != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        toast("正在处理自定义图标…");
        Thread worker = new Thread(() -> {
            try {
                final String encoded = encodeIcon(uri);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    draft.iconImage = encoded;
                    cachedIcon = null;
                    cachedIconSource = "";
                    rebuildPreservingScroll();
                    toast("已替换图标图片，保存后重新注入生效");
                });
            } catch (final Exception failure) {
                runOnUiThread(() -> {
                    if (!isFinishing()) toast("无法使用这张图片：" + failure.getMessage());
                });
            }
        }, "cpp-overlay-icon");
        worker.setDaemon(true);
        worker.start();
    }

    private String encodeIcon(Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("无法打开图片");
            BitmapFactory.decodeStream(input, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("不是可识别的图片");
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > 512) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap source;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("无法重新打开图片");
            source = BitmapFactory.decodeStream(input, null, options);
        }
        if (source == null) throw new IOException("图片解码失败");
        try {
            int edge = MAX_ICON_EDGE;
            while (edge >= 80) {
                Bitmap square = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(square);
                canvas.drawColor(Color.TRANSPARENT);
                float scale = Math.min((float) edge / source.getWidth(), (float) edge / source.getHeight());
                float w = source.getWidth() * scale, h = source.getHeight() * scale;
                float left = (edge - w) / 2f, top = (edge - h) / 2f;
                Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                canvas.drawBitmap(source, null, new RectF(left, top, left + w, top + h), paint);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                square.compress(Bitmap.CompressFormat.PNG, 100, bytes);
                square.recycle();
                String encoded = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
                if (encoded.length() <= MAX_ICON_RESULT) return encoded;
                edge = Math.round(edge * 0.78f);
            }
            throw new IOException("图片细节过多，压缩后仍超过图标大小限制，请换一张更简单的图");
        } finally {
            source.recycle();
        }
    }

    // ---- Save / leave. -->

    private void saveSettings() {
        try {
            CppOverlaySettings value = draft.normalized();
            project.overlay = value;
            project.save();
            draft = value.copy();
            original = draft.copy();
            setResult(RESULT_OK, new Intent().putExtra("overlaySaved", true));
            toast("悬浮窗方案已保存，重新注入后生效");
            finish();
        } catch (Exception failure) {
            toast("保存失败：" + failure.getMessage());
        }
    }

    private boolean dirty() {
        try { return !draft.normalized().toJson().toString().equals(original.toJson().toString()); }
        catch (Exception failure) { return true; }
    }

    private void attemptClose() {
        if (!dirty()) { finish(); return; }
        new AlertDialog.Builder(this).setTitle("保存悬浮窗样式？")
                .setMessage("还有尚未保存的修改，目前只影响实时预览。")
                .setPositiveButton("保存", (d, w) -> saveSettings())
                .setNeutralButton("放弃", (d, w) -> finish())
                .setNegativeButton("继续编辑", null).show();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this).setTitle("恢复推荐默认？")
                .setMessage("会清空当前草稿里的自定义页面、控件、图标和布局，恢复单页“主页”模块列表。\n"
                        + "只有点“保存方案”才会写入项目；也可以继续编辑或返回放弃。")
                .setNegativeButton("继续编辑", null).setPositiveButton("恢复默认草稿", (d, w) -> {
                    draft = new CppOverlaySettings().normalized();
                    selectedPage = 0;
                    previewValues.clear();
                    previewLastEvent = "";
                    previewRunning = false;
                    previewExpanded = false;
                    rebuildScreen();
                    toast("已恢复默认草稿，尚未保存");
                }).show();
    }

    @Override public void onBackPressed() { attemptClose(); }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        renderPreviewKeepingScroll();
    }

    private Drawable press(Drawable content, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    private GradientDrawable rounded(int fill, float radius, int strokeColor, float strokeWidth) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeWidth > 0) d.setStroke(Math.round(strokeWidth), strokeColor);
        return d;
    }

    private GradientDrawable oval(int fill, int stroke, int strokePx) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(fill);
        shape.setStroke(strokePx, stroke);
        return shape;
    }

    private int dp(float value) { return CppUi.dp(this, Math.round(value)); }
    private void toast(String value) { Toast.makeText(this, value, Toast.LENGTH_LONG).show(); }
}
