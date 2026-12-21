package mituran.gglua.tool.debugger;

import android.content.*;
import android.os.Bundle;
import org.json.*;
import java.util.*;

final class DebugSettings {
    static final int LIMIT=80;
    final Map<String,DebugRule> rules=new LinkedHashMap<>();
    final List<String> watches=new ArrayList<>();
    final Map<String,int[]> functions=new HashMap<>();
    final Map<String,String[]> pending=new HashMap<>();
    private final Map<String,DebugAnchor> anchors=new HashMap<>();
    private final SharedPreferences store;
    private Map<String,String> files;
    int policy;
    String include="", exclude="";
    boolean muted;
    DebugSettings(Context context,String project) {
        store=context.getSharedPreferences("debug-rules-"+project,Context.MODE_PRIVATE);
    }
    private DebugAnchor index(String file) {
        return anchors.computeIfAbsent(file,f->new DebugAnchor(files.get(f)));
    }
    void load(Map<String,String> snapshot) {
        files=snapshot;
        try {
            JSONArray items=new JSONArray(store.getString("rules","[]"));
            Map<String,DebugRule> original=new LinkedHashMap<>();
            Map<String,String[]> saved=new HashMap<>();
            Map<String,Integer> proposed=new HashMap<>(),counts=new HashMap<>();
            for(int i=0;i<items.length() && i<LIMIT;i++) {
                JSONArray row=items.getJSONArray(i);
                String[] data=new String[11],stamp=new String[4];
                for(int j=0;j<11;j++) data[j]=row.getString(j);
                for(int j=0;j<4;j++) stamp[j]=row.getString(11+j);
                DebugRule old=DebugRule.unpack(data);
                int line=files.containsKey(old.file)?index(old.file).resolve(old.line,stamp):0;
                original.put(old.key(),old);
                saved.put(old.key(),stamp);
                proposed.put(old.key(),line);
                counts.merge(old.file+":"+line,1,Integer::sum);
            }
            // A conflict cannot displace another rule, including a rule awaiting confirmation.
            for(DebugRule old:original.values()) {
                int line=proposed.get(old.key());
                if(line==0 || counts.get(old.file+":"+line)>1) pending.put(old.key(),saved.get(old.key()));
            }
            boolean conflict;
            do {
                conflict=false;
                for(DebugRule old:original.values()) {
                    if(!pending.containsKey(old.key()) && pending.containsKey(old.file+":"+proposed.get(old.key()))) {
                        pending.put(old.key(),saved.get(old.key()));
                        conflict=true;
                    }
                }
            } while(conflict);
            for(DebugRule old:original.values()) {
                if(pending.containsKey(old.key())) {
                    old.enabled=false;
                    rules.put(old.key(),old);
                } else {
                    String[] data=old.pack();
                    data[1]=""+proposed.get(old.key());
                    DebugRule moved=DebugRule.unpack(data);
                    rules.put(moved.key(),moved);
                }
            }
            JSONArray expressions=new JSONArray(store.getString("watch","[]"));
            for(int i=0;i<expressions.length() && i<16;i++) watches.add(expressions.getString(i));
        } catch(JSONException|RuntimeException bad) {
            rules.clear(); pending.clear(); watches.clear();
        }
    }
    void save() {
        JSONArray points=new JSONArray();
        for(DebugRule rule:rules.values()) {
            if(rule.once) continue;
            JSONArray row=new JSONArray();
            for(String item:rule.pack()) row.put(item);
            String[] stamp=pending.get(rule.key());
            if(stamp==null) stamp=index(rule.file).capture(rule.line);
            for(String item:stamp) row.put(item);
            points.put(row);
        }
        store.edit().putString("rules",points.toString()).putString("watch",new JSONArray(watches).toString()).apply();
    }
    Bundle policy() {
        Bundle b=new Bundle();
        b.putInt("policy",policy);
        b.putString("include",include);
        b.putString("exclude",exclude);
        b.putBoolean("muted",muted);
        return b;
    }
    Bundle start() {
        Bundle b=policy();
        b.putStringArrayList("watches",new ArrayList<>(watches));
        int count=0;
        for(DebugRule r:rules.values()) {
            r.visits=r.hits=r.last=0;
            r.invalid=false;
            if(r.enabled) b.putStringArray("r"+count++,r.pack());
        }
        b.putInt("count",count);
        return b;
    }
    void stats(Bundle b) {
        for(String key:b.keySet()) {
            DebugRule r=rules.get(key);
            if(r==null) continue;
            long[] data=b.getLongArray(key);
            r.visits=data[0]; r.hits=data[1]; r.last=data[2]; r.invalid=data[4]!=0;
            if(data[3]!=0 && r.once) rules.remove(key);
        }
    }
}
