package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.app.Application;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;
import com.google.android.material.textfield.TextInputLayout;
import java.io.FileOutputStream;
import java.io.IOException;
import mituran.gglua.tool.R;

/** Listens only inside the separate practice application, while a task is active. */
public final class PracticeApp extends Application implements Application.ActivityLifecycleCallbacks {
    private View root;
    private final ViewTreeObserver.OnGlobalLayoutListener layout = this::inspectRecipe;
    private boolean scheduled;
    private String sample;

    @Override public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(this);
        try { sample = CppBaseOffsetRecipe.generate(new CppBaseOffsetRecipe.Params()); }
        catch (CppBaseOffsetRecipe.ValidationException e) { throw new IllegalStateException(e); }
    }

    @Override public void onActivityResumed(Activity activity) {
        if (activity instanceof CppProjectActivity) {
            // This study ends at compilation. Exclude the unrelated APK and export actions.
            ViewGroup cards = activity.findViewById(R.id.cpp_tools_content);
            for (int i = 1; i < cards.getChildCount(); ++i) cards.getChildAt(i).setVisibility(View.GONE);
            activity.findViewById(R.id.cpp_export).setOnClickListener(null);
            activity.findViewById(R.id.cpp_export).setVisibility(View.GONE);
            PracticeRecord.event(this, "项目页");
        } else if (activity instanceof CppRecipeActivity) {
            root = activity.getWindow().getDecorView();
            root.getViewTreeObserver().addOnGlobalLayoutListener(layout);
            PracticeRecord.event(this, "简易模式");
        } else if (activity instanceof CppSourceEditorActivity) {
            PracticeRecord.event(this, "源码编辑器");
        }
    }

    private void inspectRecipe() {
        if (root == null) return;
        SharedPreferences p = PracticeRecord.data(this);
        int step = PracticeRecord.active(p);
        if (step < 0 || step > 1) return;
        View preview = find(root, sample);
        if (preview != null && !p.getBoolean("preview" + step, false)
                && (step == 0 || p.getBoolean("range", false))) {
            p.edit().putBoolean("preview" + step, true).apply();
            PracticeRecord.event(this, step == 0 ? "预览与任务参数一致" : "纠错后预览与任务参数一致");
        }
        if (step != 1 || scheduled || p.getBoolean("range", false)) return;
        View field = find(root, "4294967296");
        if (field == null) return;
        while (!(field instanceof TextInputLayout) && field.getParent() instanceof View)
            field = (View) field.getParent();
        if (!(field instanceof TextInputLayout)) return;
        TextInputLayout box = (TextInputLayout) field;
        if (box.getError() == null) return;
        scheduled = true;
        box.postDelayed(() -> {
            scheduled = false;
            if (root == null || !box.isShown() || box.getWidth() == 0 || box.getHeight() == 0
                    || PracticeRecord.active(p) != 1 || box.getError() == null
                    || !box.getError().toString().contains("4294967295")
                    || find(box, "4294967296") == null) return;
            // Draw this single known exercise field. Never read the display, keyboard or other apps.
            Bitmap bitmap = Bitmap.createBitmap(box.getWidth(), box.getHeight(), Bitmap.Config.ARGB_8888);
            try (FileOutputStream out = new FileOutputStream(PracticeRecord.picture(this))) {
                Canvas canvas = new Canvas(bitmap);
                canvas.drawColor(CppUi.CARD);
                box.draw(canvas);
                if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    p.edit().putBoolean("range", true).apply();
                    PracticeRecord.event(this, "固定新值越界，已保存字段截图");
                    inspectRecipe();
                }
            } catch (IOException e) {
                PracticeRecord.event(this, "截图未保存");
            } finally { bitmap.recycle(); }
        }, 280);
    }

    private static View find(View v, String label) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (v instanceof TextView && label.contentEquals(((TextView) v).getText())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup children = (ViewGroup) v;
            for (int i = 0; i < children.getChildCount(); i++) {
                View found = find(children.getChildAt(i), label);
                if (found != null) return found;
            }
        }
        return null;
    }
    @Override public void onActivityPaused(Activity a) {
        if (a instanceof CppRecipeActivity && root != null) {
            root.getViewTreeObserver().removeOnGlobalLayoutListener(layout);
            root = null;
        }
    }
    @Override public void onActivityCreated(Activity a, Bundle state) {}
    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityStopped(Activity a) {}
    @Override public void onActivityDestroyed(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle state) {}
}
