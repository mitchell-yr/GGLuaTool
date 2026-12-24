package com.ggtool.overlay;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.ggtool.bridge.NativeBridge;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * Test-only floating control injected as part of classes2.dex.
 *
 * OFF is lazy: no NativeBridge reference is initialized and libggplugin.so is
 * not mapped. ON loads the library on the first execution and calls its
 * registered JNI method every 1.2 seconds. OFF stops calls; Android does not
 * unload an already mapped native library and this code never does so.
 *
 * The window is attached only while an Activity of the target app is started.
 * A backgrounded target turns the switch OFF and removes the overlay. The
 * target must hold the special SYSTEM_ALERT_WINDOW app permission.
 */
public final class InjectionOverlay implements Application.ActivityLifecycleCallbacks {
    private static final String TAG = "GGToolOverlay";
    private static final long PERIOD_MS = 1200;

    private static final int COLOR_CARD = Color.rgb(18, 28, 43);
    private static final int COLOR_BORDER = Color.rgb(255, 180, 84);
    private static final int COLOR_TEXT = Color.rgb(232, 240, 250);
    private static final int COLOR_MUTED = Color.rgb(148, 163, 184);
    private static final int COLOR_ACCENT = Color.rgb(255, 180, 84);
    private static final int COLOR_OK = Color.rgb(110, 231, 183);
    private static final int COLOR_ERROR = Color.rgb(248, 113, 113);

    private static final Object INSTALL_LOCK = new Object();
    private static InjectionOverlay instance;

    private final Context app;
    private final WindowManager windows;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService executor;
    private final Object stateLock = new Object();

    private LinearLayout card;
    private Switch toggle;
    private TextView status;
    private boolean attached;
    private boolean suppressToggleCallback;
    private boolean warnedPermission;
    private int startedActivities;

    // Guarded by stateLock.
    private boolean active;
    private int generation;
    private int runCount;
    private ScheduledFuture<?> ticker;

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
        Log.i(TAG, "INSTALL pid=" + Process.myPid() + " canDraw="
                + Settings.canDrawOverlays(app) + " periodMs=" + PERIOD_MS);
    }

    private InjectionOverlay(Context app) {
        this.app = app;
        this.windows = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        this.executor = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "ggtool-overlay-runner");
                thread.setDaemon(true);
                return thread;
            }
        });
    }

    @Override
    public void onActivityStarted(Activity activity) {
        startedActivities++;
        attachOverlay();
    }

    @Override
    public void onActivityStopped(Activity activity) {
        if (startedActivities > 0) startedActivities--;
        if (startedActivities == 0) detachOverlay();
    }

    private void attachOverlay() {
        if (attached || startedActivities == 0) return;
        if (!Settings.canDrawOverlays(app)) {
            if (!warnedPermission) {
                warnedPermission = true;
                Log.w(TAG, "OVERLAY_PERMISSION_MISSING grant SYSTEM_ALERT_WINDOW "
                        + "for package " + app.getPackageName());
                Toast.makeText(app, "GGTool: 请给目标应用开启悬浮窗权限", Toast.LENGTH_LONG).show();
            }
            return;
        }
        try {
            buildView();
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    dp(292), WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.START;
            params.x = dp(14);
            params.y = dp(68);
            windows.addView(card, params);
            attached = true;
            Log.i(TAG, "OVERLAY_ATTACHED pid=" + Process.myPid() + " package="
                    + app.getPackageName() + " active=false");
        } catch (Throwable failure) {
            Log.e(TAG, "OVERLAY_ATTACH_FAILED", failure);
            card = null;
            toggle = null;
            status = null;
        }
    }

    private void detachOverlay() {
        if (!attached) return;
        setActive(false);
        try {
            windows.removeViewImmediate(card);
        } catch (Throwable failure) {
            Log.w(TAG, "OVERLAY_REMOVE_FAILED", failure);
        }
        attached = false;
        card = null;
        toggle = null;
        status = null;
        Log.i(TAG, "OVERLAY_DETACHED pid=" + Process.myPid());
    }

    private void buildView() {
        card = new LinearLayout(app);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable background = new GradientDrawable();
        background.setColor(COLOR_CARD);
        background.setCornerRadius(dp(16));
        background.setStroke(dp(1), COLOR_BORDER);
        card.setBackground(background);
        card.setElevation(dp(10));

        TextView title = new TextView(app);
        title.setText("GGTool 注入测试");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(COLOR_ACCENT);
        card.addView(title);

        LinearLayout row = new LinearLayout(app);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        switchRow(row);

        status = new TextView(app);
        status.setText("状态：未执行");
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        status.setTextColor(COLOR_MUTED);
        status.setLineSpacing(0f, 1.1f);
        status.setPadding(0, dp(4), 0, 0);
        card.addView(status);
    }

    private void switchRow(LinearLayout row) {
        TextView label = new TextView(app);
        label.setText("启用注入");
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(COLOR_TEXT);
        row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        toggle = new Switch(app);
        toggle.setChecked(false);
        toggle.setShowText(false);
        toggle.setThumbTintList(ColorStateList.valueOf(COLOR_ACCENT));
        toggle.setTrackTintList(ColorStateList.valueOf(Color.rgb(60, 78, 99)));
        toggle.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean checked) {
                if (!suppressToggleCallback) setActive(checked);
            }
        });
        row.addView(toggle, new LinearLayout.LayoutParams(dp(58), dp(44)));
        card.addView(row);
    }

    private void setActive(boolean enable) {
        synchronized (stateLock) {
            if (active == enable) return;
            active = enable;
            generation++;
            if (enable) {
                runCount = 0;
                final int token = generation;
                ticker = executor.scheduleWithFixedDelay(new Runnable() {
                    @Override public void run() { executeOnce(token); }
                }, 0, PERIOD_MS, TimeUnit.MILLISECONDS);
            } else if (ticker != null) {
                ticker.cancel(false);
                ticker = null;
            }
        }
        if (enable) {
            if (status != null) {
                status.setTextColor(COLOR_ACCENT);
                status.setText("状态：正在加载并执行…");
            }
        } else if (status != null) {
            status.setTextColor(COLOR_MUTED);
            status.setText("状态：已停止（已加载的 so 不卸载）");
        }
        Log.i(TAG, "STATE enabled=" + enable + " pid=" + Process.myPid());
    }

    private boolean isCurrent(int token) {
        synchronized (stateLock) { return active && generation == token; }
    }

    private void executeOnce(int token) {
        if (!isCurrent(token)) return;
        final String result;
        try {
            String value = NativeBridge.run("overlay-on");
            result = value == null ? "null" : value;
        } catch (final Throwable failure) {
            failed(token, failure);
            return;
        }
        final int count;
        synchronized (stateLock) {
            if (!active || generation != token) return;
            count = ++runCount;
        }
        main.post(new Runnable() {
            @Override public void run() {
                if (!isCurrent(token)) return;
                String oneLine = result.replace('\n', ' ');
                if (status != null) {
                    status.setTextColor(COLOR_OK);
                    status.setText("状态：运行中 · 第 " + count + " 次执行\n" + oneLine);
                }
                Log.i(TAG, "EXEC n=" + count + " result=" + oneLine);
            }
        });
    }

    private void failed(final int token, final Throwable failure) {
        synchronized (stateLock) {
            if (!active || generation != token) return;
            active = false;
            generation++;
            if (ticker != null) {
                ticker.cancel(false);
                ticker = null;
            }
        }
        Log.e(TAG, "EXEC_FAILED " + failure, failure);
        main.post(new Runnable() {
            @Override public void run() {
                if (attached) {
                    suppressToggleCallback = true;
                    if (toggle != null) toggle.setChecked(false);
                    suppressToggleCallback = false;
                }
                if (status != null) {
                    status.setTextColor(COLOR_ERROR);
                    status.setText("状态：加载/执行失败\n"
                            + failure.getClass().getSimpleName() + ": " + failure.getMessage());
                }
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * app.getResources().getDisplayMetrics().density);
    }

    @Override public void onActivityCreated(Activity a, Bundle state) {}
    @Override public void onActivityResumed(Activity a) {}
    @Override public void onActivityPaused(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle state) {}
    @Override public void onActivityDestroyed(Activity a) {}
}
