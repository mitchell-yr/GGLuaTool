package mituran.gglua.tool;

import android.view.View;
import android.view.inspector.WindowInspector;
import androidx.test.filters.SdkSuppress;
import java.util.EnumSet;
import mituran.gglua.tool.LuaEncryptionModule.EncryptionOption;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import mituran.gglua.tool.licenseModel.OpenSourceActivity;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ExportOptionsDialogTest {
    @Test @SdkSuppress(minSdkVersion = 29)
    public void controlFlowCanBeSelectedByNameAndExportedAlone() {
        try (ActivityScenario<OpenSourceActivity> scene = ActivityScenario.launch(OpenSourceActivity.class)) {
            scene.onActivity(activity -> {
                var dialog = new EncryptionOptionsDialog(activity, false);
                var received = EnumSet.noneOf(EncryptionOption.class);
                dialog.setOnExportListener((name, enabled, options) -> {
                    assertTrue(enabled);
                    received.addAll(options);
                });
                dialog.show();
                try {
                    dialog.findViewById(R.id.switch_enable_encryption).performClick();
                    dialog.findViewById(R.id.manage_encryption_options).performClick();
                    View manager = windowWith(R.id.option_search);
                    manager.findViewById(R.id.reset_options).performClick();
                    ListView list = manager.findViewById(R.id.encryption_options_list);
                    EditText search = manager.findViewById(R.id.option_search);
                    search.setText("string_encrypt");
                    list.performItemClick(null, 1, 1);
                    search.setText("控制流混淆");
                    assertEquals(2, list.getCount());
                    assertEquals(EncryptionOption.CONTROL_FLOW, list.getItemAtPosition(1));
                    assertTrue(list.getAdapter().isEnabled(1));
                    list.performItemClick(null, 1, 1);
                    manager.findViewById(R.id.apply_options).performClick();
                    TextView summary = dialog.findViewById(R.id.option_summary);
                    assertEquals("控制流混淆", summary.getText().toString());
                    dialog.findViewById(R.id.btn_export).performClick();
                    assertEquals(EnumSet.of(EncryptionOption.CONTROL_FLOW), received);
                    assertEquals(received, ExportOptions.decode(ExportOptions.encode(received)));
                } finally {
                    dialog.dismiss();
                }
            });
        }
    }

    // The license screen provides the app theme without opening a user project.
    @Test public void disablingEncryptionRestoresSourceNoticeAndClearsExportSelection() {
        try (ActivityScenario<OpenSourceActivity> scene = ActivityScenario.launch(OpenSourceActivity.class)) {
            scene.onActivity(activity -> {
                EncryptionOptionsDialog dialog = new EncryptionOptionsDialog(activity, true);
                int[] calls = {0};
                dialog.setOnExportListener((filename, encrypt, options) -> {
                    calls[0]++;
                    assertEquals("demo.zip", filename);
                    assertFalse(encrypt);
                    assertTrue(options.isEmpty());
                });
                dialog.show();
                try {
                    CompoundButton enabled = dialog.findViewById(R.id.switch_enable_encryption);
                    View container = dialog.findViewById(R.id.encryption_options_container);
                    TextView notice = dialog.findViewById(R.id.export_notice);
                    assertFalse(enabled.isChecked());
                    assertEquals(View.GONE, container.getVisibility());
                    String plainNotice = notice.getText().toString();
                    assertTrue(plainNotice.contains("明文源码"));
                    assertFalse(plainNotice.contains("不打包明文源码"));

                    enabled.performClick();
                    assertEquals(View.VISIBLE, container.getVisibility());
                    assertEquals(View.VISIBLE, dialog.findViewById(R.id.manage_encryption_options).getVisibility());
                    assertTrue(notice.getText().toString().contains("不打包明文源码"));

                    enabled.performClick();
                    assertEquals(View.GONE, container.getVisibility());
                    assertEquals(plainNotice, notice.getText().toString());
                    EditText filename = dialog.findViewById(R.id.edit_output_filename);
                    filename.setText("../demo.zip");
                    dialog.findViewById(R.id.btn_export).performClick();
                    assertTrue(dialog.isShowing());
                    assertEquals(0, calls[0]);

                    filename.setText("demo");
                    dialog.findViewById(R.id.btn_export).performClick();
                    assertEquals(1, calls[0]);
                    assertFalse(dialog.isShowing());
                } finally {
                    dialog.dismiss();
                }
            });
        }
    }

    @Test @SdkSuppress(minSdkVersion = 29)
    public void searchSelectionAndCancelLeaveParentUnchangedUntilDone() {
        try (ActivityScenario<OpenSourceActivity> scene = ActivityScenario.launch(OpenSourceActivity.class)) {
            scene.onActivity(activity -> {
                EncryptionOptionsDialog dialog = new EncryptionOptionsDialog(activity, false);
                int[] calls = {0};
                dialog.setOnExportListener((name, encrypt, options) -> {
                    calls[0]++;
                    assertTrue(encrypt);
                    assertEquals(EnumSet.of(EncryptionOption.STRING_ENCRYPT,
                            EncryptionOption.VARIABLE_OBFUSCATE), options);
                });
                dialog.show();
                try {
                    dialog.findViewById(R.id.switch_enable_encryption).performClick();
                    TextView summary = dialog.findViewById(R.id.option_summary);
                    String initial = summary.getText().toString();
                    dialog.findViewById(R.id.manage_encryption_options).performClick();
                    View manager = windowWith(R.id.option_search);
                    manager.findViewById(R.id.reset_options).performClick();
                    ListView list = manager.findViewById(R.id.encryption_options_list);
                    int expanded = list.getCount();
                    list.performItemClick(null, 0, 0);
                    int collapsed = list.getCount();
                    assertTrue(collapsed < expanded);
                    EditText search = manager.findViewById(R.id.option_search);
                    search.setText("no_such_export_option_9382");
                    assertEquals(0, list.getCount());
                    search.setText("string_encrypt");
                    assertEquals(2, list.getCount());
                    assertEquals(EncryptionOption.STRING_ENCRYPT, list.getItemAtPosition(1));
                    manager.findViewById(R.id.clear_option_search).performClick();
                    assertEquals("", search.getText().toString());
                    assertEquals(collapsed, list.getCount());
                    search.setText("花指令");
                    assertFalse(list.getAdapter().isEnabled(1));
                    search.setText("变量名");
                    list.performItemClick(null, 1, 1);
                    manager.findViewById(R.id.sheet_close).performClick();
                    assertEquals(initial, summary.getText().toString());
                    assertEquals(0, calls[0]);

                    dialog.findViewById(R.id.manage_encryption_options).performClick();
                    manager = windowWith(R.id.option_search);
                    manager.findViewById(R.id.reset_options).performClick();
                    list = manager.findViewById(R.id.encryption_options_list);
                    manager.findViewById(R.id.selected_only).performClick();
                    assertEquals(2, list.getCount());
                    list.performItemClick(null, 1, 1);
                    assertEquals(0, list.getCount());
                    assertFalse(manager.findViewById(R.id.apply_options).isEnabled());
                    manager.findViewById(R.id.reset_options).performClick();
                    ((EditText) manager.findViewById(R.id.option_search)).setText("变量名");
                    list.performItemClick(null, 1, 1);
                    manager.findViewById(R.id.apply_options).performClick();
                    assertTrue(summary.getText().toString().contains("变量名"));
                    dialog.findViewById(R.id.btn_export).performClick();
                    assertEquals(1, calls[0]);
                } finally {
                    dialog.dismiss();
                }
            });
        }
    }

    @Test @SdkSuppress(minSdkVersion = 29)
    public void namedProfileRoundTripsWithoutChangingTheLastExport() {
        try (ActivityScenario<OpenSourceActivity> scene = ActivityScenario.launch(OpenSourceActivity.class)) {
            var received = EnumSet.noneOf(EncryptionOption.class);
            scene.onActivity(activity -> {
                String name = "test-" + java.util.UUID.randomUUID();
                ExportProfiles profiles = new ExportProfiles(new android.content.ContextWrapper(activity) {
                    @Override public android.content.SharedPreferences getSharedPreferences(String ignored, int mode) {
                        return activity.getSharedPreferences(name, mode);
                    }
                });
                try {
                    EnumSet<EncryptionOption> pair = EnumSet.of(EncryptionOption.STRING_ENCRYPT,
                            EncryptionOption.VARIABLE_OBFUSCATE);
                    profiles.remember(ExportOptions.defaults());
                    profiles.show(activity, pair, received::addAll);
                    ListView actions = descendant(windowWith(R.id.sheet_close), ListView.class);
                    actions.performItemClick(null, 1, 1);
                    View form = windowWith(android.R.id.button1);
                    descendant(form, EditText.class).setText("示例方案");
                    form.findViewById(android.R.id.button1).performClick();
                    profiles.show(activity, ExportOptions.defaults(), received::addAll);
                    actions = descendant(windowWith(R.id.sheet_close), ListView.class);
                    actions.performItemClick(null, 0, 0);
                    ListView names = descendant(windowWith(R.id.sheet_close), ListView.class);
                    assertEquals(1, names.getCount());
                    names.performItemClick(null, 0, 0);
                    windowWith(android.R.id.button1).findViewById(android.R.id.button1).performClick();
                    assertEquals(ExportOptions.defaults(), profiles.lastUsed());
                } finally {
                    activity.deleteSharedPreferences(name);
                }
            });
            scene.onActivity(activity -> assertEquals(EnumSet.of(EncryptionOption.STRING_ENCRYPT,
                    EncryptionOption.VARIABLE_OBFUSCATE), received));
        }
    }

    @Test @SdkSuppress(minSdkVersion = 29)
    public void importRejectsUnknownOptionsAndRequiresConfirmation() {
        try (ActivityScenario<OpenSourceActivity> scene = ActivityScenario.launch(OpenSourceActivity.class)) {
            var received = EnumSet.noneOf(EncryptionOption.class);
            scene.onActivity(activity -> {
                new ExportProfiles(activity).show(activity, ExportOptions.defaults(), received::addAll);
                ListView actions = descendant(windowWith(R.id.sheet_close), ListView.class);
                actions.performItemClick(null, 3, 3);
                View form = windowWith(android.R.id.button1);
                EditText input = descendant(form, EditText.class);
                input.setText("GGLUA/1:string_encrypt,unknown");
                form.findViewById(android.R.id.button1).performClick();
                assertNotNull(input.getError());
                input.setText(ExportOptions.encode(EnumSet.of(EncryptionOption.VARIABLE_OBFUSCATE)));
                form.findViewById(android.R.id.button1).performClick();
                assertTrue(received.isEmpty());
                windowWith(android.R.id.button1).findViewById(android.R.id.button1).performClick();
            });
            scene.onActivity(activity -> assertEquals(
                    EnumSet.of(EncryptionOption.VARIABLE_OBFUSCATE), received));
        }
    }

    private static <T extends View> T descendant(View view, Class<T> type) {
        if (type.isInstance(view)) return type.cast(view);
        if (view instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                T match = descendant(group.getChildAt(i), type);
                if (match != null) return match;
            }
        }
        return null;
    }

    @androidx.annotation.RequiresApi(29)
    private static View windowWith(int id) {
        var windows = WindowInspector.getGlobalWindowViews();
        for (int i = windows.size() - 1; i >= 0; i--) {
            View window = windows.get(i);
            if (window.findViewById(id) != null) return window;
        }
        throw new AssertionError("未找到窗口 " + id);
    }
}
