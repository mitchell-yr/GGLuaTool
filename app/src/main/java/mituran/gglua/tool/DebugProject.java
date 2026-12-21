package mituran.gglua.tool;

import android.content.Intent;
import android.widget.Toast;
import io.github.rosemoe.sora.widget.CodeEditor;
import mituran.gglua.tool.debugger.DebugActivity;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Capture editor buffers on the UI thread. Only disk reads happen on the loader thread. */
public final class DebugProject {
    private static final Set<CodeEditorLua> editors = Collections.newSetFromMap(new WeakHashMap<>());
    private static DebugProject pending;
    private static boolean active;
    private final File root;
    public final String file;
    public final String selection;
    public final String id;
    private final Map<String,String> buffers = new LinkedHashMap<>();

    static void register(CodeEditorLua editor) {
        editors.add(editor);
        editor.findViewById(R.id.editor_debug).setOnClickListener(v -> {
            if (active || editors.stream().anyMatch(CodeEditorLua::isExecuting)) {
                Toast.makeText(editor,"请先停止当前运行",Toast.LENGTH_SHORT).show();
                return;
            }
            pending = new DebugProject(editor);
            active = true;
            editor.startActivity(new Intent(editor,DebugActivity.class));
        });
    }
    static boolean active() { return active; }
    static void unregister(CodeEditorLua activity) { editors.remove(activity); }
    public static DebugProject take() {
        DebugProject result=pending;
        pending=null;
        return result;
    }
    private boolean released;
    public void release() {
        if (!released) { released=true; active=false; }
    }

    private static String name(CodeEditorLua editor) {
        return editor.getIntent().getStringExtra("module")==null ? "code.lua" : "modules/"+editor.scriptName();
    }
    private DebugProject(CodeEditorLua editor) {
        root=editor.projectDir();
        id=java.util.UUID.nameUUIDFromBytes(root.getAbsolutePath().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        for (CodeEditorLua open : editors) {
            if (!open.isFinishing() && !open.isDestroyed() && root.equals(open.projectDir())) {
                CodeEditor view = open.findViewById(R.id.editor);
                buffers.put(name(open),view.getText().toString());
            }
        }
        file=name(editor);
        CodeEditor view=editor.findViewById(R.id.editor);
        String source=view.getText().toString();
        buffers.put(file,source);
        var cursor=view.getCursor();
        if (cursor.isSelected()) {
            StringBuilder part=new StringBuilder();
            for (int i=0;i<cursor.getLeftLine();i++) part.append('\n');
            for (int i=0;i<cursor.getLeftColumn();i++) part.append(' ');
            selection=part.append(source,cursor.getLeft(),cursor.getRight()).toString();
        } else selection=null;
    }
    public Map<String,String> snapshot() throws IOException {
        Map<String,String> files=new LinkedHashMap<>();
        files.put("code.lua",buffers.containsKey("code.lua") ? buffers.get("code.lua") :
                LuaDocument.read(new File(root,"code.lua")));
        long size=files.get("code.lua").length();
        for (String module : LuaModules.list(root)) {
            String path="modules/"+module+".lua";
            String s=buffers.containsKey(path) ? buffers.get(path) : LuaModules.load(root,module);
            files.put(path,s);
            size+=s.length();
            if (files.size()>1024 || size>32*1024*1024) throw new IOException("调试快照超过上限");
        }
        files.putAll(buffers);
        return files;
    }
}
