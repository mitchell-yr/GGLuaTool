package mituran.gglua.tool.debugger;

import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import mituran.gglua.tool.SheetBuilder;
import java.util.*;
import mituran.gglua.tool.editor.LuaCompletionCatalog;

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
    private boolean readonly, next, addable, undo, loading, suspended;
    private List<DebugValues.Row> watched=Collections.emptyList();
    private List<String> probes=Collections.emptyList();
    private final Deque<String> inputs=new ArrayDeque<>();
    private String expression="";
    private boolean watchesChanged;
    private String path="";
    private final Map<Integer,String> paths=new HashMap<>();

    DebugInspector(DebugActivity activity,DebugUi ui,LinearLayout panel) {
        this.activity=activity;
        this.ui=ui;
        tabs=ui.row();
        panel.addView(tabs,MATCH,ui.dp(40));
        int index=0;
        for(String name:new String[]{"变量","调用栈","断点","日志","监视"}) {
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
        if(clearLog) { output.setLength(0);inputs.clear();expression="";watchesChanged=false; }
        watched=Collections.emptyList();
        probes=Collections.emptyList();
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
        paths.clear();path="";
        object="";
        next=undo=addable=loading=suspended=false;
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
        select(error ? 3 : tab==4 && !activity.config.watches.isEmpty() ? 4 : 0);
        if(!frames.isEmpty()) activity.showLocation(frames.get(0),true);
        if(!error && watchesChanged) syncWatches();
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
        suspended=data.getBoolean("suspended");
        undo=data.getBoolean("undo") && !suspended;
        if(data.containsKey("watch")) watched=DebugWire.rows(data.getBundle("watch"));
        if(data.containsKey("probes")) probes=data.getStringArrayList("probes");
        if(tab==0 || tab==4) draw();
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
            case 4 -> showWatch();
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
        path=paths.getOrDefault(parent,"");
        loading=true;
        variables=Collections.emptyList();
        activity.action(command("page"));
        if(tab==0) draw();
    }
    private void showValues() {
        if(frames.isEmpty()) { info("点击行号设置断点，或从首行暂停后查看变量"); return; }
        if(loading) { info("正在读取变量…"); return; }
        if(!readonly && suspended) info("该协程已挂起，只能查看");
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
            String full=parent==0?row.name():path+(row.name().startsWith("[")?"":".")+row.name();
            if(!readonly && !row.group().equals("变参")) line.setOnLongClickListener(v->{
                new SheetBuilder(activity).setTitle(binding).setItems(new String[]{"添加监视","数据断点","快速求值"},
                        (d,i)->{ if(i==0) watch(full); else if(i==1) probe(full); else {expression=full; evaluate();} }).show();
                return true;
            });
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
                    path=full;paths.put(row.handle(),full);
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

    private boolean live() { return sequence>0 && !readonly; }
    private void showWatch() {
        LinearLayout tools=ui.row();
        ui.weighted(tools,ui.button("＋ 监视",ui.blue,()->watch(activity.selectedText())));
        ui.weighted(tools,ui.button("控制台",ui.ink,this::evaluate));
        ui.weighted(tools,ui.button("数据断点",ui.ink,()->probe("")));
        ui.weighted(tools,ui.button("修改历史",ui.ink,this::history));
        body.addView(tools,MATCH,ui.dp(44));
        if(activity.config.watches.isEmpty())
            info("添加表达式，例如 items[1].name。每次暂停、换帧和修改变量后更新。");
        for(int i=0;i<activity.config.watches.size();i++) {
            String input=activity.config.watches.get(i);
            DebugValues.Row result=i<watched.size()?watched.get(i):null;
            String value=result==null?"等待暂停":(result.old().isEmpty()?"":result.old()+" → ")+result.text();
            LinearLayout row=ui.row();
            TextView item=ui.button(input+"\n"+value,ui.ink,()->{
                if(result!=null && result.table()) openTable(result.handle(),input);
                else message(input,value);
            });
            item.setOnLongClickListener(v->{
                new SheetBuilder(activity).setTitle(input).setItems(new String[]{"置顶","复制表达式"},(d,which)->{
                    if(which==0) {
                        activity.config.watches.remove(input);
                        activity.config.watches.add(0,input);
                        updateWatches();
                    } else {
                        android.content.ClipboardManager clipboard=activity.getSystemService(android.content.ClipboardManager.class);
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("监视表达式",input));
                    }
                }).show();
                return true;
            });
            if(result!=null && !result.old().isEmpty()) item.setTextColor(0xff087752);
            item.setMaxLines(2);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(ui.dp(14),0,0,0);
            ui.weighted(row,item);
            row.addView(ui.button("移除",ui.danger,()->{
                activity.config.watches.remove(input);
                updateWatches();
            }));
            body.addView(row,MATCH,ui.dp(58));
            ui.rule(body);
        }
        for(int i=0;i<probes.size();i++) {
            int index=i;
            String desc=probes.get(i);
            LinearLayout row=ui.row();
            TextView label=ui.label("数据断点 · "+desc,13,ui.muted);
            label.setPadding(ui.dp(14),0,0,0);
            ui.weighted(row,label);
            row.addView(ui.button("移除",ui.danger,()->{
                Bundle cmd=command("removeProbe");
                cmd.putInt("id",index);
                activity.action(cmd);
            }));
            body.addView(row,MATCH,ui.dp(48));
        }
    }
    private void message(String title,String text) {
        TextView content=ui.label(text,15,ui.ink);
        content.setTextIsSelectable(true);
        content.setMaxLines(Integer.MAX_VALUE);
        content.setPadding(ui.dp(20),ui.dp(8),ui.dp(20),ui.dp(14));
        ScrollView scroll=new ScrollView(activity);
        scroll.addView(content);
        new SheetBuilder(activity).setTitle(title).setView(scroll).setPositiveButton("关闭",null).show();
    }
    private void updateWatches() {
        activity.config.save();
        watched=Collections.emptyList();
        watchesChanged=true;
        if(live()) syncWatches();
        select(4);
    }
    private void syncWatches() {
        Bundle cmd=command("watches");
        cmd.putStringArrayList("watches",new ArrayList<>(activity.config.watches));
        activity.action(cmd);
        watchesChanged=false;
    }
    void watch(String initial) {
        DebugSheets form=new DebugSheets(activity,ui);
        EditText field=form.input("只读表达式",initial);
        form.hint("监视表达式保存在本项目。仅支持变量、表路径和标量运算。长按监视项可置顶或复制。");
        form.show("添加监视","添加",()->{
            String input=DebugSheets.text(field);
            if(input.isEmpty()) throw new IllegalArgumentException("请填写表达式");
            List<String> watches=activity.config.watches;
            if(watches.size()>=16) throw new IllegalArgumentException("最多添加 16 条监视");
            if(!watches.contains(input)) watches.add(input);
            updateWatches();
        });
    }
    void probe(String initial) {
        if(!live() || suspended) {activity.notice("请先暂停并选择当前协程的栈帧");return;}
        DebugSheets form=new DebugSheets(activity,ui);
        EditText field=form.input("变量或表路径",initial);
        Spinner mode=form.options(0,"行级 · 值变化","行级 · 变为指定值","行级 · 超过阈值","行级 · 低于阈值",
                "指令级 · 值变化","指令级 · 直接写入");
        EditText target=form.input("指定值或阈值，例如 100 或 '完成'","");
        form.hint("行级检查可能漏掉同一行内恢复的值。指令级在下一条指令前检查。直接写入覆盖常规赋值、闭包与原始表写入，不含宿主库、元方法、批量和调用返回写入。");
        Bundle cmd=command("probe");
        form.show("添加数据断点","添加",()->{
            if(DebugSheets.text(field).isEmpty()) throw new IllegalArgumentException("请输入目标");
            cmd.putString("value",DebugSheets.text(field));
            cmd.putString("target",DebugSheets.text(target));
            cmd.putString("type",DebugProbe.Mode.values()[mode.getSelectedItemPosition()].name());
            activity.action(cmd);
            select(4);
        });
    }
    void history() {
        if(!live()) {activity.notice("暂停后可以查看本次修改历史");return;}
        activity.action(command("history"));
    }
    void evaluate() {
        if(!live()) {activity.notice("请先暂停执行"); return;}
        DebugSheets form=new DebugSheets(activity,ui);
        Spinner mode=suspended?form.options(0,"只读求值"):form.options(0,"只读求值","预览赋值");
        EditText input=form.input("例如 total + 1",expression);
        input.setSingleLine(false);
        input.setMaxLines(4);
        input.getLayoutParams().height=WRAP;
        input.setMinLines(2);
        input.setTypeface(Typeface.MONOSPACE);
        form.hint(suspended?"挂起协程只允许只读求值。":"赋值示例  total = 500。确认后仅修改当前会话。");
        form.action("补全",()->complete(input));
        form.action("输入历史",()->{
            if(inputs.isEmpty()) {activity.notice("还没有输入记录");return;}
            String[] entries=inputs.toArray(new String[0]);
            new SheetBuilder(activity).setTitle("本次输入").setItems(entries,(d,i)->input.setText(entries[i]))
                    .setNegativeButton("清空",(d,i)->{inputs.clear();expression="";input.setText("");}).show();
        });
        Bundle cmd=command("eval");
        form.show("调试控制台","执行",()->{
            expression=DebugSheets.text(input);
            if(expression.isEmpty()) throw new IllegalArgumentException("请输入表达式");
            inputs.remove(expression);
            inputs.addFirst(expression);
            if(inputs.size()>40) inputs.removeLast();
            cmd.putString("op",mode.getSelectedItemPosition()==0?"eval":"preview");
            cmd.putString("value",expression);
            activity.action(cmd);
        });
    }
    private void openTable(int id,String input) {
        int index=frame;
        resetPage();
        frame=index;
        parent=id;
        title=input;
        paths.put(id,input);
        history.push(new Level(0,"",0,""));
        select(0);
        request();
    }
    void result(Bundle data) {
        if(!live() || data.getInt("seq")!=sequence || data.getInt("frame")!=frame) return;
        String message=data.getString("text","");
        switch(data.getString("op","")) {
            case "history" -> message("修改历史",message.isEmpty()?"本次尚无修改":message);
            case "evalError" -> {
                DebugVm.Location loc=frames.get(frame);
                new SheetBuilder(activity).setTitle("求值失败").setMessage(message)
                        .setPositiveButton("修改表达式",(d,i)->evaluate())
                        .setNeutralButton(loc.file()+" · 第 "+loc.line()+" 行",(d,i)->activity.showLocation(loc,false))
                        .setNegativeButton("关闭",null).show();
            }
            case "preview" -> new SheetBuilder(activity).setTitle("确认赋值").setMessage(message)
                    .setNegativeButton("取消",null).setPositiveButton("应用",(d,i)->{
                        data.putString("op","apply");
                        activity.action(data);
                    }).show();
            case "eval" -> {
                String input=data.getString("value");
                TextView value=ui.label(message,16,ui.ink);
                value.setTextIsSelectable(true);
                value.setMaxLines(20);
                value.setPadding(ui.dp(20),ui.dp(10),ui.dp(20),ui.dp(10));
                AlertDialog.Builder sheet=new SheetBuilder(activity).setTitle(input).setView(value)
                        .setPositiveButton("继续求值",(d,i)->evaluate())
                        .setNegativeButton("添加监视",(d,i)->watch(input));
                if(data.containsKey("table")) sheet.setNeutralButton("展开表",(d,i)->openTable(data.getInt("table"),input));
                sheet.show();
            }
        }
    }

    private void complete(EditText input) {
        int end=Math.max(0,input.getSelectionStart()),begin=end;
        String source=input.getText().toString();
        while(begin>0 && Character.isJavaIdentifierPart(source.charAt(begin-1))) begin--;
        String prefix=source.substring(begin,end);
        Set<String> names=new LinkedHashSet<>();
        if(source.substring(0,begin).endsWith("gg.")) {
            for(var entry:LuaCompletionCatalog.ggMembers(prefix)) if(!entry.callable) names.add(entry.label);
        } else {
            for(var row:variables) if(row.name().startsWith(prefix)) names.add(row.name());
            for(String word:LuaCompletionCatalog.luaWords()) if(word.startsWith(prefix)) names.add(word);
        }
        if(names.isEmpty()) {activity.notice("没有匹配项");return;}
        int start=begin;
        String[] labels=names.toArray(new String[0]);
        new SheetBuilder(activity).setTitle("补全").setItems(labels,(d,i)->{
            input.getText().replace(start,end,labels[i]);
            input.setSelection(start+labels[i].length());
        }).show();
    }
}
