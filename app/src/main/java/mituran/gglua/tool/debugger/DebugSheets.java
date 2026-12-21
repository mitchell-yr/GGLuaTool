package mituran.gglua.tool.debugger;

import android.text.*;
import android.widget.*;
import android.view.*;
import androidx.appcompat.app.AlertDialog;
import mituran.gglua.tool.SheetBuilder;
import java.util.function.*;

import static mituran.gglua.tool.debugger.DebugUi.*;

final class DebugSheets {
    private final DebugActivity activity;
    private final DebugUi ui;
    private final LinearLayout form;
    DebugSheets(DebugActivity activity,DebugUi ui) {
        this.activity=activity;
        this.ui=ui;
        form=ui.column();
        form.setPadding(ui.dp(16),ui.dp(6),ui.dp(16),ui.dp(8));
    }
    void action(String name,Runnable click) {form.addView(ui.button(name,ui.blue,click),MATCH,ui.dp(42));}
    TextView hint(String text) {
        TextView label=ui.label(text,13,ui.muted);
        label.setMaxLines(8);
        label.setPadding(ui.dp(4),ui.dp(6),ui.dp(4),ui.dp(6));
        form.addView(label);
        return label;
    }
    EditText input(String hint,String initial) {
        EditText field=new EditText(activity);
        field.setHint(hint);
        field.setSingleLine();
        field.setTextSize(15);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(512)});
        field.setText(initial);
        form.addView(field,MATCH,ui.dp(48));
        return field;
    }
    Spinner options(int initial,String... names) {
        Spinner field=new Spinner(activity);
        field.setAdapter(new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,names));
        field.setSelection(initial);
        form.addView(field,MATCH,ui.dp(48));
        return field;
    }
    CheckBox check(String text,boolean checked) {
        CheckBox box=new CheckBox(activity);
        box.setChecked(checked);
        box.setText(text);
        form.addView(box);
        return box;
    }
    void show(String title,String action,Runnable apply) {
        ScrollView scroll=new ScrollView(activity);
        scroll.addView(form);
        AlertDialog dialog=new SheetBuilder(activity).setTitle(title).setView(scroll)
                .setNegativeButton("取消",null).setPositiveButton(action,null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try { apply.run(); dialog.dismiss(); }
            catch(NumberFormatException bad) { activity.notice("请填写有效的整数"); }
            catch(IllegalArgumentException bad) { activity.notice(bad.getMessage()); }
        });
    }
    static String text(EditText field) { return field.getText().toString().trim(); }
    void rule(DebugRule old,boolean pending,Consumer<DebugRule> apply) {
        hint(pending?"源码位置不确定，请核对行号并重新启用":"源码行号 · "+old.file+
                (old.last==0?"":"   上次命中 "+android.text.format.DateFormat.format("HH:mm:ss",old.last)));
        if(old.invalid) hint("本次求值失败，保存后重新启用。");
        EditText line=input("源码行号",String.valueOf(old.line));
        line.setInputType(InputType.TYPE_CLASS_NUMBER);
        Spinner kind=options(old.function?1:0,"行断点","函数进入 · 填写定义行");
        EditText ordinal=input("同一行的第几个函数，0 表示全部",""+old.ordinal);
        ordinal.setInputType(InputType.TYPE_CLASS_NUMBER);
        TextView help=hint("同一行多个函数可填写序号，0 表示全部。");
        kind.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent,View v,int pos,long id) {
                ordinal.setVisibility(pos==1?View.VISIBLE:View.GONE);
                help.setVisibility(ordinal.getVisibility());
                if(pos==1) ordinal.setHint("函数序号，0 表示全部");
            }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        Spinner count=options(old.count.ordinal(),"每次到达","仅第 N 次","从第 N 次开始","每 N 次");
        EditText nth=input("N，正整数",""+old.nth);
        nth.setInputType(InputType.TYPE_CLASS_NUMBER);
        count.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent,View v,int pos,long id) {
                nth.setVisibility(pos==0?View.GONE:View.VISIBLE);
            }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        EditText condition=input("条件，例如 i > 5",old.condition);
        EditText log=input("日志模板，例如 第 {i} 次",old.log);
        CheckBox enabled=check("启用断点",old.enabled);
        CheckBox pause=check("命中时暂停",old.pause);
        CheckBox once=check("首次命中后移除",old.once);
        hint("条件与插值仅支持只读表达式。取消暂停可只记录日志。");
        show("断点设置 · "+old.file,"保存",()->{
            DebugRule r=new DebugRule(old.file,Integer.parseInt(text(line)));
            r.function=kind.getSelectedItemPosition()==1;
            r.ordinal=r.function?Integer.parseInt(text(ordinal)):0;
            r.enabled=enabled.isChecked();
            r.pause=pause.isChecked();
            r.once=once.isChecked();
            r.count=DebugRule.Count.values()[count.getSelectedItemPosition()];
            r.nth=r.count==DebugRule.Count.ALWAYS?1:Integer.parseInt(text(nth));
            r.condition=text(condition);r.log=text(log);
            r.validate();
            apply.accept(r);
        });
    }
    void exceptions(DebugSettings settings,Runnable update) {
        Spinner policy=options(settings.policy,"只保留未捕获异常现场","未捕获异常抛出时暂停","所有异常抛出时暂停（含受保护调用）");
        EditText include=input("仅匹配包含的文字，可留空",settings.include);
        EditText exclude=input("忽略包含的文字，可留空",settings.exclude);
        hint("继续后错误仍按 Lua 规则传播。筛选只影响抛出时暂停。");
        show("异常断点","保存",()->{
            settings.policy=policy.getSelectedItemPosition();
            settings.include=text(include);
            settings.exclude=text(exclude);
            update.run();
        });
    }
}
