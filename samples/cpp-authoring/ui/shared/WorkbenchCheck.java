package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Callable;
import java.util.function.Predicate;
import mituran.gglua.tool.R;

/** API 29+. Only visits this test package's own views and private cache directory. */
abstract class WorkbenchCheck extends Instrumentation {
    protected final StringBuilder log = new StringBuilder("\n");
    protected volatile Activity current;
    protected File folder;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    @Override public void callActivityOnResume(Activity activity) {
        super.callActivityOnResume(activity);
        current = activity;
    }
    protected void build(CppProject p, String id, long previous) throws Exception {
        runOnMainSync(() -> current.findViewById(R.id.cpp_btn_compile).performClick());
        await("plugin build", () -> {
            if (!(current instanceof CppProjectActivity)) return false;
            p.reload();
            CppProject.Module module = p.byId(id);
            check(module.buildError.isEmpty(), module.buildError);
            return module.builtAt > previous && "已编译".equals(module.state(p));
        });
        log.append("build PASS ").append(p.byId(id).sha256).append('\n');
    }
    protected void change(String from, String to) throws Exception {
        View field = text(from);
        main(() -> { ((EditText) field).setText(to); return true; });
    }
    protected void click(String label) throws Exception {
        View view = text(label);
        main(() -> {
            check(view.isEnabled(), "disabled " + label);
            if (view.getParent() instanceof ListView) {
                ListView list = (ListView) view.getParent();
                int position = list.getPositionForView(view);
                list.performItemClick(view, position, list.getItemIdAtPosition(position));
            } else if (view instanceof android.widget.CheckBox) {
                android.widget.CheckBox box = (android.widget.CheckBox) view;
                boolean before = box.isChecked();
                box.performClick();
                check(box.isChecked() != before, "checkbox did not toggle " + label);
            } else if (view instanceof android.widget.RadioButton) {
                android.widget.RadioButton radio = (android.widget.RadioButton) view;
                // RadioButton.performClick reports whether a user listener ran;
                // RadioGroup's checked-state listener still selects the button.
                radio.performClick();
                check(radio.isChecked(), "radio did not select " + label);
            } else check(view.performClick(), "not clickable " + label);
            return true;
        });
        waitForIdleSync();
    }
    protected View text(String label) throws Exception {
        View[] match = new View[1];
        await(label, () -> main(() -> {
            java.util.List<View> roots = WindowInspector.getGlobalWindowViews();
            for (int i = roots.size() - 1; i >= 0; --i) {
                match[0] = find(roots.get(i), v -> v instanceof TextView && label.contentEquals(((TextView) v).getText()));
                if (match[0] != null) return true;
            }
            return false;
        }));
        return match[0];
    }
    protected static View find(View v, Predicate<View> matches) {
        if (!v.isShown()) return null;
        if (matches.test(v)) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = find(group.getChildAt(i), matches);
                if (found != null) return found;
            }
        }
        return null;
    }
    protected <T> T main(Callable<T> run) throws Exception {
        FutureTask<T> task = new FutureTask<>(run);
        runOnMainSync(task);
        return task.get();
    }
    protected void await(String name, Callable<Boolean> test) throws Exception {
        long until = SystemClock.uptimeMillis() + (name.equals("plugin build") ? 60000 : 7000);
        do {
            if (test.call()) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError("Timeout: " + name + " in " + current);
    }
    protected static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
}
