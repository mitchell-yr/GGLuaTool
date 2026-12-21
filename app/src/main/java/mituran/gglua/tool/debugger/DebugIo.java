package mituran.gglua.tool.debugger;

import java.io.*;
import java.util.*;
import java.util.function.Consumer;
import org.luaj.vm2.LuaString;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.IoLib;

/** No host paths. A remote open returns only the authorized stream for this one operation. */
final class DebugIo extends IoLib implements Closeable {
    interface Open {
        Closeable open(String path, String mode) throws IOException;
    }
    private final Open broker;
    private final Consumer<String> log;
    private final Set<Stream> streams = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<String, ByteArrayOutputStream> scratch = new HashMap<>();
    private int temp;
    private int total;
    DebugIo(Open broker, Consumer<String> log) {
        this.broker = broker;
        this.log = log;
    }
    static String[] path(String name) throws IOException {
        if (name == null || name.length()>512 || name.contains("\\") || name.chars().anyMatch(Character::isISOControl))
            throw new IOException("无效路径");
        String[] parts = name.split("/",-1);
        if (parts.length < 2 || parts.length > 16) throw new IOException("使用 tmp/文件名 或 已授权目录别名/文件名");
        for (String p : parts) if (p.isEmpty() || p.equals(".") || p.equals(".."))
            throw new IOException("不允许跨目录访问");
        return parts;
    }
    @Override protected File openFile(String name, boolean read, boolean append, boolean update, boolean binary) throws IOException {
        if (update) throw new IOException("调试环境仅支持 r、w、a 及其二进制模式");
        if (streams.size()>=64) throw new IOException("同时打开的文件过多");
        if (path(name)[0].equals("tmp")) {
            if (read) {
                if (!scratch.containsKey(name)) throw new IOException("临时文件不存在");
                return new Stream(new ByteArrayInputStream(scratch.get(name).toByteArray()),false);
            }
            if (scratch.size()>=256 && !scratch.containsKey(name)) throw new IOException("临时文件过多");
            ByteArrayOutputStream buf = scratch.computeIfAbsent(name, k -> new ByteArrayOutputStream());
            if (!append) buf.reset();
            return new Stream(buf,false);
        }
        Closeable file = broker.open(name,read ? "r" : append ? "a" : "w");
        return new Stream(file,false);
    }
    @Override public Varargs _io_open(String name, String mode) throws IOException {
        if (!mode.matches("[rwa]b?")) throw new IOException("无效模式，仅支持 r、w、a 及其二进制模式");
        return super._io_open(name,mode);
    }
    @Override protected File openProgram(String command,String mode) throws IOException {
        throw new IOException("调试环境禁止启动外部程序");
    }
    @Override protected File tmpFile() throws IOException {
        return openFile("tmp/" + (++temp),false,false,false,false);
    }
    @Override protected File wrapStdin() { return new Stream(new ByteArrayInputStream(new byte[0]), true); }
    @Override protected File wrapStdout() { return new Stream(null,true); }
    @Override protected File wrapStderr() { return wrapStdout(); }
    @Override public void close() {
        for (Stream f : new ArrayList<>(streams)) try { f.close(); } catch (IOException ignored) {}
        scratch.clear();
    }

    private final class Stream extends File {
        final Closeable file;
        final BufferedInputStream in;
        final boolean standard;
        boolean closed;
        Stream(Closeable file, boolean standard) {
            this.file = file;
            this.standard = standard;
            in = file instanceof InputStream input ? new BufferedInputStream(input) : null;
            streams.add(this);
        }
        @Override public void write(LuaString s) throws IOException {
            if (file == null) {log.accept(s.tojstring());return;}
            if (!(file instanceof OutputStream out)) throw new IOException("文件只读");
            if (s.m_length > 8388608-total) throw new IOException("单次调试写入超过 8 MiB");
            out.write(s.m_bytes,s.m_offset,s.m_length);
            total+=s.m_length;
        }
        @Override public void flush() throws IOException { if (file instanceof OutputStream out) out.flush(); }
        @Override public boolean isstdfile() { return standard; }
        @Override public void close() throws IOException {
            closed = true;
            streams.remove(this);
            if (file != null) file.close();
        }
        @Override public boolean isclosed() { return closed; }
        @Override public int seek(String option,int offset) throws IOException {throw new IOException("调试文件只支持顺序访问");}
        @Override public void setvbuf(String mode,int size) {}
        @Override public int remaining() throws IOException { return -1; }
        private BufferedInputStream input() throws IOException {
            if (in == null) throw new IOException("文件不可读");
            return in;
        }
        @Override public int peek() throws IOException {
            input().mark(1);
            int b = in.read();
            in.reset();
            return b;
        }
        @Override public int read() throws IOException {return input().read();}
        @Override public int read(byte[] data,int offset,int count) throws IOException {return input().read(data,offset,count);}
    }
}
