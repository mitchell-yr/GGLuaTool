package mituran.gglua.tool.communityFragment;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import java.util.Locale;
import mituran.gglua.tool.R;
import mituran.gglua.tool.SheetBuilder;
import mituran.gglua.tool.tutorial.*;

public final class TutorialDirectory {
    private TutorialDirectory() {}

    public static void show(Context context) {
        Dialog dialog = new Dialog(context, R.style.BlueprintDialog);
        dialog.setContentView(R.layout.bp_tutorials);
        int[] links = {R.id.manual_link0, R.id.manual_link1, R.id.manual_link6,
                R.id.manual_link2, R.id.manual_link3};
        Class<?>[] pages = {GGTutorialActivity.class, GGFunctionDocumentViewActivity.class,
                CppTutorialActivity.class, EncryptTutorialActivity.class,
                GGFunctionAddingTutorialActivity.class};
        for (int i = 0; i < links.length; i++) {
            Class<?> page = pages[i];
            dialog.findViewById(links[i]).setOnClickListener(v -> context.startActivity(new Intent(context, page)));
        }
        int[] rows = {R.id.manual_row0, R.id.manual_row1, R.id.manual_row6, R.id.manual_row2,
                R.id.manual_row3, R.id.manual_row4, R.id.manual_row5};
        int[] titles = {R.id.manual_text0, R.id.manual_text1, R.id.manual_text6, R.id.manual_text2,
                R.id.manual_text3, R.id.manual_text4, R.id.manual_text5};
        EditText query = dialog.findViewById(R.id.search_tutorials);
        query.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void afterTextChanged(android.text.Editable s) {}
            public void onTextChanged(CharSequence value, int start, int before, int count) {
                String key = value.toString().trim().toLowerCase(Locale.ROOT);
                boolean docs = false, topics = false;
                for (int i = 0; i < rows.length; i++) {
                    TextView title = dialog.findViewById(titles[i]);
                    boolean match = title.getText().toString().toLowerCase(Locale.ROOT).contains(key);
                    dialog.findViewById(rows[i]).setVisibility(match ? View.VISIBLE : View.GONE);
                    if (i < 3) docs |= match;
                    else topics |= match;
                }
                dialog.findViewById(R.id.manual_group0).setVisibility(docs ? View.VISIBLE : View.GONE);
                dialog.findViewById(R.id.manual_group2).setVisibility(topics ? View.VISIBLE : View.GONE);
                dialog.findViewById(R.id.tutorial_empty).setVisibility(docs || topics ? View.GONE : View.VISIBLE);
            }
        });
        dialog.show();
        SheetBuilder.position(dialog, true);
    }
}
