package mituran.gglua.tool.debugger;

import org.luaj.vm2.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** VM-side handles. No Lua values cross the process boundary or survive resume. */
public final class DebugValues {
    public record Row(String group, String name, String type, String text, String old,
                      int handle, boolean table, boolean editable) {}
    public record Page(List<Row> rows, boolean more, boolean addable) {}
    private record Field(int table, LuaValue key) {}
    private record Display(String type, String text) {}
    private record Slot(Object key, Supplier<LuaValue> read, Consumer<LuaValue> write) {}
    static final class History {
        private final Map<Object,Display> last = new HashMap<>();
        private final Map<LuaTable,Integer> ids = new WeakHashMap<>();
        private int next;
        void clear() { last.clear(); ids.clear(); }
    }
    public static final int PAGE = 100;
    private final Globals globals;
    private final List<DebugVm.Frame> stack;
    private final Set<LuaValue> protectedTables;
    private final Set<String> systemNames;
    private final History previous;
    private final Map<Object,Display> displayed = new HashMap<>();
    private final Map<Object,Integer> handles = new HashMap<>();
    private final List<Slot> slots = new ArrayList<>();
    private final Deque<Runnable> undo = new ArrayDeque<>();
    private boolean live = true;

    DebugValues(Globals g, List<DebugVm.Frame> stack, Set<LuaValue> tables,
                Set<String> names, History previous) {
        globals = g;
        this.stack = stack;
        protectedTables = tables;
        systemNames = names;
        this.previous = previous;
    }

    private void valid() {
        if (!live) throw new IllegalStateException("暂停已结束");
    }
    private Slot slot(int handle) {
        valid();
        if (handle <= 0 || handle > slots.size()) throw new IllegalArgumentException("变量引用已失效");
        return slots.get(handle - 1);
    }
    private int objectId(LuaValue obj) {
        return previous.ids.computeIfAbsent(obj.checktable(), k -> ++previous.next);
    }
    private static String shortText(String text, int limit) {
        return text.length() > limit ? text.substring(0, limit) + "…" : text;
    }
    static String kind(LuaValue v) {
        if (v instanceof LuaInteger64 || v instanceof LuaInteger) return "整数";
        if (v instanceof LuaNumber) return "浮点";
        if (v instanceof LuaString) return "字符串";
        if (v.isboolean()) return "布尔";
        return v.typename();
    }
    static String describe(LuaValue v) {
        if (v instanceof LuaDouble) return Double.toString(v.todouble());
        if (v instanceof LuaThread thread) return "协程 · " + thread.getStatus();
        if (v instanceof LuaString s && s.m_length > 512) return s.substring(0, 512).tojstring() + "…";
        if (v.isnil() || v.isboolean() || v instanceof LuaNumber || v instanceof LuaString)
            return v.tojstring();
        if (v instanceof LuaClosure c) return c.p.shortsource() + "  L" + c.p.linedefined;
        return v.typename();
    }

    private Row row(String group, String name, Object key, Supplier<LuaValue> read, Consumer<LuaValue> write) {
        LuaValue value = read.get();
        boolean table = value.istable();
        boolean scalar = value.isnil() || value.isboolean() || value instanceof LuaNumber || value instanceof LuaString;
        String text = table ? "#" + objectId(value) : describe(value);
        Display now = new Display(kind(value),text);
        Display old = previous.last.get(key);
        String before = old == null || !scalar || now.equals(old) ? "" :
                old.type.equals("字符串") ? "\"" + old.text + "\"" : old.text;
        displayed.put(key, now);
        boolean writable = write != null && scalar && (!(value instanceof LuaString s) ||
                (s.m_length <= 512 && LuaValue.valueOf(text).raweq(s)));
        if (slots.size() >= 8192 && !handles.containsKey(key)) throw new IllegalArgumentException("本次暂停查看的变量过多");
        Integer id = handles.get(key);
        Slot ref = new Slot(key, read, writable ? write : null);
        if (id == null) {
            slots.add(ref);
            id = slots.size();
            handles.put(key, id);
        } else slots.set(id - 1, ref);
        return new Row(group, shortText(name, 100), kind(value), text, before,
                id, table, writable);
    }

    private void locals(int frame, List<Row> rows) {
        DebugVm.Frame f = stack.get(frame);
        Prototype p = f.closure.p;
        String prefix = f.id + "/";
        if (p.locvars != null) {
            int index = 0;
            for (int n = 0; n < p.locvars.length; n++) {
                LocVars local = p.locvars[n];
                if (local == null || local.startpc > f.pc) break;
                if (f.pc >= local.endpc) continue;
                int i = index++;
                if (i >= f.slots.length || f.slots[i] == null || local.varname == null) continue;
                String name = local.varname.tojstring();
                if (name.startsWith("(")) continue;
                rows.add(row(i < p.numparams ? "参数" : "局部", name, prefix + "L" + n,
                        () -> f.slots[i], v -> f.slots[i] = v));
            }
        }
        for (int n = 0; n < f.closure.upValues.length; n++) {
            UpValue up = f.closure.upValues[n];
            if (up == null || p.upvalues[n].name == null) continue;
            String name = p.upvalues[n].name.tojstring();
            if (!"_ENV".equals(name)) rows.add(row("闭包", name, prefix + "U" + n, up::getValue, up::setValue));
        }
        for (int n = 1; n <= Math.min(100, f.extra.narg()); n++) {
            int i = n;
            rows.add(row("变参", "...[" + n + "]", prefix + "V" + n, () -> f.extra.arg(i), null));
        }
    }
    private static String field(LuaValue k) {
        if (k instanceof LuaString) {
            String name = describe(k);
            return name.matches("[a-zA-Z_][a-zA-Z_0-9]*") ? name : "[\"" + name + "\"]";
        }
        return "[" + describe(k) + "]";
    }
    public Page page(int frame, int parent, int offset) {
        valid();
        if (offset < 0 || offset > 100000 || frame < 0 || frame >= stack.size())
            throw new IllegalArgumentException("查看位置无效");
        List<Row> rows = new ArrayList<>();
        LuaTable table;
        if (parent == 0) {
            locals(frame, rows);
            table = globals;
        } else table = slot(parent).read.get().checktable();
        boolean writable = !protectedTables.contains(table);
        int index = rows.size();
        int skip = Math.min(offset, index);
        LuaValue cursor = LuaValue.NIL;
        while (index <= offset + PAGE) {
            LuaValue k = table.next(cursor).arg1();
            if (k.isnil()) break;
            cursor = k;
            if (table == globals && k instanceof LuaString && systemNames.contains(describe(k))) continue;
            if (index++ < offset) continue;
            String name = field(k);
            Field key = new Field(objectId(table),k);
            rows.add(row(table == globals ? "全局" : "字段", name, key,
                    () -> table.rawget(k), writable || table == globals ? v -> table.rawset(k, v) : null));
        }
        return new Page(new ArrayList<>(rows.subList(skip, Math.min(rows.size(), skip + PAGE))),
                index > offset + PAGE, parent != 0 && writable);
    }

    List<Row> readOnly(int frame) {
        List<Row> result = new ArrayList<>();
        for (Row row : page(frame, 0, 0).rows) {
            result.add(new Row(row.group, row.name, row.type, row.text, "", 0, false, false));
            if (result.size() == 30) break;
        }
        return result;
    }

    static LuaValue parse(String type, String value) {
        switch (type) {
            case "字符串": return LuaValue.valueOf(value);
            case "布尔":
                if ("true".equals(value)) return LuaValue.TRUE;
                if ("false".equals(value)) return LuaValue.FALSE;
                throw new IllegalArgumentException("布尔值只能是 true 或 false");
            case "整数":
                String number = value.trim();
                if (number.length() <= 24 && number.matches("[+-]?(0[xX][a-fA-F0-9]+|[0-9]+)")) {
                    LuaNumber integer = LuaInteger64.parseLiteral(number);
                    if (integer != null) return integer;
                }
                throw new IllegalArgumentException("请输入有效的 64 位整数或十六进制位模式");
            case "浮点":
                try {
                    double d = Double.parseDouble(value.trim());
                    if (Double.isFinite(d)) return LuaValue.valueOf(d);
                } catch (NumberFormatException ignored) {}
                throw new IllegalArgumentException("请输入有限数值");
            case "nil": return LuaValue.NIL;
            default: throw new IllegalArgumentException("不支持的类型");
        }
    }
    public void set(int handle, String type, String text) {
        Slot s = slot(handle);
        if (s.write == null) throw new IllegalArgumentException("该值只读");
        LuaValue value = parse(type, text);
        LuaValue old = s.read.get();
        if (undo.size() >= 100) throw new IllegalArgumentException("单次暂停最多修改 100 次");
        previous.last.put(s.key, new Display(kind(old),describe(old)));
        s.write.accept(value);
        undo.push(() -> s.write.accept(old));
    }
    public void add(int parent, boolean numeric, String key, String type, String text) {
        LuaTable table = slot(parent).read.get().checktable();
        if (protectedTables.contains(table)) throw new IllegalArgumentException("系统表只读");
        LuaValue k = parse(numeric ? "整数" : "字符串", key);
        if (!table.rawget(k).isnil()) throw new IllegalArgumentException("字段已存在");
        LuaValue value = parse(type, text);
        if (value.isnil()) throw new IllegalArgumentException("新增字段不能是 nil");
        if (undo.size() >= 100) throw new IllegalArgumentException("单次暂停最多修改 100 次");
        table.rawset(k, value);
        undo.push(() -> table.rawset(k, LuaValue.NIL));
    }
    public void undo() {
        valid();
        if (undo.isEmpty()) throw new IllegalArgumentException("暂无可撤销的修改");
        undo.pop().run();
    }
    public boolean canUndo() { return !undo.isEmpty(); }
    void release() {
        live = false;
        previous.last.clear();
        previous.last.putAll(displayed);
        slots.clear();
        handles.clear();
        stack.clear();
        undo.clear();
    }
}
