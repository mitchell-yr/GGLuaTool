package mituran.gglua.tool.debugger;

import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import mituran.gglua.tool.SheetBuilder;
import java.util.*;

import static mituran.gglua.tool.debugger.DebugUi.*;

final class DebugInspector {
    private final DebugActivity activity;
    private final DebugUi ui;
    private final LinearLayout tabs,body;
    private final ScrollView scroll;
    private final TextView console;
    private final StringBuilder output=new StringBuilder();
    private List<DebugVm.Location> frames=Collections.emptyList();
    private List<DebugValues.Row> variables=Collections.emptyList();
    private final Map<Integer,List<DebugValues.Row>> snapshots=new HashMap<>();
    private record Level(int id,String name,int offset,String object) {}
    private String object="";
    private final Deque<Level> history=new ArrayDeque<>();
    private int tab, frame, parent, offset, sequence;
    private String title="";
    private boolean readonly, next, addable, undo, loading;

    DebugInspector(DebugActivity activity,DebugUi ui,LinearLayout panel) {
        this.activity=activity;
        this.ui=ui;
        tabs=ui.row();
        panel.addView(tabs,MATCH,ui.dp(40));
        int index=0;
        for(String name:new String[]{"变量","调用栈","断点","日志"}) {
            int i=index++;
            ui.weighted(tabs,ui.button(name,ui.muted,()->select(i)));
        }
        ui.rule(panel);
        scroll=new ScrollView(activity);
        scroll.setFillViewport(true);
        ui.weighted(panel,scroll);
        body=ui.column();
        scroll.addView(body, MATCH,WRAP);
        console=ui.label("",13,ui.ink);
        console.setMaxLines(Integer.MAX_VALUE);
        console.setTypeface(Typeface.MONOSPACE);
        console.setTextIsSelectable(true);
        console.setPadding(ui.dp(15),ui.dp(12),ui.dp(15),ui.dp(20));
        select(0);
    }
    void log(String s) {
        if(output.length()>=98304) return;
        output.append(s);
        if(tab==3) {
            console.setText(output.toString());
            scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
        }
    }
    void clear(boolean clearLog) {
        if(clearLog) output.setLength(0);
        snapshots.clear();
        frames=Collections.emptyList();
        variables=Collections.emptyList();
        sequence=0;
        resetPage();
        readonly=true;
        if(clearLog) select(3);
        else draw();
    }
    private void resetPage() {
        frame=parent=offset=0;
        history.clear();
        object="";
        next=undo=addable=loading=false;
        title="";
    }
    void halt(Bundle data,boolean error) {
        resetPage();
        snapshots.clear();
        sequence=data.getInt("seq");
        frames=DebugWire.locations(data);
        variables=Collections.emptyList();
        readonly=error;
        loading=!error;
        if(error) log("\n"+data.getString("text")+"\n");
        select(error ? 3 : 0);
        if(!frames.isEmpty()) activity.showLocation(frames.get(0),true);
    }
    void page(Bundle data) {
        if(data.getInt("seq")!=sequence) return;
        int at=data.getInt("frame");
        if(readonly) snapshots.put(at,DebugWire.rows(data));
        if(at!=frame || data.getInt("parent")!=parent || data.getInt("offset")!=offset) return;
        variables=DebugWire.rows(data);
        loading=false;
        addable=data.getBoolean("add");
        next=data.getBoolean("more");
        undo=data.getBoolean("undo");
        if(tab==0) draw();
    }
    void notice() { loading=false; if(tab==0) draw(); }
    void pointsChanged() { if (tab==2) draw(); }
    private void select(int index) {
        tab=index;
        for(int i=0;i<tabs.getChildCount();i++) {
            TextView b=(TextView)tabs.getChildAt(i);
            b.setTextColor(tab==i ? ui.blue : ui.muted);
            b.setBackgroundColor(tab==i ? ui.wash : Color.WHITE);
        }
        draw();
        scroll.scrollTo(0,0);
    }
    private void draw() {
        body.removeAllViews();
        switch (tab) {
            case 0 -> showValues();
            case 1 -> showFrames();
            case 2 -> activity.showPoints(body);
            case 3 -> {
                console.setText(output.length()==0 ? "脚本输出会显示在这里" : output.toString());
                body.addView(console,MATCH,WRAP);
            }
        }
    }
    private void info(String s) {
        TextView label=ui.label(s,13,ui.muted);
        label.setPadding(ui.dp(15),ui.dp(12),ui.dp(12),ui.dp(12));
        label.setMaxLines(3);
        body.addView(label,MATCH,WRAP);
    }
    private void showFrames() {
        if(frames.isEmpty()) info("暂停后可以查看当前调用路径");
        for(int i=0;i<frames.size();i++) {
            DebugVm.Location loc=frames.get(i);
            int index=i;
            TextView row=ui.button(loc.name()+"\n"+loc.file()+"  ·  第 "+loc.line()+" 行",i==frame ? ui.blue : ui.ink,()->{
                resetPage();
                frame=index;
                activity.showLocation(loc,false);
                if (readonly) variables=snapshots.getOrDefault(frame,Collections.emptyList());
                else request();
                select(0);
            });
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMaxLines(2);
            row.setPadding(ui.dp(16),0,ui.dp(10),0);
            body.addView(row,MATCH,ui.dp(60));
            ui.rule(body);
        }
    }
    private Bundle command(String op) {
        Bundle b=new Bundle();
        b.putInt("seq",sequence);
        b.putInt("parent",parent);
        b.putInt("offset",offset);
        b.putInt("frame",frame);
        b.putString("op",op);
        return b;
    }
    private void request() {
        loading=true;
        variables=Collections.emptyList();
        activity.action(command("page"));
        if(tab==0) draw();
    }
    private void showValues() {
        if(frames.isEmpty()) { info("点击行号设置断点，或从首行暂停后查看变量"); return; }
        if(loading) { info("正在读取变量…"); return; }
        LinearLayout tools=ui.row();
        tools.setPadding(ui.dp(10),0,ui.dp(8),0);
        if(parent!=0) tools.addView(ui.button("‹ 返回",ui.blue,()->{
            Level last=history.pop();
            parent=last.id; title=last.name; offset=last.offset; object=last.object;
            request();
        }));
        TextView caption=ui.label(readonly ? "异常快照 · 只读" :
                parent==0 ? frames.get(frame).file()+" · 第 "+frames.get(frame).line()+" 行" : title,12,ui.muted);
        ui.weighted(tools,caption);
        if(addable) tools.addView(ui.button("＋ 字段",ui.blue,()->edit(null,"")));
        if(undo) tools.addView(ui.button("撤销修改",ui.blue,()->activity.action(command("undo"))));
        body.addView(tools,MATCH,ui.dp(40));
        if(variables.isEmpty()) info(readonly ? "本层没有可显示的快照" : "此处暂无可见变量");
        String group="";
        Map<String,Integer> occurrences=new HashMap<>();
        for (DebugValues.Row row:variables) occurrences.merge(row.name(),1,Integer::sum);
        for(DebugValues.Row row:variables) {
            if(!group.equals(row.group())) {
                group=row.group();
                TextView header=ui.label(group.equals("参数") || group.equals("字段") ? group : group+"变量",12,ui.muted);
                header.setBackgroundColor(0xfff4f7fb);
                header.setPadding(ui.dp(16),0,0,0);
                body.addView(header,MATCH,ui.dp(26));
            }
            LinearLayout line=ui.row();
            line.setPadding(ui.dp(16),0,ui.dp(14),0);
            String binding=occurrences.get(row.name())>1 ? row.name()+" · #"+row.handle() : row.name();
            TextView name=ui.label(binding,14,ui.ink);
            name.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
            line.addView(name,new LinearLayout.LayoutParams(0,MATCH,0.9f));
            TextView type=ui.label(row.type(),12,ui.muted);
            line.addView(type,ui.dp(54),MATCH);
            String text=row.type().equals("字符串") ? "\""+row.text()+"\"" : row.text();
            boolean changed=!row.old().isEmpty();
            boolean reference=row.table() && (row.text().equals(object)
                    || history.stream().anyMatch(level->level.object.equals(row.text())));
            TextView value=ui.label((changed?row.old()+" → ":"")+(reference?"引用 ":"")+text+(row.table()?"  ›":""),14,
                    changed?0xff087752:row.table() || row.editable() ? ui.blue:ui.ink);
            value.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            ui.weighted(line,value);
            line.setBackgroundResource(android.R.drawable.list_selector_background);
            line.setOnClickListener(v->{
                if(row.table()) {
                    if(reference) {
                        while(!object.equals(row.text()) && !history.isEmpty()) {
                            Level level=history.pop();
                            parent=level.id; title=level.name; offset=level.offset; object=level.object;
                        }
                        offset=0;
                        scroll.scrollTo(0,0);
                        request();
                        return;
                    }
                    if(history.size()>=16) { activity.notice("已到查看深度上限，循环引用可按编号识别"); return; }
                    history.push(new Level(parent,title,offset,object));
                    object=row.text();
                    parent=row.handle(); title=row.name()+"  "+row.text(); offset=0;
                    scroll.scrollTo(0,0);
                    request();
                } else if(row.editable()) edit(row,binding);
                else new SheetBuilder(activity).setTitle(row.name()+" · "+row.type())
                            .setMessage(row.text()).setPositiveButton("关闭",null).show();
            });
            body.addView(line,MATCH,ui.dp(44));
            ui.rule(body);
        }
        if (offset>0) body.addView(ui.button("上一页",ui.blue,()->{offset-=DebugValues.PAGE;request();scroll.scrollTo(0,0);}));
        if (next) body.addView(ui.button("下一页",ui.blue,()->{offset+=DebugValues.PAGE;request();scroll.scrollTo(0,0);}));
    }
    private void edit(DebugValues.Row row,String binding) {
        LinearLayout form=ui.column();
        form.setPadding(ui.dp(18),0,ui.dp(18),0);
        EditText key=new EditText(activity);
        CheckBox numeric=new CheckBox(activity);
        if(row==null) {
            key.setHint("字段名");
            key.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(512)});
            key.setSingleLine();
            numeric.setText("整数键");
            form.addView(key);form.addView(numeric);
        }
        String[] types={"字符串","整数","浮点","布尔","nil"};
        Spinner spinner=new Spinner(activity);
        spinner.setAdapter(new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,types));
        spinner.setSelection(row==null ? 0 : Arrays.asList(types).indexOf(row.type()));
        form.addView(spinner,MATCH,ui.dp(48));
        EditText value=new EditText(activity);
        value.setMaxLines(5);
        value.setHint("输入新值，布尔值为 true / false");
        if(row!=null) value.setText(row.text());
        value.setSelectAllOnFocus(true);
        form.addView(value);
        TextView preview=ui.label("",12,ui.blue);
        preview.setTypeface(Typeface.MONOSPACE);
        preview.setMaxLines(5);
        form.addView(preview);
        Runnable refresh=()->{
            String type=types[spinner.getSelectedItemPosition()];
            String input=value.getText().toString();
            value.setVisibility("nil".equals(type) ? View.GONE : View.VISIBLE);
            preview.setText("");
            try {
                if(type.equals("整数")) {
                    long n=Long.parseLong(DebugValues.parse(type,input).tojstring());
                    preview.setText(n+"   0x"+Long.toHexString(n).toUpperCase(Locale.ROOT)+"\n0b"+Long.toBinaryString(n));
                } else if(type.equals("浮点")) {
                    var parsed=DebugValues.parse(type,input);
                    preview.setText("实际保存为"+DebugValues.kind(parsed)+"  "+DebugValues.describe(parsed));
                }
            } catch(IllegalArgumentException ignored) { preview.setText("请输入有效的"+type); }
        };
        value.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {}
            public void afterTextChanged(android.text.Editable s) { refresh.run(); }
        });
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent,View v,int position,long id) { refresh.run(); }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        TextView help=ui.label("仅在本次运行生效 · 表字段设为 nil 将删除该字段",12,ui.muted);
        help.setMaxLines(2);
        form.addView(help);
        Bundle cmd=command(row==null ? "add":"set");
        ScrollView scroller=new ScrollView(activity);
        scroller.addView(form);
        AlertDialog dialog=new SheetBuilder(activity).setTitle(row==null ? "新增字段" : "修改 "+binding)
                .setView(scroller).setNegativeButton("取消",null).setPositiveButton("应用",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String type=types[spinner.getSelectedItemPosition()];
            String input=value.getText().toString();
            try {
                if(input.length()>8192) throw new IllegalArgumentException("输入过长");
                DebugValues.parse(type,input);
                if(row==null && numeric.isChecked()) DebugValues.parse("整数",key.getText().toString());
            } catch (IllegalArgumentException bad) { value.setError(bad.getMessage()); return; }
            cmd.putInt("id",row==null ? 0 : row.handle());
            cmd.putString("key",key.getText().toString());
            cmd.putBoolean("numeric",numeric.isChecked());
            cmd.putString("value",input);
            cmd.putString("type",type);
            activity.action(cmd);
            dialog.dismiss();
        });
    }
}
