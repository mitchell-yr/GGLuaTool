package com.ggtool.inject;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * Injected only into a copy of the target APK. A provider installs this
 * lifecycle observer; while a target Activity is visible it owns one overlay.
 * The master OFF state never initializes ModuleRuntime.
 *
 * <p>The overlay is still one window. Collapsed it is one 48dp badge inside a
 * 56dp touch target; tapping opens the panel, dragging moves either state and
 * a long press hides the window for the current foreground session without
 * stopping already scheduled modules. The panel renders the preset's pages and
 * controls. Module invocations keep the old {@code "overlay-on"} input when no
 * interactive control exists; otherwise they receive a small JSON document
 * with the current control values and an optional UI event.</p>
 */
public final class InjectionOverlay implements Application.ActivityLifecycleCallbacks, ComponentCallbacks {
    private static final String TAG = "GGToolOverlay";
    private static final String UI_PREFS = "ggtool_overlay_ui";
    private static final int ICON_DP = 48;
    private static final int BUBBLE_WINDOW_DP = 56;
    private static final int PANEL_PADDING_DP = 14;
    private static final int MAX_CONTENT_DP = 360;

    private static final Object INSTALL_LOCK = new Object();
    private static InjectionOverlay instance;

    private static final class Module {
        String id, name, library;
        boolean enabled;
        long intervalMs;
        int count;
        long nextDue;
        boolean running;
        String state = "待运行";
        Switch toggle;
        TextView status;
        // Latest unread control event. One per module is enough because every
        // request also carries a complete snapshot of all current values.
        boolean eventPending;
        String eventName = "", eventId = "", eventValue = "";
        long eventSeq;
    }

    private static final class Request {
        final long seq, eventSeq;
        final String page, event, id, value;

        Request(long seq, long eventSeq, String page, String event, String id, String value) {
            this.seq = seq;
            this.eventSeq = eventSeq;
            this.page = page;
            this.event = event;
            this.id = id;
            this.value = value;
        }
    }

    private final Context app;
    private final WindowManager windows;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService executor;
    private final Object stateLock = new Object();
    private final List<Module> modules = new ArrayList<>();
    private final SharedPreferences uiPrefs;
    /** Guarded by stateLock. Values of toggle/checkbox/input/slider/radio. */
    private final Map<String, String> uiValues = new LinkedHashMap<>();
    private final Map<String, String> inputStarts = new HashMap<>();

    private OverlayOptions options = OverlayOptions.from(null);

    private FrameLayout root;
    private FrameLayout bubbleRoot;
    private TextView bubbleMark;
    private ImageView bubbleIcon;
    private View bubbleDot;
    private LinearLayout panel;
    private TextView master;
    private Switch masterSwitch;
    private TextView summary;
    private ScrollView contentScroll;
    private LinearLayout pageContent;
    private LinearLayout moduleRows;
    private final List<TextView> pageTabs = new ArrayList<>();
    private boolean buildingPanel;
    private boolean suppressControls;
    private int lastDotColor = -1;
    private int activePageIndex;
    private String activePageId;
    private EditText activeInput;
    private boolean focusableForInput;

    private WindowManager.LayoutParams params;
    private boolean attached;
    private boolean windowAdded;
    private boolean expanded;
    private boolean hidden;
    private boolean warnedPermission;
    private int startedActivities;
    private int touchSlop;

    // Shared by the bubble and the expanded panel's drag handle. Only one can be
    // the target of a gesture at a time.
    private boolean dragMoved;
    private boolean longPressFired;
    private float downRawX, downRawY;
    private int dragStartX, dragStartY;
    private final Runnable longPressHide = new Runnable() {
        @Override public void run() {
            if (!windowAdded || dragMoved || longPressFired) return;
            longPressFired = true;
            if (root != null) root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            hideForForeground();
        }
    };
    private final View.OnTouchListener chromeTouch = new View.OnTouchListener() {
        @Override public boolean onTouch(View view, MotionEvent event) {
            if (!windowAdded || params == null) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragMoved = false;
                    longPressFired = false;
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    dragStartX = params.x;
                    dragStartY = params.y;
                    main.removeCallbacks(longPressHide);
                    main.postDelayed(longPressHide, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - downRawX;
                    float dy = event.getRawY() - downRawY;
                    if (!dragMoved && Math.hypot(dx, dy) > touchSlop) {
                        dragMoved = true;
                        main.removeCallbacks(longPressHide);
                    }
                    if (dragMoved) moveWindow(dragStartX + Math.round(dx), dragStartY + Math.round(dy));
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    main.removeCallbacks(longPressHide);
                    if (longPressFired || !windowAdded) return true;
                    if (dragMoved) {
                        savePosition(size());
                        Log.i(TAG, "OVERLAY_DRAG x=" + params.x + " y=" + params.y
                                + " expanded=" + expanded);
                    } else {
                        toggleExpanded();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    main.removeCallbacks(longPressHide);
                    if (dragMoved && windowAdded) savePosition(size());
                    return true;
                default:
                    return true;
            }
        }
    };

    // Guarded by stateLock.
    private boolean active;
    private int generation;
    private ScheduledFuture<?> ticker;
    private long uiSeq;

    public static void install(Context context) {
        Context app = context.getApplicationContext();
        if (!(app instanceof Application)) {
            Log.e(TAG, "INSTALL_FAILED applicationContext is not Application");
            return;
        }
        InjectionOverlay created;
        synchronized (INSTALL_LOCK) {
            if (instance != null) return;
            created = new InjectionOverlay(app);
            instance = created;
        }
        ((Application) app).registerActivityLifecycleCallbacks(created);
        app.registerComponentCallbacks(created);
        Log.i(TAG, "INSTALL pid=" + Process.myPid() + " canDraw="
                + Settings.canDrawOverlays(app) + " modules=" + created.modules.size()
                + " overlay=" + created.options.logSummary());
    }

    private InjectionOverlay(Context app) {
        this.app = app;
        this.windows = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        this.uiPrefs = app.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE);
        this.touchSlop = ViewConfiguration.get(app).getScaledTouchSlop();
        this.executor = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            @Override public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "ggtool-module-runner");
                thread.setDaemon(true);
                return thread;
            }
        });
        loadModules();
        loadControlValues();
    }

    private void loadModules() {
        try (InputStream input = app.getAssets().open("ggtool_inject.json")) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = input.read(buffer)) != -1; ) {
                if (bytes.size() + n > 1024 * 1024) throw new Exception("config too large");
                bytes.write(buffer, 0, n);
            }
            JSONObject config = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            try {
                options = OverlayOptions.from(config.optJSONObject("overlay"));
            } catch (Throwable badOverlay) {
                Log.w(TAG, "OVERLAY_OPTIONS_INVALID", badOverlay);
                options = OverlayOptions.from(null);
            }
            JSONArray array = config.getJSONArray("modules");
            for (int i = 0; i < array.length(); i++) {
                JSONObject value = array.getJSONObject(i);
                Module module = new Module();
                module.id = value.getString("id");
                module.name = value.getString("name");
                module.library = value.getString("library");
                module.enabled = value.optBoolean("enabled", true);
                module.intervalMs = Math.max(0, value.optLong("intervalMs", 0));
                if (module.name.length() > 60) module.name = module.name.substring(0, 60);
                if (!module.library.matches("[A-Za-z0-9_.-]+\\.so"))
                    throw new Exception("invalid library name");
                modules.add(module);
            }
            Log.i(TAG, "CONFIG modules=" + modules.size() + " overlay=" + options.logSummary());
        } catch (Throwable failure) {
            Log.e(TAG, "CONFIG_FAILED", failure);
        }
    }

    private void loadControlValues() {
        synchronized (stateLock) {
            uiValues.clear();
            for (OverlayOptions.Page page : options.pages) {
                for (OverlayOptions.Widget widget : page.widgets) {
                    if (!widget.interactive() || OverlayOptions.TYPE_BUTTON.equals(widget.type)) continue;
                    String saved = uiPrefs.getString("value_" + widget.id, null);
                    uiValues.put(widget.id, normalizeValue(widget, saved == null ? widget.value : saved));
                }
            }
        }
    }

    @Override public void onActivityStarted(Activity activity) {
        startedActivities++;
        attachOverlay();
    }

    @Override public void onActivityStopped(Activity activity) {
        if (startedActivities > 0) startedActivities--;
        if (startedActivities == 0) detachOverlay();
    }

    private void attachOverlay() {
        if (attached || startedActivities == 0) return;
        if (!Settings.canDrawOverlays(app)) {
            if (!warnedPermission) {
                warnedPermission = true;
                Log.w(TAG, "OVERLAY_PERMISSION_MISSING package=" + app.getPackageName());
                Toast.makeText(app, "GGTool: 请先给此应用开启悬浮窗权限", Toast.LENGTH_LONG).show();
            }
            return;
        }
        try {
            hidden = false;
            expanded = false;
            lastDotColor = -1;
            activePageId = null;
            focusableForInput = false;
            activeInput = null;
            buildChrome();
            int[] screen = size();
            params = new WindowManager.LayoutParams(
                    dp(BUBBLE_WINDOW_DP), dp(BUBBLE_WINDOW_DP),
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.START;
            int[] start = storedPosition(screen, dp(BUBBLE_WINDOW_DP), dp(BUBBLE_WINDOW_DP));
            if (start == null) {
                int margin = dp(10);
                start = new int[]{
                        options.leftAnchored() ? margin : screen[0] - dp(BUBBLE_WINDOW_DP) - margin,
                        options.topAnchored() ? safeTop() + dp(12)
                                : screen[1] - dp(BUBBLE_WINDOW_DP) - safeBottom() - dp(16)
                };
            }
            params.x = start[0];
            params.y = start[1];
            clampCurrentWindow();
            windows.addView(root, params);
            windowAdded = true;
            attached = true;
            updateBubbleDot();
            Log.i(TAG, "OVERLAY_ATTACHED pid=" + Process.myPid() + " package="
                    + app.getPackageName() + " expanded=false x=" + params.x + " y=" + params.y
                    + " overlay=" + options.logSummary());
        } catch (Throwable failure) {
            Log.e(TAG, "OVERLAY_ATTACH_FAILED", failure);
            cleanupChrome();
            attached = false;
            windowAdded = false;
        }
    }

    private void detachOverlay() {
        if (!attached) return;
        setActive(false);
        finishInput(true);
        removeOverlayWindow();
        attached = false;
        expanded = false;
        hidden = false;
        params = null;
        cleanupChrome();
        Log.i(TAG, "OVERLAY_DETACHED pid=" + Process.myPid());
    }

    private void cleanupChrome() {
        root = null;
        bubbleRoot = null;
        bubbleMark = null;
        bubbleIcon = null;
        bubbleDot = null;
        panel = null;
        master = null;
        masterSwitch = null;
        summary = null;
        contentScroll = null;
        pageContent = null;
        moduleRows = null;
        pageTabs.clear();
        buildingPanel = false;
        suppressControls = false;
        lastDotColor = -1;
        activeInput = null;
        inputStarts.clear();
        for (Module m : modules) { m.toggle = null; m.status = null; }
    }

    private void removeOverlayWindow() {
        main.removeCallbacks(longPressHide);
        if (windowAdded && root != null) {
            try {
                windows.removeViewImmediate(root);
            } catch (Throwable failure) {
                Log.w(TAG, "OVERLAY_REMOVE_FAILED", failure);
            }
        }
        windowAdded = false;
    }

    // ---- Chrome. -->

    private void buildChrome() {
        for (Module m : modules) { m.toggle = null; m.status = null; }
        pageTabs.clear();
        lastDotColor = -1;
        focusableForInput = false;
        activeInput = null;
        inputStarts.clear();

        root = new FrameLayout(app);
        bubbleRoot = buildBubble();
        root.addView(bubbleRoot, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        panel = buildPanel();
        panel.setVisibility(View.GONE);
        root.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.requestLayout();
    }

    private FrameLayout buildBubble() {
        FrameLayout bubble = new FrameLayout(app);
        bubble.setContentDescription("GGTool 调试悬浮窗，单击展开，长按隐藏");
        bubbleMark = new TextView(app);
        bubbleMark.setText(options.icon);
        bubbleMark.setGravity(Gravity.CENTER);
        bubbleMark.setIncludeFontPadding(false);
        // Use physical dp here: the badge must stay 48dp even with a large system font.
        bubbleMark.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(22));
        bubbleMark.setTypeface(Typeface.DEFAULT_BOLD);
        bubbleMark.setTextColor(options.accentColor());
        bubbleMark.setBackground(oval(options.cardColor(), options.accentColor(), dp(2)));
        bubbleMark.setElevation(dp(3));
        FrameLayout.LayoutParams markParams = new FrameLayout.LayoutParams(dp(ICON_DP), dp(ICON_DP), Gravity.CENTER);
        bubble.addView(bubbleMark, markParams);

        if (options.hasImageIcon()) {
            Bitmap bitmap = decodeIcon(options.iconImage);
            if (bitmap != null) {
                bubbleIcon = new ImageView(app);
                bubbleIcon.setImageBitmap(bitmap);
                bubbleIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                bubbleIcon.setPadding(dp(4), dp(4), dp(4), dp(4));
                bubbleIcon.setBackground(oval(options.cardColor(), options.accentColor(), dp(2)));
                bubbleIcon.setElevation(dp(3));
                bubbleIcon.setContentDescription("自定义悬浮窗图标");
                bubble.addView(bubbleIcon, new FrameLayout.LayoutParams(dp(ICON_DP), dp(ICON_DP), Gravity.CENTER));
                bubbleMark.setVisibility(View.GONE);
            }
        }

        bubbleDot = new View(app);
        FrameLayout.LayoutParams dotParams = new FrameLayout.LayoutParams(
                dp(11), dp(11), Gravity.END | Gravity.BOTTOM);
        dotParams.setMargins(0, 0, dp(4), dp(4));
        bubble.addView(bubbleDot, dotParams);
        bubbleDot.setElevation(dp(6));
        bubbleDot.setVisibility(options.stateDot ? View.VISIBLE : View.GONE);

        bubble.setOnTouchListener(chromeTouch);
        return bubble;
    }

    private Bitmap decodeIcon(String base64) {
        if (base64 == null || base64.isEmpty()) return null;
        try {
            byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
            if (bytes == null || bytes.length == 0 || bytes.length > 140000) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                    || bounds.outWidth > 1024 || bounds.outHeight > 1024) return null;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Throwable badImage) {
            Log.w(TAG, "ICON_IMAGE_INVALID", badImage);
            return null;
        }
    }

    private LinearLayout buildPanel() {
        final float scale = options.fontScale();
        buildingPanel = true;
        LinearLayout card = new LinearLayout(app);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(PANEL_PADDING_DP), dp(12), dp(PANEL_PADDING_DP), dp(12));
        GradientDrawable background = new GradientDrawable();
        background.setColor(options.cardWithOpacity());
        background.setCornerRadius(dp(18));
        background.setStroke(dp(1), options.accentColor());
        card.setBackground(background);
        card.setElevation(dp(10));

        LinearLayout header = new LinearLayout(app);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setContentDescription("拖动可移动悬浮窗，单击折叠，长按隐藏");
        header.setOnTouchListener(chromeTouch);
        TextView grip = text("⋮⋮", 15f * scale, options.mutedColor(), true);
        grip.setPadding(0, dp(4), dp(6), dp(4));
        header.addView(grip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView title = text(options.title, 14f * scale, options.accentColor(), true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView count = text(modules.size() + " 个模块", 10f * scale, options.mutedColor(), false);
        count.setPadding(dp(6), 0, 0, 0);
        header.addView(count);
        card.addView(header);

        LinearLayout masterRow = new LinearLayout(app);
        masterRow.setGravity(Gravity.CENTER_VERTICAL);
        masterRow.setPadding(0, dp(5), 0, dp(2));
        master = text("启用注入", 15f * scale, options.textColor(), true);
        masterRow.addView(master, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        masterSwitch = new Switch(app);
        masterSwitch.setChecked(false);
        masterSwitch.setShowText(false);
        tintSwitch(masterSwitch);
        masterSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton button, boolean checked) {
                if (!suppressControls) setActive(checked);
            }
        });
        masterRow.addView(masterSwitch, new LinearLayout.LayoutParams(dp(54), dp(42)));
        card.addView(masterRow);

        summary = text("", 11f * scale, options.mutedColor(), false);
        summary.setPadding(0, 0, 0, dp(5));
        summary.setVisibility(options.summary ? View.VISIBLE : View.GONE);
        card.addView(summary);

        View divider = new View(app);
        divider.setBackgroundColor(options.trackColor());
        card.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        if (options.pages.size() > 1) {
            HorizontalScrollView strip = new HorizontalScrollView(app);
            strip.setHorizontalScrollBarEnabled(false);
            strip.setFillViewport(false);
            strip.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout tabs = new LinearLayout(app);
            tabs.setOrientation(LinearLayout.HORIZONTAL);
            tabs.setPadding(0, dp(9), 0, dp(2));
            for (int i = 0; i < options.pages.size(); i++) {
                final int index = i;
                TextView tab = new TextView(app);
                tab.setSingleLine(true);
                tab.setGravity(Gravity.CENTER);
                tab.setTypeface(Typeface.DEFAULT_BOLD);
                tab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f * scale);
                tab.setMinHeight(dp(34));
                tab.setPadding(dp(12), 0, dp(12), 0);
                tab.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { selectPage(index); }
                });
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
                tp.rightMargin = dp(6);
                tabs.addView(tab, tp);
                pageTabs.add(tab);
            }
            strip.addView(tabs, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams stripParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            stripParams.bottomMargin = dp(5);
            card.addView(strip, stripParams);
        }

        int index = 0;
        for (int i = 0; i < options.pages.size(); i++) {
            if (options.pages.get(i).id.equals(activePageId)) { index = i; break; }
        }
        activePageIndex = index;
        activePageId = options.pages.get(index).id;

        ScrollView scroll = new ScrollView(app);
        contentScroll = scroll;
        scroll.setFillViewport(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        pageContent = new LinearLayout(app);
        pageContent.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(pageContent, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int innerWidth = Math.max(dp(160), currentPanelWidth() - dp(PANEL_PADDING_DP * 2));
        card.addView(scroll, new LinearLayout.LayoutParams(innerWidth, dp(48)));
        stylePageTabs();
        renderSelectedPage();
        updateSummary();
        fitContentHeight();
        buildingPanel = false;
        return card;
    }

    private void stylePageTabs() {
        for (int i = 0; i < pageTabs.size(); i++) {
            TextView tab = pageTabs.get(i);
            OverlayOptions.Page page = options.pages.get(i);
            boolean selected = i == activePageIndex;
            tab.setText(page.title);
            tab.setTextColor(selected ? options.onAccentColor() : options.mutedColor());
            GradientDrawable background = rounded(selected ? options.accentColor() : options.controlFillColor(),
                    dp(17), selected ? 0 : options.trackColor(), dp(1));
            tab.setBackground(new RippleDrawable(ColorStateList.valueOf(
                    selected ? 0x22000000 : 0x22FFFFFF), background, null));
            tab.setContentDescription((selected ? "当前页面：" : "切换到页面：") + page.title);
        }
    }

    private void selectPage(int index) {
        if (index < 0 || index >= options.pages.size() || index == activePageIndex) return;
        finishInput(true);
        activePageIndex = index;
        activePageId = options.pages.get(index).id;
        stylePageTabs();
        renderSelectedPage();
        fitContentHeight();
        Log.i(TAG, "OVERLAY_PAGE id=" + activePageId + " index=" + index);
    }

    private void renderSelectedPage() {
        if (pageContent == null) return;
        pageContent.removeAllViews();
        moduleRows = null;
        for (Module module : modules) { module.toggle = null; module.status = null; }
        OverlayOptions.Page page = options.pages.get(activePageIndex);
        suppressControls = true;
        if (page.widgets.isEmpty()) {
            TextView empty = text("这一页还没有控件", 12f * options.fontScale(), options.mutedColor(), false);
            empty.setPadding(0, dp(18), 0, dp(18));
            empty.setGravity(Gravity.CENTER);
            pageContent.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            for (OverlayOptions.Widget widget : page.widgets) addWidget(pageContent, widget);
        }
        suppressControls = false;
    }

    private void addWidget(LinearLayout parent, final OverlayOptions.Widget widget) {
        final float scale = options.fontScale();
        if (OverlayOptions.TYPE_TEXT.equals(widget.type)) {
            boolean section = "section".equals(widget.style);
            boolean caption = "caption".equals(widget.style);
            float size = (section ? 12f : caption ? 11f : 12.5f) * scale;
            int color = section ? options.accentColor() : caption ? options.mutedColor() : options.textColor();
            TextView label = text(widget.text, size, color, section);
            label.setLineSpacing(0f, 1.18f);
            label.setPadding(0, dp(section ? 12 : 7), 0, dp(caption ? 5 : 3));
            parent.addView(label, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return;
        }
        if (OverlayOptions.TYPE_MODULES.equals(widget.type)) {
            addModulesWidget(parent);
            return;
        }
        if (OverlayOptions.TYPE_BUTTON.equals(widget.type)) {
            TextView button = text(widget.label, 12.5f * scale,
                    "primary".equals(widget.style) ? options.onAccentColor() : options.accentColor(), true);
            button.setGravity(Gravity.CENTER);
            button.setMinHeight(dp(42));
            button.setPadding(dp(12), dp(6), dp(12), dp(6));
            GradientDrawable fill = rounded("primary".equals(widget.style)
                            ? options.accentColor() : options.controlFillColor(), dp(12),
                    "primary".equals(widget.style) ? 0 : options.accentColor(), dp(1));
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(
                    "primary".equals(widget.style) ? 0x33000000 : 0x33FFFFFF), fill, null));
            button.setClickable(true);
            button.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    dispatchControlEvent(widget, "1");
                }
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bp.topMargin = dp(7);
            bp.bottomMargin = dp(5);
            parent.addView(button, bp);
            return;
        }
        if (OverlayOptions.TYPE_TOGGLE.equals(widget.type)) {
            LinearLayout row = new LinearLayout(app);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(2));
            TextView label = text(widget.label, 13f * scale, options.textColor(), false);
            row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            final Switch toggle = new Switch(app);
            toggle.setShowText(false);
            tintSwitch(toggle);
            toggle.setChecked(flagValue(widget, currentValue(widget)));
            toggle.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(CompoundButton button, boolean checked) {
                    if (!suppressControls) {
                        storeControlValue(widget, Boolean.toString(checked));
                        dispatchControlEvent(widget, Boolean.toString(checked));
                    }
                }
            });
            row.addView(toggle, new LinearLayout.LayoutParams(dp(52), dp(40)));
            moduleToggle(widget, toggle);
            parent.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return;
        }
        if (OverlayOptions.TYPE_CHECKBOX.equals(widget.type)) {
            final CheckBox box = new CheckBox(app);
            box.setText(widget.label);
            box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * scale);
            box.setTextColor(options.textColor());
            box.setButtonTintList(ColorStateList.valueOf(options.accentColor()));
            box.setPadding(0, dp(3), 0, dp(3));
            box.setChecked(flagValue(widget, currentValue(widget)));
            box.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(CompoundButton button, boolean checked) {
                    if (!suppressControls) {
                        storeControlValue(widget, Boolean.toString(checked));
                        dispatchControlEvent(widget, Boolean.toString(checked));
                    }
                }
            });
            parent.addView(box, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return;
        }
        if (OverlayOptions.TYPE_INPUT.equals(widget.type)) {
            addInputWidget(parent, widget);
            return;
        }
        if (OverlayOptions.TYPE_SLIDER.equals(widget.type)) {
            addSliderWidget(parent, widget);
            return;
        }
        if (OverlayOptions.TYPE_RADIO.equals(widget.type)) addRadioWidget(parent, widget);
    }

    private void moduleToggle(OverlayOptions.Widget widget, Switch toggle) {
        // Keeps a strong reference through the view tag only while it lives.
        toggle.setTag(widget.id);
    }

    private void addModulesWidget(LinearLayout parent) {
        final float scale = options.fontScale();
        if (modules.isEmpty()) {
            TextView empty = text("注入包中没有模块", 12f * scale, options.mutedColor(), false);
            empty.setPadding(0, dp(10), 0, dp(6));
            parent.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return;
        }
        LinearLayout rows = new LinearLayout(app);
        rows.setOrientation(LinearLayout.VERTICAL);
        moduleRows = rows;
        for (final Module module : modules) {
            LinearLayout row = new LinearLayout(app);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(8), 0, dp(5));
            LinearLayout head = new LinearLayout(app);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(module.name, 13f * scale, options.textColor(), true);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            head.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Switch toggle = new Switch(app);
            toggle.setShowText(false);
            toggle.setChecked(module.enabled);
            tintSwitch(toggle);
            toggle.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(CompoundButton button, boolean checked) {
                    if (!suppressControls) moduleEnabledChanged(module, checked);
                }
            });
            head.addView(toggle, new LinearLayout.LayoutParams(dp(52), dp(38)));
            row.addView(head);
            module.toggle = toggle;
            TextView status = text("", 11f * scale, options.mutedColor(), false);
            status.setLineSpacing(0f, 1.08f);
            status.setPadding(0, 0, dp(30), 0);
            row.addView(status);
            module.status = status;
            updateRow(module);
            rows.addView(row);
        }
        parent.addView(rows, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addInputWidget(final LinearLayout parent, final OverlayOptions.Widget widget) {
        final float scale = options.fontScale();
        LinearLayout block = new LinearLayout(app);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(6), 0, dp(3));
        TextView label = text(widget.label, 12f * scale, options.textColor(), true);
        label.setPadding(0, 0, 0, dp(4));
        block.addView(label, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final EditText field = new EditText(app);
        field.setSingleLine(true);
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * scale);
        field.setTextColor(options.textColor());
        field.setHintTextColor(options.mutedColor());
        field.setHint(widget.hint);
        field.setBackground(rounded(options.controlFillColor(), dp(10), options.trackColor(), dp(1)));
        field.setPadding(dp(10), dp(7), dp(10), dp(7));
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(256)});
        if ("number".equals(widget.inputType)) {
            field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                    | InputType.TYPE_NUMBER_FLAG_SIGNED);
        } else if ("password".equals(widget.inputType)) {
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        } else {
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        }
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setText(currentValue(widget));
        field.setSelection(field.getText().length());
        field.setContentDescription("输入控件：" + widget.label);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                if (!suppressControls) storeControlValue(widget, s.toString());
            }
        });
        field.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) {
                    activeInput = field;
                    inputStarts.put(widget.id, currentValue(widget));
                    setWindowFocusable(true);
                    field.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (activeInput != field || !windowAdded) return;
                            field.requestFocus();
                            InputMethodManager imm = (InputMethodManager) app.getSystemService(Context.INPUT_METHOD_SERVICE);
                            if (imm != null) imm.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT);
                        }
                    }, 120);
                } else {
                    String before = inputStarts.remove(widget.id);
                    String now = currentValue(widget);
                    if (activeInput == field) {
                        activeInput = null;
                        InputMethodManager imm = (InputMethodManager) app.getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) imm.hideSoftInputFromWindow(field.getWindowToken(), 0);
                        setWindowFocusable(false);
                    }
                    if (before != null && !before.equals(now)) dispatchControlEvent(widget, now);
                }
            }
        });
        field.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    field.clearFocus();
                    return true;
                }
                return false;
            }
        });
        block.addView(field, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(block, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addSliderWidget(final LinearLayout parent, final OverlayOptions.Widget widget) {
        final float scale = options.fontScale();
        final int steps = Math.max(1, (widget.max - widget.min) / widget.step);
        LinearLayout block = new LinearLayout(app);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(6), 0, dp(3));
        LinearLayout head = new LinearLayout(app);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = text(widget.label, 12f * scale, options.textColor(), true);
        head.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final TextView display = text("", 12f * scale, options.accentColor(), true);
        head.addView(display);
        block.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final int start = OverlayOptions.sliderValue(widget, currentValue(widget));
        final SeekBar seek = new SeekBar(app);
        seek.setMax(steps);
        seek.setProgress((start - widget.min) / widget.step);
        seek.setProgressTintList(ColorStateList.valueOf(options.accentColor()));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(options.trackColor()));
        seek.setThumbTintList(ColorStateList.valueOf(options.accentColor()));
        seek.setContentDescription("滑杆：" + widget.label);
        display.setText(sliderLabel(widget, start));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int actual = widget.min + progress * widget.step;
                display.setText(sliderLabel(widget, actual));
                if (fromUser && !suppressControls) storeControlValue(widget, Integer.toString(actual));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                if (!suppressControls) {
                    int actual = widget.min + seekBar.getProgress() * widget.step;
                    dispatchControlEvent(widget, Integer.toString(actual));
                }
            }
        });
        block.addView(seek, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(block, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private String sliderLabel(OverlayOptions.Widget widget, int value) {
        return Integer.toString(value) + (widget.unit.isEmpty() ? "" : " " + widget.unit);
    }

    private void addRadioWidget(final LinearLayout parent, final OverlayOptions.Widget widget) {
        final float scale = options.fontScale();
        LinearLayout block = new LinearLayout(app);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(6), 0, dp(3));
        TextView label = text(widget.label, 12f * scale, options.textColor(), true);
        block.addView(label, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final RadioGroup group = new RadioGroup(app);
        group.setOrientation(RadioGroup.VERTICAL);
        String current = currentValue(widget);
        for (final OverlayOptions.Option option : widget.options) {
            RadioButton button = new RadioButton(app);
            button.setId(View.generateViewId());
            button.setText(option.label);
            button.setTag(option.value);
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * scale);
            button.setTextColor(options.textColor());
            button.setButtonTintList(ColorStateList.valueOf(options.accentColor()));
            button.setChecked(option.value.equals(current));
            button.setPadding(0, dp(2), 0, dp(2));
            group.addView(button, new RadioGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        group.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup radioGroup, int checkedId) {
                if (suppressControls) return;
                View chosen = radioGroup.findViewById(checkedId);
                if (chosen == null || !(chosen.getTag() instanceof String)) return;
                String value = (String) chosen.getTag();
                storeControlValue(widget, value);
                dispatchControlEvent(widget, value);
            }
        });
        block.addView(group, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(block, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private boolean flagValue(OverlayOptions.Widget widget, String value) {
        return "true".equalsIgnoreCase(value);
    }

    private String currentValue(OverlayOptions.Widget widget) {
        synchronized (stateLock) {
            String value = uiValues.get(widget.id);
            return value == null ? normalizeValue(widget, widget.value) : value;
        }
    }

    private String normalizeValue(OverlayOptions.Widget widget, String raw) {
        if (OverlayOptions.TYPE_TOGGLE.equals(widget.type) || OverlayOptions.TYPE_CHECKBOX.equals(widget.type))
            return Boolean.toString("true".equalsIgnoreCase(raw));
        if (OverlayOptions.TYPE_SLIDER.equals(widget.type))
            return Integer.toString(OverlayOptions.sliderValue(widget, raw));
        if (OverlayOptions.TYPE_RADIO.equals(widget.type)) {
            if (raw != null) for (OverlayOptions.Option option : widget.options)
                if (option.value.equals(raw)) return raw;
            return widget.options.isEmpty() ? "" : widget.options.get(0).value;
        }
        if (OverlayOptions.TYPE_INPUT.equals(widget.type)) {
            String value = raw == null ? "" : raw.replaceAll("[\\r\\n\\t]+", " ")
                    .replaceAll("[\\p{Cntrl}]", " ");
            return value.length() <= 256 ? value : value.substring(0, 256);
        }
        return raw == null ? "" : raw;
    }

    private boolean storeControlValue(OverlayOptions.Widget widget, String raw) {
        String value = normalizeValue(widget, raw);
        boolean changed;
        synchronized (stateLock) {
            String old = uiValues.get(widget.id);
            changed = !value.equals(old);
            uiValues.put(widget.id, value);
        }
        if (changed) uiPrefs.edit().putString("value_" + widget.id, value).apply();
        return changed;
    }

    /** Deliver a tap/commit to one C++ module. Values remain readable even while OFF. */
    private void dispatchControlEvent(OverlayOptions.Widget widget, String rawValue) {
        String value = normalizeValue(widget, rawValue);
        Module target = null;
        if (widget.target != null && !"auto".equals(widget.target)) {
            for (Module module : modules) if (module.id.equals(widget.target)) { target = module; break; }
        }
        if (target == null) {
            for (Module module : modules) if (module.enabled) { target = module; break; }
        }
        if (target == null && !modules.isEmpty()) target = modules.get(0);
        if (target == null) {
            Log.i(TAG, "UI_EVENT_IGNORED key=" + widget.id + " reason=no-module");
            return;
        }
        boolean nowActive;
        long seq;
        synchronized (stateLock) {
            seq = ++uiSeq;
            nowActive = active;
            target.eventPending = true;
            target.eventName = widget.eventName;
            target.eventId = widget.id;
            target.eventValue = value;
            target.eventSeq = seq;
            if (active) {
                target.nextDue = SystemClock.uptimeMillis();
                if (!target.running) target.state = "等待控件事件";
            }
        }
        Log.i(TAG, "UI_EVENT key=" + widget.id + " event=" + widget.eventName + " value=" + oneLine(value)
                + " target=" + target.id + " seq=" + seq + " active=" + nowActive);
        updateAllRows();
    }

    /**
     * Height of the bound page, rather than a fixed list height. Every page is
     * laid out with the same exact inner width used by the real window; the
     * ScrollView takes the measured height up to MAX_CONTENT_DP and scrolls
     * beyond that. A text/status update calls this again so nothing is clipped.
     */
    private void fitContentHeight() {
        if (contentScroll == null || pageContent == null) return;
        int innerWidth = Math.max(dp(160), currentPanelWidth() - dp(PANEL_PADDING_DP * 2));
        pageContent.measure(View.MeasureSpec.makeMeasureSpec(innerWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int wanted = Math.min(dp(MAX_CONTENT_DP), Math.max(dp(48), pageContent.getMeasuredHeight() + dp(2)));
        ViewGroup.LayoutParams listParams = contentScroll.getLayoutParams();
        if (listParams == null || listParams.height == wanted) return;
        listParams.height = wanted;
        contentScroll.setLayoutParams(listParams);
        if (windowAdded && expanded && root != null) {
            root.post(new Runnable() {
                @Override public void run() { keepExpandedInsideScreen(); }
            });
        }
    }

    private void keepExpandedInsideScreen() {
        if (!attached || !windowAdded || !expanded || root == null || params == null) return;
        int[] screen = size();
        int width = params.width > 0 ? params.width : dp(BUBBLE_WINDOW_DP);
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = Math.max(dp(BUBBLE_WINDOW_DP), root.getMeasuredHeight());
        int oldY = params.y;
        params.y = clamp(params.y, safeTop(),
                Math.max(safeTop(), screen[1] - safeBottom() - height));
        try {
            windows.updateViewLayout(root, params);
            if (oldY != params.y)
                Log.i(TAG, "OVERLAY_REPOSITIONED y=" + params.y + " height=" + height);
        } catch (Throwable failure) {
            Log.w(TAG, "OVERLAY_REPOSITION_FAILED", failure);
        }
    }

    private TextView text(String value, float sizeSp, int color, boolean bold) {
        TextView view = new TextView(app);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLineSpacing(0f, 1.12f);
        return view;
    }

    private void tintSwitch(Switch button) {
        button.setThumbTintList(ColorStateList.valueOf(options.accentColor()));
        button.setTrackTintList(ColorStateList.valueOf(options.trackColor()));
    }

    private GradientDrawable oval(int fill, int strokeColor, int strokePx) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(fill);
        shape.setStroke(strokePx, strokeColor);
        return shape;
    }

    private GradientDrawable rounded(int fill, float radius, int strokeColor, float strokePx) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(radius);
        if (strokePx > 0) shape.setStroke(Math.round(strokePx), strokeColor);
        return shape;
    }

    private int currentPanelWidth() {
        int screenWidth = size()[0];
        return Math.min(dp(options.panelWidthDp()), Math.max(dp(220), screenWidth - dp(16)));
    }

    // ---- Text input focus. -->

    /**
     * TYPE_APPLICATION_OVERLAY is not focusable by default and a non-focusable
     * window cannot receive the IME. Focus is requested only while an input is
     * being edited; every other state returns to the normal non-focusable
     * overlay so target touches/back behave as before.
     */
    private void setWindowFocusable(boolean focusable) {
        if (focusableForInput == focusable || params == null || !windowAdded || root == null) return;
        focusableForInput = focusable;
        if (focusable) {
            params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        } else {
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            params.softInputMode = 0;
        }
        try {
            windows.updateViewLayout(root, params);
            Log.i(TAG, "OVERLAY_INPUT_FOCUS focusable=" + focusable);
        } catch (Throwable failure) {
            Log.w(TAG, "OVERLAY_FOCUS_FAILED", failure);
        }
    }

    private void finishInput(boolean hideKeyboard) {
        EditText field = activeInput;
        activeInput = null;
        if (field != null) {
            if (hideKeyboard) {
                InputMethodManager imm = (InputMethodManager) app.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(field.getWindowToken(), 0);
            }
            field.clearFocus();
        }
        if (focusableForInput) setWindowFocusable(false);
    }

    private void toggleExpanded() {
        if (!windowAdded || params == null || root == null) return;
        if (expanded) finishInput(true);
        int screen[] = size();
        expanded = !expanded;
        bubbleRoot.setVisibility(expanded ? View.GONE : View.VISIBLE);
        panel.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (expanded) {
            int width = currentPanelWidth();
            params.width = width;
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int height = panel.getMeasuredHeight();
            params.x = clamp(params.x, dp(4), Math.max(dp(4), screen[0] - width - dp(4)));
            int minY = safeTop();
            int maxY = Math.max(minY, screen[1] - safeBottom() - height);
            params.y = clamp(params.y, minY, maxY);
            windows.updateViewLayout(root, params);
            Log.i(TAG, "OVERLAY_EXPANDED x=" + params.x + " y=" + params.y + " width=" + width
                    + " height=" + height + " page=" + activePageId);
        } else {
            params.width = dp(BUBBLE_WINDOW_DP);
            params.height = dp(BUBBLE_WINDOW_DP);
            params.x = clamp(params.x, dp(4), Math.max(dp(4), screen[0] - dp(BUBBLE_WINDOW_DP) - dp(4)));
            params.y = clamp(params.y, safeTop(),
                    Math.max(safeTop(), screen[1] - safeBottom() - dp(BUBBLE_WINDOW_DP)));
            windows.updateViewLayout(root, params);
            savePosition(screen);
            Log.i(TAG, "OVERLAY_COLLAPSED x=" + params.x + " y=" + params.y);
        }
        updateBubbleDot();
    }

    private void hideForForeground() {
        if (!windowAdded) return;
        finishInput(true);
        boolean running;
        synchronized (stateLock) { running = active; }
        removeOverlayWindow();
        expanded = false;
        hidden = true;
        Toast.makeText(app, "悬浮窗已隐藏 · 重新进入应用后恢复 · 运行状态不变", Toast.LENGTH_LONG).show();
        Log.i(TAG, "OVERLAY_HIDDEN active=" + running + " x=" + (params == null ? -1 : params.x)
                + " y=" + (params == null ? -1 : params.y));
    }

    // ---- Window geometry. -->

    private int[] size() {
        DisplayMetrics metrics = new DisplayMetrics();
        windows.getDefaultDisplay().getRealMetrics(metrics);
        return new int[]{metrics.widthPixels, metrics.heightPixels};
    }

    private String orientationKey(int[] screen) {
        return screen[0] > screen[1] ? "land" : "port";
    }

    private int[] storedPosition(int[] screen, int width, int height) {
        String prefix = "pos_" + orientationKey(screen) + "_";
        if (!uiPrefs.contains(prefix + "x") || !uiPrefs.contains(prefix + "y")) return null;
        int x = clamp(uiPrefs.getInt(prefix + "x", 0), dp(4), Math.max(dp(4), screen[0] - width - dp(4)));
        int y = clamp(uiPrefs.getInt(prefix + "y", 0), safeTop(),
                Math.max(safeTop(), screen[1] - safeBottom() - height));
        return new int[]{x, y};
    }

    private void savePosition(int[] screen) {
        if (params == null) return;
        String prefix = "pos_" + orientationKey(screen) + "_";
        uiPrefs.edit().putInt(prefix + "x", params.x).putInt(prefix + "y", params.y).apply();
    }

    private void clampCurrentWindow() {
        if (params == null) return;
        int[] screen = size();
        int width = params.width > 0 ? params.width : Math.max(dp(BUBBLE_WINDOW_DP), root.getWidth());
        int height = params.height > 0 ? params.height
                : Math.max(dp(BUBBLE_WINDOW_DP), root.getHeight());
        params.x = clamp(params.x, dp(4), Math.max(dp(4), screen[0] - width - dp(4)));
        params.y = clamp(params.y, safeTop(), Math.max(safeTop(), screen[1] - safeBottom() - height));
    }

    private void moveWindow(int x, int y) {
        if (params == null || root == null) return;
        int[] screen = size();
        int width = params.width > 0 ? params.width : root.getWidth();
        int height = params.height > 0 ? params.height : root.getHeight();
        params.x = clamp(x, dp(4), Math.max(dp(4), screen[0] - width - dp(4)));
        params.y = clamp(y, safeTop(), Math.max(safeTop(), screen[1] - safeBottom() - height));
        try {
            windows.updateViewLayout(root, params);
        } catch (Throwable failure) {
            Log.w(TAG, "OVERLAY_MOVE_FAILED", failure);
        }
    }

    private int safeTop() {
        int status = resourcePixels("status_bar_height");
        return Math.max(status, dp(24));
    }

    private int safeBottom() {
        int nav = resourcePixels("navigation_bar_height");
        return Math.max(nav, dp(16));
    }

    private int resourcePixels(String name) {
        int id = app.getResources().getIdentifier(name, "dimen", "android");
        return id > 0 ? app.getResources().getDimensionPixelSize(id) : 0;
    }

    private static int clamp(int value, int low, int high) {
        if (high < low) high = low;
        return Math.max(low, Math.min(high, value));
    }

    // ---- Module state and UI updates. -->

    private void moduleEnabledChanged(Module module, boolean checked) {
        synchronized (stateLock) {
            module.enabled = checked;
            if (!checked) {
                module.state = module.eventPending && active ? "等待控件事件" : "已关闭";
                module.nextDue = active && module.eventPending ? SystemClock.uptimeMillis() : Long.MAX_VALUE;
            } else if (!active) {
                module.state = "待运行";
            } else {
                module.nextDue = SystemClock.uptimeMillis();
                if (!module.running) module.state = "等待执行";
            }
        }
        updateRow(module);
        updateSummary();
        updateBubbleDot();
        Log.i(TAG, "MODULE_SELECTED id=" + module.id + " enabled=" + checked);
    }

    private void setActive(boolean enable) {
        synchronized (stateLock) {
            if (active == enable) return;
            active = enable;
            generation++;
            if (enable) {
                long now = SystemClock.uptimeMillis();
                for (Module module : modules) {
                    module.count = 0;
                    if (module.enabled || module.eventPending) {
                        module.nextDue = now;
                        module.running = false;
                        module.state = module.enabled ? "等待执行" : "等待控件事件";
                    } else {
                        module.nextDue = Long.MAX_VALUE;
                        module.state = "已关闭";
                    }
                }
                final int token = generation;
                ticker = executor.scheduleWithFixedDelay(new Runnable() {
                    @Override public void run() { tick(token); }
                }, 0, 80, TimeUnit.MILLISECONDS);
            } else if (ticker != null) {
                ticker.cancel(false);
                ticker = null;
                ModuleRuntime.revokeHostSearch();
                for (Module module : modules) {
                    module.nextDue = Long.MAX_VALUE;
                    if (module.enabled && !module.state.startsWith("失败"))
                        module.state = module.count > 0 ? "已停止 · 上次第 " + module.count + " 次" : "已停止";
                }
            }
        }
        updateAllRows();
        updateSummary();
        updateBubbleDot();
        Log.i(TAG, "STATE enabled=" + enable + " pid=" + Process.myPid());
    }

    private boolean isCurrent(int token) {
        synchronized (stateLock) { return active && generation == token; }
    }

    private String buildInput(Module module, Request request) {
        if (options.controlCount == 0) return "overlay-on";
        try {
            JSONObject root = new JSONObject();
            root.put("ggui", 2);
            root.put("seq", request.seq);
            root.put("page", request.page);
            root.put("event", request.event);
            root.put("id", request.id);
            root.put("value", request.value);
            JSONObject values = new JSONObject();
            synchronized (stateLock) {
                for (OverlayOptions.Page page : options.pages) {
                    for (OverlayOptions.Widget widget : page.widgets) {
                        if (!widget.interactive() || OverlayOptions.TYPE_BUTTON.equals(widget.type)) continue;
                        String value = uiValues.get(widget.id);
                        values.put(widget.id, value == null ? widget.value : value);
                    }
                }
            }
            root.put("values", values);
            return root.toString();
        } catch (Throwable failure) {
            Log.w(TAG, "UI_REQUEST_BUILD_FAILED", failure);
            return "overlay-on";
        }
    }

    private void tick(int token) {
        if (!isCurrent(token)) return;
        final Module chosen;
        final Request request;
        synchronized (stateLock) {
            if (!active || generation != token) return;
            long now = SystemClock.uptimeMillis();
            Module found = null;
            for (Module module : modules) {
                if (!module.running && module.nextDue <= now) { found = module; break; }
            }
            if (found == null) return;
            found.running = true;
            found.state = "正在执行…";
            chosen = found;
            if (found.eventPending) {
                request = new Request(uiSeq, found.eventSeq, activePageId, found.eventName,
                        found.eventId, found.eventValue);
                found.eventPending = false;
                found.eventName = "";
                found.eventId = "";
                found.eventValue = "";
            } else {
                request = new Request(uiSeq, 0, activePageId, "", "", "");
            }
        }
        postRow(chosen);
        execute(chosen, token, request);
    }

    private void execute(Module module, int token, Request request) {
        String input = buildInput(module, request);
        String value = null;
        Throwable failure = null;
        try {
            String nativeDir = app.getApplicationInfo().nativeLibraryDir;
            File library = new File(nativeDir, module.library);
            if (!library.isFile()) throw new IllegalStateException("找不到模块库 " + module.library);
            if (options.controlCount > 0) Log.i(TAG, "UI_REQUEST module=" + module.id + " input=" + input);
            value = ModuleRuntime.invoke(library.getAbsolutePath(), input);
            if (value == null) throw new IllegalStateException("模块返回空结果");
        } catch (Throwable error) {
            failure = error;
        }
        final int count;
        final String oneLine;
        synchronized (stateLock) {
            module.running = false;
            if (!active || generation != token) return;
            count = ++module.count;
            if (!module.enabled && module.intervalMs == 0 && request.event.isEmpty()) {
                module.state = "已关闭";
                oneLine = "";
            } else if (failure != null) {
                oneLine = oneLine(failure.getClass().getSimpleName() + ": " + failure.getMessage());
                module.state = "失败 · 第 " + count + " 次\n" + oneLine;
                Log.e(TAG, "EXEC_FAILED module=" + module.id + " n=" + count + " " + oneLine);
            } else {
                oneLine = oneLine(value);
                module.state = "运行中 · 第 " + count + " 次\n" + oneLine;
                Log.i(TAG, "EXEC module=" + module.id + " n=" + count + " result=" + oneLine);
            }
            long interval = Math.max(100, module.intervalMs);
            if (module.eventPending) {
                module.nextDue = SystemClock.uptimeMillis();
            } else {
                module.nextDue = module.enabled && module.intervalMs > 0
                        ? SystemClock.uptimeMillis() + interval : Long.MAX_VALUE;
            }
        }
        postRow(module);
        postSummary();
    }

    private void postRow(final Module module) {
        main.post(new Runnable() {
            @Override public void run() {
                if (attached && windowAdded) {
                    updateRow(module);
                    updateSummary();
                    updateBubbleDot();
                }
            }
        });
    }

    private void postSummary() {
        main.post(new Runnable() {
            @Override public void run() {
                if (attached && windowAdded) {
                    updateSummary();
                    updateBubbleDot();
                }
            }
        });
    }

    private void updateAllRows() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            for (Module module : modules) updateRow(module);
            updateSummary();
            updateBubbleDot();
        } else {
            main.post(new Runnable() {
                @Override public void run() {
                    if (!attached || !windowAdded) return;
                    for (Module module : modules) updateRow(module);
                    updateSummary();
                    updateBubbleDot();
                }
            });
        }
    }

    private void updateRow(Module module) {
        if (module.status == null) return;
        String state;
        synchronized (stateLock) { state = module.state; }
        if (state.startsWith("运行中")) module.status.setTextColor(options.okColor());
        else if (state.startsWith("失败")) module.status.setTextColor(options.errorColor());
        else if (state.startsWith("正在执行")) module.status.setTextColor(options.accentColor());
        else module.status.setTextColor(options.mutedColor());
        String shown = state;
        // Concise mode hides only routine return/count text. A failure keeps its
        // complete diagnostic line so the compact preset cannot hide an error.
        if (options.concise() && !state.startsWith("失败")) {
            int newline = shown.indexOf('\n');
            if (newline >= 0) shown = shown.substring(0, newline);
        }
        String next = shown + (module.intervalMs > 0
                ? "  ·  每 " + module.intervalMs + " ms" : "  ·  单次");
        if (!TextUtils.equals(module.status.getText(), next)) {
            module.status.setText(next);
            if (!buildingPanel) fitContentHeight();
        }
        if (module.toggle != null) {
            boolean wanted = module.enabled;
            if (module.toggle.isChecked() != wanted) module.toggle.setChecked(wanted);
        }
    }

    private void updateSummary() {
        if (summary == null) return;
        summary.setVisibility(options.summary ? View.VISIBLE : View.GONE);
        if (!options.summary) return;
        int selected = 0;
        for (Module module : modules) if (module.enabled) selected++;
        boolean running;
        synchronized (stateLock) { running = active; }
        summary.setText((running ? "运行中" : "已停止") + " · 已选择 " + selected + "/" + modules.size()
                + (running ? "" : " · OFF 只停止后续调用"));
        summary.setTextColor(running ? options.accentColor() : options.mutedColor());
    }

    private void updateBubbleDot() {
        if (bubbleDot == null) return;
        bubbleDot.setVisibility(options.stateDot ? View.VISIBLE : View.GONE);
        if (!options.stateDot) return;
        int color;
        synchronized (stateLock) {
            if (!active) {
                color = options.mutedColor();
            } else {
                boolean failed = false;
                for (Module module : modules)
                    if (module.state.startsWith("失败")) { failed = true; break; }
                color = failed ? options.errorColor() : options.okColor();
            }
        }
        if (color == lastDotColor) return;
        lastDotColor = color;
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(color);
        dot.setStroke(dp(2), options.cardColor());
        bubbleDot.setBackground(dot);
    }

    private static String oneLine(String value) {
        if (value == null) return "null";
        String line = value.replace('\n', ' ').replace('\r', ' ').trim();
        return line.length() <= 220 ? line : line.substring(0, 220) + "…";
    }

    private int dp(float value) {
        return Math.round(value * app.getResources().getDisplayMetrics().density);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(new Runnable() {
                @Override public void run() { clampForConfiguration(); }
            });
        } else clampForConfiguration();
    }

    private void clampForConfiguration() {
        if (!attached || !windowAdded || root == null || params == null) return;
        try {
            int[] screen = size();
            int width = params.width > 0 ? params.width : Math.max(dp(BUBBLE_WINDOW_DP), root.getWidth());
            int height = params.height > 0 ? params.height
                    : Math.max(dp(BUBBLE_WINDOW_DP), root.getHeight());
            int[] stored = storedPosition(screen, width, height);
            if (stored != null) {
                params.x = stored[0];
                params.y = stored[1];
            } else clampCurrentWindow();
            windows.updateViewLayout(root, params);
            Log.i(TAG, "OVERLAY_RECONFIGURED x=" + params.x + " y=" + params.y
                    + " expanded=" + expanded);
        } catch (Throwable failure) {
            Log.w(TAG, "OVERLAY_RECONFIGURE_FAILED", failure);
        }
    }

    @Override public void onLowMemory() {}
    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityResumed(Activity activity) {}
    @Override public void onActivityPaused(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
    @Override public void onActivityDestroyed(Activity activity) {}
}
