package mituran.gglua.tool.debugger;

import android.content.res.Configuration;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.*;
import mituran.gglua.tool.DebugProject;
import mituran.gglua.tool.SheetBuilder;

import java.util.*;
import java.util.function.Consumer;

import static mituran.gglua.tool.debugger.DebugUi.*;
import static mituran.gglua.tool.debugger.DebugWire.*;

/** A read-only snapshot workspace. The original editor stays in its own activity. */
public final class DebugActivity extends AppCompatActivity {
    private DebugProject project;
    private DebugFolders folders;
    private DebugSourceView source;
    private DebugInspector inspector;
    private DebugUi ui;
    private LinearLayout split, panel, actions;
    private TextView filename, state;
    private DebugLink link;
    private AlertDialog interaction;
    DebugSettings config;
    private int automatic;
    private String filter="";
    private void filterRules() {
        DebugSheets form=new DebugSheets(this,ui);
        EditText input=form.input("文件、行号、条件或日志",filter);
        form.show("搜索断点","筛选",()->{
            filter=DebugSheets.text(input);
            inspector.pointsChanged();
        });
    }
    private void batchRules() {
        String[] options={"搜索断点","全部启用","全部停用","取消筛选"};
        new SheetBuilder(this).setTitle("管理断点").setItems(options,(d,i)->{
            if(i==0) {filterRules();return;}
            if(i==3) {filter="";inspector.pointsChanged();return;}
            for(DebugRule r:new ArrayList<>(config.rules.values())) {
                if(config.pending.containsKey(r.key())) continue;
                r.enabled=i==1;
                r.invalid=false;
                r.visits=r.hits=r.last=0;
                put(r);
            }
            changed();
        }).show();
    }
    private final Runnable advance=()->{
        if(automatic>0 && "paused".equals(this.mode)) {
            if(hasWindowFocus()) resume(DebugVm.Step.OVER);
            else {cancelAutomatic();controls("paused");}
        }
    };
    private final Map<String,BitSet> valid=new HashMap<>();
    private Map<String,String> files;
    private String shown, entry, mode;
    private int sequence;
    private float fraction=.45f;
    private boolean landscape, exception, selection;
    private DebugVm.Location execution,selected;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        project=DebugProject.take();
        if(project==null) {finish();return;}
        ui=new DebugUi(this);
        config=new DebugSettings(this,project.id);
        folders=new DebugFolders(this,project.id,this::status);
        entry="code.lua";
        build();
        status("正在读取项目快照");
        getOnBackPressedDispatcher().addCallback(this,new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { leave(); }
        });
        new Thread(()->{
            try {
                Map<String,String> snapshot=project.snapshot();
                config.load(snapshot);
                runOnUiThread(()->{
                    if (isDestroyed() || isFinishing()) return;
                    files=snapshot;
                    showFile(project.file,0);
                    controls("idle");
                    status(config.pending.isEmpty()?"准备就绪 · 点击行号设置断点":"准备就绪 · 有断点需要重新定位");
                });
            } catch(Exception e) {
                runOnUiThread(()->{notice("无法读取项目快照 · "+e.getMessage());finish();});
            }
        },"Debug-files").start();
    }

    private void build() {
        LinearLayout root=ui.column();
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(Color.WHITE);
        LinearLayout top=ui.row();
        top.setPadding(ui.dp(6),0,ui.dp(6),0);
        top.addView(ui.button("‹ 编辑",ui.blue,this::leave));
        filename=ui.button("源码",ui.ink,this::chooseFile);
        ui.weighted(top,filename);
        TextView badge=ui.label("内置调试",12,ui.blue);
        badge.setBackground(ui.rounded(ui.wash,6));
        badge.setPadding(ui.dp(7),ui.dp(4),ui.dp(7),ui.dp(4));
        top.addView(badge);
        TextView options=ui.button("⋯",ui.ink,this::settings);
        options.setContentDescription("调试设置");
        options.setTextSize(22);
        top.addView(options,ui.dp(44),MATCH);
        root.addView(top,MATCH,ui.dp(50));
        ui.rule(root);
        split=ui.column();
        ui.weighted(root,split);
        source=new DebugSourceView(this,this::toggle);
        source.edit=this::editRule;
        source.subscribeEvent(io.github.rosemoe.sora.event.SelectionChangeEvent.class,(e,receipt)->{
            var cursor=source.getCursor();
            boolean canWatch=cursor.isSelected() && cursor.getRight()-cursor.getLeft()<=512;
            badge.setText(canWatch?"＋ 监视选区":"内置调试");
            badge.setOnClickListener(canWatch?v->inspector.watch(selectedText()):null);
            badge.setClickable(canWatch);
        });
        split.addView(source);
        panel=ui.column();
        split.addView(panel);
        LinearLayout handle=ui.row();
        handle.setGravity(Gravity.CENTER);
        handle.setBackgroundColor(0xfff4f7fc);
        View grip=new View(this);
        grip.setBackground(ui.rounded(0xffbdc8da,4));
        handle.addView(grip,ui.dp(38),ui.dp(4));
        handle.setContentDescription("拖动调整面板，点按折叠或还原");
        handle.setOnClickListener(v->{fraction=fraction>.3f?.12f:.45f;layoutPanes();});
        handle.setOnTouchListener(new View.OnTouchListener() {
            float initial,percent;
            @Override public boolean onTouch(View v,MotionEvent event) {
                float pos=landscape ? event.getRawX() : event.getRawY();
                int size=landscape ? split.getWidth() : split.getHeight();
                switch(event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {initial=pos;percent=fraction;}
                    case MotionEvent.ACTION_MOVE -> {
                        if(size>0) {
                            fraction=Math.min(.94f,Math.max(.1f,percent+(initial-pos)/size));
                            layoutPanes();
                        }
                    }
                    case MotionEvent.ACTION_UP -> { if(Math.abs(pos-initial)<ui.dp(4)) v.performClick(); }
                }
                return true;
            }
        });
        panel.addView(handle,MATCH,ui.dp(18));
        state=ui.label("",13,ui.muted);
        state.setBackgroundColor(0xfff4f7fc);
        state.setPadding(ui.dp(14),0,ui.dp(12),0);
        state.setOnClickListener(v->{
            if(execution!=null) showLocation(execution,false);
            else if(state.length()>0) notice(state.getText().toString());
        });
        panel.addView(state,MATCH,ui.dp(30));
        actions=ui.row();
        actions.setPadding(ui.dp(5),0,ui.dp(5),0);
        panel.addView(actions,MATCH,ui.dp(46));
        ui.rule(panel);
        inspector=new DebugInspector(this,ui,panel);
        setContentView(root);
        split.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if (b-t!=ob-ot || r-l!=or-ol) split.post(this::layoutPanes);
        });
        layoutPanes();
    }

    private void layoutPanes() {
        landscape=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        split.setOrientation(landscape?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        int space=landscape?split.getWidth():split.getHeight();
        int wanted=Math.round(space*fraction);
        int size=Math.min(space,Math.max(ui.dp(landscape ? 275:95),wanted));
        source.setLayoutParams(new LinearLayout.LayoutParams(landscape?0:MATCH,landscape?MATCH:0,1));
        panel.setLayoutParams(new LinearLayout.LayoutParams(landscape?size:MATCH,landscape?MATCH:size));
        panel.setPadding(landscape ? 1 : 0,0,0,0);
    }
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (split!=null) split.post(this::layoutPanes);
    }
    private void button(String name,int color,Runnable action) {
        TextView b=ui.button(name,color,action);
        if(actions.getChildCount()==0 && color==ui.blue) {
            b.setBackground(ui.rounded(ui.blue,9));
            b.setTextColor(Color.WHITE);
        }
        ui.weighted(actions,b);
        LinearLayout.LayoutParams params=(LinearLayout.LayoutParams)b.getLayoutParams();
        params.setMargins(ui.dp(2),ui.dp(4),ui.dp(2),ui.dp(4));
        b.setMinHeight(0);
        b.setPadding(0,0,0,0);
    }
    private void controls(String mode) {
        this.mode=mode;
        actions.removeAllViews();
        switch(mode) {
            case "idle","done" -> {
                button(mode.equals("done")?"重新调试":"开始",ui.blue,()->start(false));
                button("首行暂停",ui.ink,()->start(true));
                button("调试范围",ui.ink,this::scope);
                button("文件访问",ui.ink,folders::show);
            }
            case "paused" -> {
                if(automatic>0) {
                    button("暂停自动单步",ui.blue,()->{cancelAutomatic();controls("paused");});
                    button("停止",ui.danger,this::stop);
                    break;
                }
                button("继续",ui.blue,()->resume(DebugVm.Step.RUN));
                button("单步",ui.ink,()->resume(DebugVm.Step.OVER));
                button("进入",ui.ink,()->resume(DebugVm.Step.INTO));
                button("跳出",ui.ink,()->resume(DebugVm.Step.OUT));
                button("停止",ui.danger,this::stop);
            }
            default -> {
                if(mode.equals("running")) button("暂停",ui.blue,()->{
                    cancelAutomatic();
                    controls("pausing");
                    status("正在暂停…");
                    link.send(PAUSE,new Bundle());
                });
                button("停止",ui.danger,this::stop);
            }
        }
    }

    private void scope() {
        if(files==null || link!=null) return;
        List<String> choices=new ArrayList<>(Collections.singletonList("项目入口 · code.lua"));
        if(!project.file.equals("code.lua")) choices.add("仅当前文件 · "+project.file);
        if(project.selection!=null) choices.add("仅调试选区 · 独立执行");
        new SheetBuilder(this).setTitle("选择启动范围").setItems(choices.toArray(new String[0]),(d,i)->{
            selection=choices.get(i).startsWith("仅调试选区");
            entry=i==0?"code.lua":project.file;
            valid.clear();
            selected=execution=null;
            exception=false;
            inspector.clear(false);
            showFile(entry,0);
            status("已选择 · "+choices.get(i));
        }).show();
    }
    String selectedText() {
        var cursor=source.getCursor();
        if(!cursor.isSelected() || cursor.getRight()-cursor.getLeft()>512) return "";
        return source.getText().subSequence(cursor.getLeft(),cursor.getRight()).toString();
    }
    private void cancelAutomatic() {
        automatic=0;
        if(actions!=null) actions.removeCallbacks(advance);
    }
    private void autoStep() {
        DebugSheets form=new DebugSheets(this,ui);
        EditText delay=form.input("间隔毫秒，100–60000","500");
        delay.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        form.hint("自动单步跳过函数。断点、异常、交互等待或切换到后台时暂停自动推进。");
        form.show("自动逐行运行","启动",()->{
            int ms=Integer.parseInt(DebugSheets.text(delay));
            if(ms<100 || ms>60000) throw new IllegalArgumentException("请输入 100–60000 毫秒");
            if(!"paused".equals(mode)) return;
            automatic=ms;
            resume(DebugVm.Step.OVER);
        });
    }
    @Override protected void onStop() {
        if(automatic>0) {
            cancelAutomatic();
            if("paused".equals(mode)) controls("paused");
        }
        super.onStop();
    }
    private void settings() {
        if(files==null || "starting".equals(mode)) return;
        if(automatic>0) {
            cancelAutomatic();
            if("paused".equals(mode)) controls("paused");
        }
        Map<String,Runnable> options=new LinkedHashMap<>();
        if("paused".equals(mode)) {
            int line=source.getCursor().getLeftLine()+1;
            options.put("运行到光标 · 第 "+line+" 行",()->{
                if(!valid.containsKey(shown) || !valid.get(shown).get(line)) {notice("光标处没有可执行指令");return;}
                resume(DebugVm.Step.RUN,line);
            });
            options.put("自动逐行运行",this::autoStep);
            options.put("调试控制台",inspector::evaluate);
            options.put("数据断点",()->inspector.probe(""));
            options.put("修改历史",inspector::history);
        }
        options.put("异常断点",this::exceptions);
        options.put("切换源码",this::chooseFile);
        options.put("按行号添加或移除断点",this::askLine);
        if(link==null) {
            options.put("调试范围",this::scope);
            options.put("文件访问",folders::show);
            options.put("清除全部断点",()->{
                config.rules.clear();config.pending.clear();changed();
            });
        } else options.put("停止并重新调试",()->{stop();start(false);});
        String[] labels=options.keySet().toArray(new String[0]);
        new SheetBuilder(this).setTitle("调试设置 · "+(selection?"选区":entry))
                .setItems(labels,(d,i)->options.get(labels[i]).run()).show();
    }
    private void exceptions() {
        new DebugSheets(this,ui).exceptions(config,()->{if(link!=null) link.send(BREAK,config.policy());});
    }
    private void chooseFile() {
        if(files==null) return;
        String[] names=files.keySet().toArray(new String[0]);
        new SheetBuilder(this).setTitle("源码快照").setItems(names,(d,i)->showFile(names[i],0)).show();
    }
    private void showFile(String file,int line) {
        if(!files.containsKey(file)) return;
        if(!file.equals(shown)) {
            shown=file;
            source.setText(files.get(file));
            filename.setText(file+(files.size()>1?"  ▾":""));
        }
        markers();
        if(line>0) source.post(()->{
            if(!isDestroyed() && file.equals(shown) && line<=source.getLineCount())
                source.ensurePositionVisible(line-1,0,false);
        });
    }
    void showLocation(DebugVm.Location location,boolean current) {
        if(current) execution=location;
        selected=location;
        showFile(location.file(),location.line());
    }
    private int at(DebugVm.Location loc) { return loc!=null && loc.file().equals(shown) ? loc.line() : 0; }
    private void markers() {
        Set<Integer> visible=new HashSet<>();
        BitSet lines=valid.get(shown)==null?null:(BitSet)valid.get(shown).clone();
        for(DebugRule r:config.rules.values()) if(r.file.equals(shown)) {
            visible.add(r.line);
            if(lines!=null && r.function) lines.set(r.line,hasFunction(r));
            if(!r.enabled || config.muted || r.invalid) {
                if(lines==null) {lines=new BitSet();lines.set(1,source.getLineCount()+1);}
                lines.clear(r.line);
            }
        }
        source.markers(visible,lines,
                at(execution),at(selected),exception);
    }
    private void askLine() {
        if(shown==null) return;
        EditText input=new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setHint("行号 1–"+source.getLineCount());
        new SheetBuilder(this).setTitle(shown).setView(input).setPositiveButton("切换断点",(d,i)->{
            try {
                int line=Integer.parseInt(input.getText().toString());
                if(line>0 && line<=source.getLineCount()) { toggle(line);showFile(shown,line);return; }
            } catch(NumberFormatException ignored) {}
            notice("行号无效");
        }).setNegativeButton("取消",null).show();
    }
    private boolean hasFunction(DebugRule rule) {
        int n=0;
        for(int line:config.functions.getOrDefault(rule.file,new int[0])) if(line==rule.line) n++;
        return n>0 && rule.ordinal<=n;
    }
    private void changed() {
        config.save();
        markers();
        inspector.pointsChanged();
    }
    private void remove(DebugRule r) {
        config.rules.remove(r.key());
        config.pending.remove(r.key());
        if(link!=null) {
            Bundle update=new Bundle();
            update.putString("delete",r.file);
            update.putInt("line",r.line);
            link.send(BREAK,update);
        }
    }
    private void put(DebugRule rule) {
        config.rules.put(rule.key(),rule);
        if(link!=null) {
            Bundle update=new Bundle();
            update.putStringArray("rule",rule.pack());
            link.send(BREAK,update);
        }
    }
    private void toggle(int line) {
        if(shown==null || "starting".equals(mode)) return;
        DebugRule r=config.rules.get(shown+":"+line);
        if(r!=null) remove(r);
        else {
            if(config.rules.size()>=DebugSettings.LIMIT) {notice("每个项目最多 80 个断点");return;}
            put(new DebugRule(shown,line));
            if(valid.containsKey(shown) && !valid.get(shown).get(line)) notice("该行没有可执行指令");
        }
        changed();
    }
    private void editRule(int line) {
        if(shown==null) return;
        String file=shown;
        int length=source.getLineCount();
        DebugRule rule=config.rules.getOrDefault(shown+":"+line,new DebugRule(shown,line));
        DebugSheets form=new DebugSheets(this,ui);
        BitSet lines=valid.get(file);
        if(!rule.function && lines!=null && !lines.get(line)) {
            int before=lines.previousSetBit(line), after=lines.nextSetBit(line);
            int nearest=before<0 || after>=0 && after-line<line-before ? after : before;
            form.hint(nearest<0?"本文件没有可执行行":"该行没有可执行指令。最近可执行行是第 "+nearest+" 行，请核对后修改。");
        }
        form.rule(rule,config.pending.containsKey(rule.key()),r->{
            if(r.line>length || !file.equals(r.file)) throw new IllegalArgumentException("行号超出源码范围");
            if(!rule.key().equals(r.key()) && config.rules.containsKey(r.key()))
                throw new IllegalArgumentException("该行已有断点");
            if(!config.rules.containsKey(rule.key()) && config.rules.size()>=DebugSettings.LIMIT)
                throw new IllegalArgumentException("每个项目最多 80 个断点");
            remove(rule);
            put(r);
            changed();
        });
    }
    void showPoints(LinearLayout body) {
        LinearLayout tools=ui.row();
        ui.weighted(tools,ui.button("＋ 新建断点",ui.blue,()->editRule(source.getCursor().getLeftLine()+1)));
        ui.weighted(tools,ui.button(config.muted?"恢复断点":"忽略全部",ui.ink,()->{
            config.muted=!config.muted;
            if(link!=null) link.send(BREAK,config.policy());
            markers();inspector.pointsChanged();
        }));
        ui.weighted(tools,ui.button("异常断点",ui.ink,this::exceptions));
        ui.weighted(tools,ui.button("管理",ui.ink,this::batchRules));
        body.addView(tools,MATCH,ui.dp(44));
        if(!filter.isEmpty()) body.addView(ui.button("清除筛选 · "+filter,ui.blue,()->{
            filter="";inspector.pointsChanged();
        }));
        if(config.rules.isEmpty()) {
            TextView help=ui.label("点击行号设置断点，长按行号编辑条件与日志。",13,ui.muted);
            help.setPadding(ui.dp(14),0,0,0);
            body.addView(help,MATCH,ui.dp(44));
        }
        List<DebugRule> rules=new ArrayList<>(config.rules.values());
        rules.sort(Comparator.comparing((DebugRule r)->r.file).thenComparingInt(r->r.line));
        for(DebugRule r:rules) {
            if(!(r.key()+" "+r.condition+" "+r.log).contains(filter)) continue;
            boolean invalid=valid.containsKey(r.file) && (r.function?!hasFunction(r):!valid.get(r.file).get(r.line));
            String label=config.pending.containsKey(r.key())?"待定位":r.invalid?"求值失败":!r.enabled?"停用":invalid?"未绑定":
                    r.function?"函数":r.once?"临时":!r.pause?"日志":"●";
            LinearLayout row=ui.row();
            String caption=label+"  "+r.file+" · "+r.line+"\n到达 "+r.visits+"  命中 "+r.hits+"  "+r.condition;
            TextView item=ui.button(caption,invalid?ui.muted:ui.ink,()->showFile(r.file,r.line));
            item.setMaxLines(2);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(ui.dp(14),0,0,0);
            ui.weighted(row,item);
            row.addView(ui.button("设置",ui.blue,()->{
                if(!files.containsKey(r.file)) {notice("文件已移除，请移除此断点并在新文件中设置");return;}
                showFile(r.file,r.line);editRule(r.line);
            }));
            row.addView(ui.button("移除",ui.danger,()->{remove(r);changed();}));
            body.addView(row,MATCH,ui.dp(60));
            ui.rule(body);
        }
    }
    private void start(boolean fromFirst) {
        if(files==null || link!=null) return;
        sequence=0;
        selected=execution=null;
        exception=false;
        valid.clear();
        inspector.clear(true);
        Map<String,String> snapshot=new LinkedHashMap<>(files);
        if(selection) snapshot.put(entry,project.selection);
        config.functions.clear();
        Bundle breaks=config.start();
        markers();
        status("正在启动 · "+entry);
        link=new DebugLink(this,snapshot,entry,breaks,fromFirst,this::event);
        controls("starting");
        inspector.log("内置 GGLua · GG 模拟 · "+entry+(selection?"（选区）":"")+"\n");
        link.bind();
    }
    void action(Bundle cmd) {
        if(link!=null && mode.equals("paused") && sequence==cmd.getInt("seq")) link.send(ACTION,cmd);
    }
    private void resume(DebugVm.Step step) { resume(step,0); }
    private void resume(DebugVm.Step step,int cursor) {
        if(!"paused".equals(mode)) return;
        Bundle cmd=new Bundle();
        cmd.putString("op","resume");cmd.putString("step",step.name());cmd.putInt("seq",sequence);
        if(cursor>0) {cmd.putString("cursor",shown);cmd.putInt("line",cursor);}
        action(cmd);
        selected=execution=null;
        markers();
        inspector.clear(false);
        controls("running");
        status("运行中 · "+entry);
    }
    private void event(int type,Bundle b) {
        String text=b.getString("text","");
        switch(type) {
            case LOG -> inspector.log(text);
            case FUNCTIONS -> config.functions.put(text,b.getIntArray("functions"));
            case STATS -> {config.stats(b);markers();inspector.pointsChanged();}
            case RESULT -> inspector.result(b);
            case BOUND -> {
                if(b.containsKey("lines")) valid.put(text,BitSet.valueOf(b.getByteArray("lines")));
                if(text.equals(entry)) {
                    controls("running");
                    status("运行中 · "+entry);
                }
                markers();
                inspector.pointsChanged();
            }
            case HALT -> {
                if(!"单步完成".equals(text)) cancelAutomatic();
                if(text.contains("求值失败") || text.contains("数据断点"))
                    inspector.log(text+"\n");
                sequence=b.getInt("seq");
                controls("paused");
                inspector.halt(b,false);
                if(automatic>0) actions.postDelayed(advance,automatic);
                status(text+" · "+execution.file()+"  第 "+execution.line()+" 行");
            }
            case ERROR -> {exception=true;inspector.halt(b,true);}
            case VALUES -> inspector.page(b);
            case REQUEST -> interact(b);
            case NOTICE -> {inspector.notice();notice(text);}
            case DONE -> {
                cancelAutomatic();
                link=null;
                closePrompts();
                if(!exception && execution!=null) {
                    selected=execution=null;
                    markers();
                    inspector.clear(false);
                }
                controls("done");
                status(text+(exception?" · 现场只读":""));
                inspector.log("\n"+text+"\n");
            }
        }
    }
    private void interact(Bundle data) {
        cancelAutomatic();
        DebugLink owner=link;
        Consumer<Bundle> reply=b->{
            if (link!=owner) return;
            b.putInt("request",data.getInt("request"));
            owner.send(ANSWER,b);
            if(b.containsKey("fd") && !"r".equals(data.getString("mode")))
                inspector.log("已打开真实文件写入 · "+data.getString("text")+"\n");
            status("运行中 · "+entry);
        };
        if ("file".equals(data.getString("kind"))) folders.request(data,reply,this::stop);
        else {
            status("等待脚本输入");
            interaction=DebugPrompts.open(this,ui,data,reply);
        }
    }
    private void closePrompts() {
        if(interaction!=null) interaction.dismiss();
        interaction=null;
        folders.cancel();
    }
    void status(String msg) {
        state.setText(msg);
        state.setTextColor(exception?ui.danger:"paused".equals(mode)?0xff087752:ui.ink);
    }
    void notice(String msg) {Toast.makeText(this,msg,Toast.LENGTH_SHORT).show();}
    void stop() {
        cancelAutomatic();
        if(link==null) return;
        closePrompts();
        link.close();
        link=null;
        selected=execution=null;
        markers();
        inspector.clear(false);
        inspector.log("\n已停止\n");
        controls("done");
        status("已停止");
    }
    private void leave() {
        if(link==null) {project.release();finish();return;}
        new SheetBuilder(this).setTitle("停止调试并返回编辑？")
                .setMessage("未保存的源码会保留。已确认的文件写入不会撤销。")
                .setNegativeButton("继续调试",null).setPositiveButton("停止并返回",(d,i)->{stop();project.release();finish();}).show();
    }
    @Override protected void onDestroy() {
        if(project!=null) {
            cancelAutomatic();
            if (link!=null) link.close();
            closePrompts();
            folders.close();
            source.release();
            project.release();
        }
        super.onDestroy();
    }
}
