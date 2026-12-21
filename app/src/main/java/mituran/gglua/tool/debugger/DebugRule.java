package mituran.gglua.tool.debugger;

import java.util.regex.*;
import org.luaj.vm2.*;

/** Configuration is replaced atomically. Counters belong to one run and one rule. */
final class DebugRule {
    enum Count { ALWAYS, EXACT, FROM, EVERY }
    final String file;
    final int line;
    boolean enabled=true, once, pause=true, function;
    int nth=1, ordinal;
    Count count=Count.ALWAYS;
    String condition="", log="";
    long visits, hits, last;
    boolean removed, invalid;

    DebugRule(String file,int line) {
        this.file=file;
        this.line=line;
    }
    String[] pack() {
        return new String[]{file,""+line,""+enabled,""+once,""+pause,""+function,""+nth,
                ""+ordinal,count.name(),condition,log};
    }
    static DebugRule unpack(String[] data) {
        DebugRule r=new DebugRule(data[0],Integer.parseInt(data[1]));
        r.enabled=Boolean.parseBoolean(data[2]);
        r.once=Boolean.parseBoolean(data[3]);
        r.pause=Boolean.parseBoolean(data[4]);
        r.function=Boolean.parseBoolean(data[5]);
        r.nth=Integer.parseInt(data[6]);
        r.ordinal=Integer.parseInt(data[7]);
        r.count=Count.valueOf(data[8]);
        r.condition=data[9];
        r.log=data[10];
        r.validate();
        return r;
    }
    String key() { return file+":"+line; }
    void validate() {
        if(nth<1 || line<1 || ordinal<0) throw new IllegalArgumentException("行号和次数必须为正整数");
        if(condition.length()>512 || log.length()>512) throw new IllegalArgumentException("条件和模板各限 512 字符");
        if(!pause && log.isEmpty()) throw new IllegalArgumentException("请填写日志或开启暂停");
    }
    private static final Pattern HOLE=Pattern.compile("\\{([^{}]+)\\}");
    private String format(Globals g,DebugVm.Frame frame) {
        Matcher match=HOLE.matcher(log);
        StringBuilder text=new StringBuilder();
        int start=0,n=0;
        while(match.find()) {
            if(++n>16) throw new IllegalArgumentException("日志插值最多 16 项");
            text.append(log,start,match.start());
            text.append(DebugValues.describe(DebugExpression.evaluate(g,frame,match.group(1))));
            start=match.end();
        }
        return text.append(log.substring(start)).toString();
    }
    String arrive(Globals g,DebugVm.Frame frame,DebugVm.Host host) {
        if(!enabled || removed || invalid) return null;
        visits++;
        if(count==Count.EXACT && visits!=nth || count==Count.FROM && visits<nth ||
                count==Count.EVERY && visits%nth!=0) return null;
        try {
            if(!condition.isEmpty() && !DebugExpression.evaluate(g,frame,condition).toboolean()) return null;
            String message=log.isEmpty()?null:format(g,frame);
            hits++;
            last=System.currentTimeMillis();
            if(message!=null) host.log("["+key()+"] "+message+"\n");
            removed=once;
            return pause ? (function?"函数断点":"命中断点") : null;
        } catch(RuntimeException error) {
            invalid=true;
            return "断点求值失败 · "+error.getMessage();
        }
    }
}
