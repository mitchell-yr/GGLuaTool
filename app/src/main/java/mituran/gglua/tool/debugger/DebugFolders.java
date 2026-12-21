package mituran.gglua.tool.debugger;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.*;
import mituran.gglua.tool.SheetBuilder;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

import static mituran.gglua.tool.debugger.DebugWire.*;

final class DebugFolders {
    private final AppCompatActivity activity;
    private final SharedPreferences rules;
    private final ActivityResultLauncher<Uri> picker;
    private final ContentResolver resolver;
    private final ExecutorService storage = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Consumer<String> status;
    private volatile int generation;
    private AlertDialog prompt;
    private record Grant(String alias, Uri root, int mode) {
        String label() { return alias + "/   ·   " + new String[]{"只读","写前确认","允许写入"}[mode]; }
    }
    DebugFolders(AppCompatActivity activity, String project, Consumer<String> status) {
        this.activity=activity;
        this.status=status;
        resolver=activity.getContentResolver();
        rules=activity.getSharedPreferences("debug-dirs-"+project,Context.MODE_PRIVATE);
        picker=activity.registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri==null) return;
            try {
                try { resolver.takePersistableUriPermission(uri,3); }
                catch (SecurityException readOnly) { resolver.takePersistableUriPermission(uri,1); }
                String alias=null;
                for (Grant grant : all()) if (grant.root.equals(uri)) alias=grant.alias;
                if (alias==null) {
                    int next=rules.getInt("counter",0)+1;
                    alias="dir"+next;
                    rules.edit().putInt("counter",next).putString(alias,uri.toString()).apply();
                }
                edit(get(alias));
            } catch (RuntimeException denied) { toast("无法保留该目录授权，请重新选择"); }
        });
    }
    private void toast(String s) { Toast.makeText(activity,s,Toast.LENGTH_LONG).show(); }
    private Grant get(String alias) {
        if (!alias.matches("dir[0-9]+")) return null;
        String uri=rules.getString(alias,null);
        return uri==null ? null : new Grant(alias,Uri.parse(uri),rules.getInt(alias+".mode",0));
    }
    private List<Grant> all() {
        List<Grant> grants=new ArrayList<>();
        for (String key:rules.getAll().keySet()) {
            Grant grant=get(key);
            if (grant!=null) grants.add(grant);
        }
        grants.sort(Comparator.comparing(Grant::alias));
        return grants;
    }
    void show() {
        List<Grant> list=all();
        String[] labels=new String[list.size()+1];
        for (int i=0;i<list.size();i++) {
            Grant g=list.get(i);
            labels[i]=g.label()+(permitted(g,g.mode!=0) ? "" : " · 授权失效")+"\n"+DocumentsContract.getTreeDocumentId(g.root);
        }
        labels[list.size()]="+  选择要开放的目录";
        new SheetBuilder(activity).setTitle("文件访问 · 默认仅临时目录 tmp/")
                .setItems(labels,(d,i)->{
                    if (i==list.size()) picker.launch(null);
                    else edit(list.get(i));
                }).setNegativeButton("完成",null).show();
    }
    private void edit(Grant g) {
        String path=DocumentsContract.getTreeDocumentId(g.root);
        new SheetBuilder(activity).setTitle(g.alias+"/  ·  "+path)
                .setItems(new String[]{"只读","允许写入，每次打开前确认","允许真实写入，不再询问","移除本项目授权"},(d,i)->{
                    if (i==3) {
                        rules.edit().remove(g.alias).remove(g.alias+".mode").apply();
                        show();
                    } else if (i==2) {
                        new SheetBuilder(activity).setTitle("允许直接修改文件？")
                                .setMessage("脚本可以覆盖 "+path+" 内的文件。停止调试不会还原这些修改。")
                                .setNegativeButton("取消",null).setPositiveButton("允许写入",(dialog,which)->save(g,i)).show();
                    } else save(g,i);
                }).setNegativeButton("返回",(d,i)->show()).show();
    }
    private boolean permitted(Grant grant, boolean write) {
        for (UriPermission permission:resolver.getPersistedUriPermissions()) {
            if (grant.root.equals(permission.getUri()) && permission.isReadPermission()
                    && (!write || permission.isWritePermission())) return true;
        }
        return false;
    }
    private void save(Grant g,int mode) {
        if (!permitted(g,mode!=0)) {
            toast("系统未授予相应权限，请重新选择目录");
            show();
            return;
        }
        rules.edit().putInt(g.alias+".mode",mode).apply();
        toast("脚本访问示例  io.open(\""+g.alias+"/sample.txt\", \"r\")");
        show();
    }

    void request(Bundle request, Consumer<Bundle> reply, Runnable stop) {
        int token=++generation;
        String path=request.getString("text"), mode=request.getString("mode");
        boolean write=!"r".equals(mode);
        try {
            String[] parts=DebugIo.path(path);
            Grant grant=get(parts[0]);
            if (grant==null || write && grant.mode==0 || !mode.matches("[rwa]"))
                throw new IOException("未开放此目录或目录只读");
            if (!permitted(grant,write)) throw new IOException("目录授权失效，请重新选择");
            Runnable allow=()->{
                if (token!=generation) return;
                status.accept("正在访问文件");
                storage.execute(()->access(token,grant,parts,mode,reply));
            };
            if (write && grant.mode==1) {
                status.accept("等待写入确认");
                String target=DocumentsContract.getTreeDocumentId(grant.root)+"/"+path.substring(path.indexOf('/')+1);
                String action=mode.equals("w") ? "创建或覆盖文件，已有内容将被替换" : "创建文件或追加内容";
                prompt=new SheetBuilder(activity).setTitle("允许脚本写入文件？")
                        .setMessage(request.getString("location")+"\n"+action+"\n\n"+target)
                        .setNegativeButton("拒绝",(d,i)->reply.accept(denied("用户拒绝写入")))
                        .setOnCancelListener(d->reply.accept(denied("用户取消写入")))
                        .setPositiveButton("允许本次",(d,i)->allow.run())
                        .setNeutralButton("停止调试",(d,i)->stop.run()).show();
            } else allow.run();
        } catch (IOException e) { reply.accept(denied(e.getMessage())); }
    }
    private static Bundle denied(String error) {
        Bundle b=new Bundle();
        b.putString("error",error);
        return b;
    }
    private void access(int token, Grant grant, String[] parts, String mode, Consumer<Bundle> reply) {
        Bundle answer=new Bundle();
        try {
            Uri dir=DocumentsContract.buildDocumentUriUsingTree(grant.root,DocumentsContract.getTreeDocumentId(grant.root));
            for (int i=1;i<parts.length;i++) {
                boolean last=i==parts.length-1;
                Uri child=child(grant.root,dir,parts[i],last);
                if (token!=generation) return;
                if (!grant.equals(get(grant.alias))) throw new IOException("目录授权已撤销");
                if (child==null && last && !"r".equals(mode)) {
                    child=DocumentsContract.createDocument(resolver,dir,"application/octet-stream",parts[i]);
                }
                if (child==null) throw new IOException("文件或目录不存在");
                dir=child;
            }
            if (token!=generation) return;
            if (!grant.equals(get(grant.alias)) || !permitted(grant,!"r".equals(mode)))
                throw new IOException("目录授权已撤销");
            String how=mode.equals("a") ? "wa" : mode.equals("w") ? "wt" : "r";
            ParcelFileDescriptor descriptor=resolver.openFileDescriptor(dir,how);
            if (descriptor==null) throw new IOException("文件提供方不可用");
            answer.putParcelable("fd",descriptor);
        } catch (Exception e) { answer.putString("error","文件不存在、权限失效或不支持此操作"); }
        main.post(()->{
            try (ParcelFileDescriptor fd=answer.getParcelable("fd")) {
                if (token==generation) reply.accept(answer);
            } catch (IOException ignored) {}
        });
    }
    private Uri child(Uri tree, Uri dir,String name,boolean last) throws IOException {
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getDocumentId(dir));
        String[] fields={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE};
        Uri result=null;
        try (Cursor c=resolver.query(children,fields,null,null,null)) {
            if (c==null) throw new IOException("无法读取目录");
            while (c.moveToNext()) {
                if (!name.equals(c.getString(1))) continue;
                if (result!=null || last==Document.MIME_TYPE_DIR.equals(c.getString(2)))
                    throw new IOException("无效或重名的文件");
                result=DocumentsContract.buildDocumentUriUsingTree(tree,c.getString(0));
            }
        }
        return result;
    }
    void cancel() {
        generation++;
        if (prompt!=null) prompt.dismiss();
        prompt=null;
    }
    void close() {cancel();storage.shutdownNow();}
}
