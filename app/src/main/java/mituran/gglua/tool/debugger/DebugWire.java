package mituran.gglua.tool.debugger;

import android.os.Bundle;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** One Messenger pair per execution. Send code through a pipe, never a Binder-sized String. */
final class DebugWire {
    static final int START=1, STOP=2, BREAK=3, PAUSE=4, ACTION=5, ANSWER=6;
    static final int LOG=10, BOUND=11, HALT=12, VALUES=13, ERROR=14, DONE=15, REQUEST=16, NOTICE=17, RESULT=18, STATS=19, FUNCTIONS=20;
    static final int MAX_BYTES = 32 * 1024 * 1024;
    private DebugWire() {}

    static Bundle text(String text) {
        Bundle data = new Bundle();
        data.putString("text", text);
        return data;
    }
    static void sendSources(OutputStream raw, Map<String,String> files) throws IOException {
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(raw))) {
            out.writeInt(files.size());
            for (Map.Entry<String,String> e : files.entrySet()) {
                byte[] bytes = e.getValue().getBytes(StandardCharsets.UTF_8);
                out.writeUTF(e.getKey());
                out.writeInt(bytes.length);
                out.write(bytes);
            }
        }
    }
    static Map<String,String> readSources(InputStream raw) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(raw))) {
            int count = in.readInt(), left = MAX_BYTES;
            if (count < 1 || count > 1024) throw new IOException("调试项目需包含 1–1024 个文件");
            Map<String,String> files = new LinkedHashMap<>();
            for (int i=0; i<count; i++) {
                String name = in.readUTF();
                int size = in.readInt();
                if (size < 0 || size > left) throw new IOException("调试快照上限为 32 MiB");
                byte[] bytes = new byte[size];
                in.readFully(bytes);
                files.put(name,new String(bytes,StandardCharsets.UTF_8));
                left -= size;
            }
            return files;
        }
    }

    static void locations(Bundle data, List<DebugVm.Location> frames) {
        ArrayList<Bundle> parts = new ArrayList<>();
        for (DebugVm.Location f : frames) {
            Bundle b = new Bundle();
            b.putString("file",f.file());
            b.putString("name",f.name());
            b.putInt("line",f.line());
            parts.add(b);
        }
        data.putParcelableArrayList("frames",parts);
    }
    static List<DebugVm.Location> locations(Bundle data) {
        ArrayList<Bundle> parts = data.getParcelableArrayList("frames");
        List<DebugVm.Location> frames = new ArrayList<>();
        for (Bundle b : parts) frames.add(new DebugVm.Location(b.getString("file"),b.getInt("line"),b.getString("name")));
        return frames;
    }
    static void rows(Bundle data, List<DebugValues.Row> rows) {
        ArrayList<Bundle> parts = new ArrayList<>();
        for (DebugValues.Row r : rows) {
            Bundle b = text(r.text());
            b.putString("group", r.group());
            b.putString("name", r.name());
            b.putString("type", r.type());
            b.putString("old", r.old());
            b.putInt("id", r.handle());
            b.putBoolean("table", r.table());
            b.putBoolean("edit", r.editable());
            parts.add(b);
        }
        data.putParcelableArrayList("rows",parts);
    }
    static List<DebugValues.Row> rows(Bundle data) {
        ArrayList<Bundle> parts = data.getParcelableArrayList("rows");
        List<DebugValues.Row> rows = new ArrayList<>();
        for (Bundle b : parts) rows.add(new DebugValues.Row(b.getString("group"),b.getString("name"),
                b.getString("type"),b.getString("text"),b.getString("old"),b.getInt("id"),
                b.getBoolean("table"),b.getBoolean("edit")));
        return rows;
    }
}
