package mituran.gglua.tool.debugger;

import android.os.Bundle;
import android.text.InputType;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import mituran.gglua.tool.SheetBuilder;
import java.util.function.Consumer;

/** Host UI for simulated GG calls. Cancellation and stopping are separate outcomes. */
final class DebugPrompts {
    static AlertDialog open(DebugActivity activity,DebugUi ui,Bundle data,Consumer<Bundle> reply) {
        String kind=data.getString("kind");
        String[] names=data.getStringArray("items"), defaults=data.getStringArray("defaults"), types=data.getStringArray("types");
        String title=data.getString("text");
        AlertDialog.Builder dialog=new SheetBuilder(activity).setTitle(title.isEmpty() ? "gg."+kind : title)
                .setOnCancelListener(d->reply.accept(new Bundle()));
        if ("alert".equals(kind)) {
            dialog.setPositiveButton(names[0].isEmpty()?"确定":names[0],(d,i)->choice(reply,1));
            if(!names[1].isEmpty()) dialog.setNegativeButton(names[1],(d,i)->choice(reply,2));
            if(!names[2].isEmpty()) {
                dialog.setNeutralButton(names[2],(d,i)->choice(reply,3));
                dialog.setCustomTitle(ui.button("停止调试",ui.danger,activity::stop)).setMessage(title);
            } else dialog.setNeutralButton("停止调试",(d,i)->activity.stop());
        } else {
            dialog.setNegativeButton("取消",(d,i)->reply.accept(new Bundle()));
            switch (kind) {
                case "choice" -> dialog.setSingleChoiceItems(names,data.getInt("selected")-1,(d,i)->{
                    d.dismiss();
                    choice(reply,i+1);
                });
                case "multiChoice" -> {
                    boolean[] selected=new boolean[names.length];
                    for(int i=0;i<names.length;i++) selected[i]=Boolean.parseBoolean(defaults[i]);
                    dialog.setMultiChoiceItems(names,selected,(d,i,checked)->selected[i]=checked)
                            .setPositiveButton("确定",(d,i)->{
                                String[] result = new String[names.length];
                                for (int n=0;n<result.length;n++) result[n]=String.valueOf(selected[n]);
                                submit(reply,result);
                            });
                }
                case "prompt" -> {
                    ScrollView scroll=new ScrollView(activity);
                    LinearLayout form=ui.column();
                    form.setPadding(ui.dp(18),ui.dp(6),ui.dp(18),0);
                    scroll.addView(form);
                    TextView[] inputs=new TextView[names.length];
                    for(int i=0;i<names.length;i++) {
                        if (types[i].equals("checkbox")) {
                            CheckBox check=new CheckBox(activity);
                            check.setText(names[i]);check.setChecked(Boolean.parseBoolean(defaults[i]));
                            inputs[i]=check;
                        } else {
                            form.addView(ui.label(names[i],14,ui.ink));
                            EditText field=new EditText(activity);
                            field.setSingleLine();
                            field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(1024)});
                            if(types[i].equals("number")) field.setInputType(InputType.TYPE_CLASS_NUMBER|
                                    InputType.TYPE_NUMBER_FLAG_SIGNED|InputType.TYPE_NUMBER_FLAG_DECIMAL);
                            field.setText(defaults[i]);
                            inputs[i]=field;
                        }
                        form.addView(inputs[i]);
                    }
                    dialog.setView(scroll).setPositiveButton("确定",(d,i)->{
                        String[] result=new String[names.length];
                        for(int n=0;n<result.length;n++) result[n]=inputs[n] instanceof CheckBox c ?
                                String.valueOf(c.isChecked()) : inputs[n].getText().toString();
                        submit(reply,result);
                    });
                }
            }
        }
        if(!"alert".equals(kind)) dialog.setNeutralButton("停止调试",(d,i)->activity.stop());
        return dialog.show();
    }
    private static void choice(Consumer<Bundle> reply,int i) {
        Bundle b=new Bundle();
        b.putInt("choice",i);
        reply.accept(b);
    }
    private static void submit(Consumer<Bundle> reply,String[] result) {
        Bundle b=new Bundle();
        b.putStringArray("result",result);
        reply.accept(b);
    }
}
