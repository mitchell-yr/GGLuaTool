package mituran.gglua.tool;

import org.luaj.vm2.LuaString;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Prototype;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;
import java.util.Set;
import java.util.zip.Adler32;

import static org.luaj.vm2.Lua.*;

/** The public input is source compiled in-process. Never accept a caller-supplied binary chunk. */
final class VmImage {
    private static final int INSTRUCTION_LIMIT = 48_000;
    private static final int IMAGE_LIMIT = 512 * 1024;
    // Reference inventory only. The VM now reads real globals/library tables from its host
    // environment, so GG table additions and unknown fields follow normal Lua semantics.
    // This snapshot documents the GameGuardian 101.1 table used by the coverage tests.
    static final Set<String> GG_MEMBERS = Set.of(
            "addListItems", "alert", "allocatePage", "ANDROID_SDK_INT", "ASM_ARM",
            "ASM_ARM64", "ASM_THUMB", "BUILD", "bytes", "CACHE_DIR",
            "choice", "clearList", "clearResults", "copyMemory", "copyText",
            "disasm", "DUMP_SKIP_SYSTEM_LIBS", "dumpMemory", "editAll", "EXT_CACHE_DIR",
            "EXT_FILES_DIR", "EXT_STORAGE", "FILES_DIR", "FREEZE_IN_RANGE", "FREEZE_MAY_DECREASE",
            "FREEZE_MAY_INCREASE", "FREEZE_NORMAL", "getActiveTab", "getFile", "getLine",
            "getListItems", "getLocale", "getRanges", "getRangesList", "getResultCount",
            "getResults", "getResultsCount", "getSelectedElements", "getSelectedListItems", "getSelectedPackage",
            "getSelectedResults", "getSpeed", "getTargetInfo", "getTargetPackage", "getValues",
            "getValuesRange", "gotoAddress", "hideUiButton", "internal1", "internal2",
            "internal3", "isClickedUiButton", "isPackageInstalled", "isProcessPaused", "isVisible",
            "LOAD_APPEND", "LOAD_VALUES", "LOAD_VALUES_FREEZE", "loadList", "loadResults",
            "makeRequest", "multiChoice", "numberFromLocale", "numberToLocale", "PACKAGE",
            "POINTER_EXECUTABLE", "POINTER_EXECUTABLE_WRITABLE", "POINTER_NO", "POINTER_READ_ONLY", "POINTER_WRITABLE",
            "processKill", "processPause", "processResume", "processToggle", "prompt",
            "PROT_EXEC", "PROT_NONE", "PROT_READ", "PROT_WRITE", "refineAddress",
            "refineNumber", "REGION_ANONYMOUS", "REGION_ASHMEM", "REGION_BAD", "REGION_C_ALLOC",
            "REGION_C_BSS", "REGION_C_DATA", "REGION_C_HEAP", "REGION_CODE_APP", "REGION_CODE_SYS",
            "REGION_JAVA", "REGION_JAVA_HEAP", "REGION_OTHER", "REGION_PPSSPP", "REGION_STACK",
            "REGION_VIDEO", "removeListItems", "removeResults", "require", "SAVE_AS_TEXT",
            "saveList", "saveVariable", "searchAddress", "searchFuzzy", "searchNumber",
            "searchPointer", "setRanges", "setSpeed", "setValues", "setVisible",
            "showUiButton", "SIGN_EQUAL", "SIGN_FUZZY_EQUAL", "SIGN_FUZZY_GREATER", "SIGN_FUZZY_LESS",
            "SIGN_FUZZY_NOT_EQUAL", "SIGN_GREATER_OR_EQUAL", "SIGN_INEQUAL", "SIGN_LARGER", "SIGN_LESS_OR_EQUAL",
            "SIGN_NOT_EQUAL", "SIGN_SMALLER", "skipRestoreState", "sleep", "startFuzzy",
            "TAB_MEMORY_EDITOR", "TAB_SAVED_LIST", "TAB_SEARCH", "TAB_SETTINGS", "timeJump",
            "toast", "TYPE_AUTO", "TYPE_BYTE", "TYPE_DOUBLE", "TYPE_DWORD",
            "TYPE_FLOAT", "TYPE_QWORD", "TYPE_WORD", "TYPE_XOR", "unrandomizer",
            "VERSION", "VERSION_INT");
    // Each operation has its own argument count. Registers are zero-based, constants are -(index+1).
    // The Lua reader uses these IDs, never Lua's packed ABC/ABx words.
    private enum Op {
        COPY(1), CLEAR(2), BOOL(3), GET_CAPTURE(4), SET_CAPTURE(5), READ(6), WRITE(7),
        TABLE(8), METHOD(9), APPEND(10), BINARY(11), UNARY(12), JOIN(13), JUMP(14),
        COMPARE(15), TEST(16), CALL(17), TAIL(18), RETURN(19), RANGE(20), STEP(21),
        ITERATE(22), NEXT(23), FUNCTION(24), REST(25), GLOBAL(26), ASSIGN(27), FIELD(28), NOP(29);
        final int id;
        Op(int id) { this.id = id; }
    }

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private String unit;
    private int instructions;

    static byte[] encode(Map<String, Prototype> units) throws IOException {
        return new VmImage().build(units);
    }

    private byte[] build(Map<String, Prototype> units) throws IOException {
        for (var entry : units.entrySet()) {
            unit = entry.getKey();
            inspect(entry.getValue(), 0);
        }
        uint(1); // format version
        uint(units.size());
        for (var entry : units.entrySet()) {
            unit = entry.getKey();
            string(unit);
            function(entry.getValue());
            if (out.size() > IMAGE_LIMIT) throw error("中间表示超过 512 KiB");
        }
        return frame(out.toByteArray());
    }

    private IOException error(String message) {
        return new IOException((unit.isEmpty() ? "主脚本" : "模块 " + unit) + "，" + message);
    }

    private IOException error(Prototype p, int pc, String message) {
        return error("第 " + p.lineinfo[pc] + " 行，" + message);
    }

    private void inspect(Prototype p, int depth) throws IOException {
        if (depth > 48) throw error("函数嵌套超过 48 层");
        if ((instructions += p.code.length) > INSTRUCTION_LIMIT) throw error("指令总数超过 48000");
        for (var local : p.locvars) {
            if ("_ENV".equals(local.varname.tojstring())) throw error("不支持自定义 _ENV");
        }
        for (int i = 0; i < p.code.length; i++) {
            int word = p.code[i];
            if (GET_OPCODE(word) == OP_SETLIST && GETARG_C(word) == 0)
                throw error(p, i, "单次表构造过大，请分段初始化");
        }
        for (Prototype child : p.p) inspect(child, depth + 1);
    }

    private static boolean env(Prototype p, int index) {
        return "_ENV".equals(p.upvalues[index].name.tojstring());
    }

    private void function(Prototype p) throws IOException {
        uint(p.numparams);
        uint(p.upvalues.length);
        for (var capture : p.upvalues) signed(capture.instack ? capture.idx : -1 - capture.idx);
        uint(p.k.length);
        for (LuaValue k : p.k) {
            switch (k.type()) {
                case LuaValue.TNIL -> uint(0);
                case LuaValue.TBOOLEAN -> uint(k.toboolean() ? 2 : 1);
                case LuaValue.TNUMBER -> {
                    if (!Double.isFinite(k.todouble())) throw error("不支持非有限数字常量");
                    uint(3);
                    string(k.isint() ? Integer.toString(k.toint()) : Double.toString(k.todouble()));
                }
                case LuaValue.TSTRING -> {
                    uint(4);
                    LuaString s = (LuaString) k;
                    uint(s.m_length);
                    out.write(s.m_bytes, s.m_offset, s.m_length);
                }
                default -> throw error("不支持此常量类型");
            }
        }
        uint(p.p.length);
        for (Prototype child : p.p) function(child);
        uint(p.code.length);
        for (int pc = 0; pc < p.code.length; pc++) {
            int word = p.code[pc], op = GET_OPCODE(word);
            int a = GETARG_A(word), b = GETARG_B(word), c = GETARG_C(word);
            int target = pc + 2 + GETARG_sBx(word); // absolute, 1-based
            switch (op) {
                case OP_MOVE -> emit(Op.COPY, a, b);
                case OP_LOADK -> emit(Op.COPY, a, -1 - GETARG_Bx(word));
                case OP_LOADBOOL -> emit(Op.BOOL, a, b, c);
                case OP_LOADNIL -> emit(Op.CLEAR, a, a + b);
                case OP_GETUPVAL, OP_SETUPVAL -> {
                    if (env(p, b)) throw error(p, pc, "不支持直接读写 _ENV");
                    emit(op == OP_GETUPVAL ? Op.GET_CAPTURE : Op.SET_CAPTURE, a, b);
                }
                case OP_GETTABUP -> {
                    if (!env(p, b)) emit(Op.READ, a, -1 - b, ref(c));
                    else emit(Op.GLOBAL, a, ref(c));
                }
                case OP_SETTABUP -> {
                    if (env(p, a)) emit(Op.ASSIGN, ref(b), ref(c));
                    else emit(Op.WRITE, -1 - a, ref(b), ref(c));
                }
                case OP_GETTABLE -> emit(Op.READ, a, b, ref(c));
                case OP_SETTABLE -> emit(Op.WRITE, a, ref(b), ref(c));
                case OP_NEWTABLE -> emit(Op.TABLE, a);
                case OP_SELF -> emit(Op.METHOD, a, b, ref(c));
                case OP_SETLIST -> emit(Op.APPEND, a, b, (c - 1) * LFIELDS_PER_FLUSH);
                case OP_ADD, OP_SUB, OP_MUL, OP_DIV, OP_MOD, OP_POW, OP_IDIV, OP_BAND, OP_BOR,
                        OP_BXOR, OP_SHL, OP_SHR -> emit(Op.BINARY, a, ref(b), ref(c), binary(op));
                case OP_UNM, OP_NOT, OP_LEN, OP_BNOT ->
                        emit(Op.UNARY, a, b, op == OP_UNM ? 1 : op == OP_NOT ? 2 : op == OP_LEN ? 3 : 4);
                case OP_CONCAT -> emit(Op.JOIN, a, b, c);
                case OP_JMP -> emit(Op.JUMP, target, a - 1);
                case OP_EQ, OP_LT, OP_LE -> emit(Op.COMPARE, ref(b), ref(c), a, op - OP_EQ);
                case OP_TEST -> emit(Op.TEST, a, c, -1);
                case OP_TESTSET -> emit(Op.TEST, b, c, a);
                case OP_CALL -> emit(Op.CALL, a, b - 1, c - 1);
                case OP_TAILCALL -> emit(Op.TAIL, a, b - 1);
                case OP_RETURN -> emit(Op.RETURN, a, b - 1);
                case OP_FORPREP -> emit(Op.RANGE, a, target);
                case OP_FORLOOP -> emit(Op.STEP, a, target);
                case OP_TFORCALL -> emit(Op.ITERATE, a, c);
                case OP_TFORLOOP -> emit(Op.NEXT, a, target);
                case OP_CLOSURE -> emit(Op.FUNCTION, a, GETARG_Bx(word) + 1);
                case OP_VARARG -> emit(Op.REST, a, b - 1);
                default -> throw error(p, pc, "暂不支持指令 " + op);
            }
        }
    }

    private static int binary(int op) {
        return switch (op) {
            case OP_ADD -> 1; case OP_SUB -> 2; case OP_MUL -> 3; case OP_DIV -> 4;
            case OP_MOD -> 5; case OP_POW -> 6; case OP_IDIV -> 7; case OP_BAND -> 8;
            case OP_BOR -> 9; case OP_BXOR -> 10; case OP_SHL -> 11; case OP_SHR -> 12;
            default -> throw new IllegalArgumentException();
        };
    }

    private static int ref(int rk) { return ISK(rk) ? -1 - INDEXK(rk) : rk; }

    private void emit(Op op, int... args) {
        uint(op.id * 8 + args.length);
        for (int arg : args) signed(arg);
    }

    private void string(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        uint(bytes.length);
        out.write(bytes, 0, bytes.length);
    }

    private void signed(int value) { uint((value << 1) ^ (value >> 31)); }

    private void uint(int value) {
        while (value >= 128) {
            out.write(value | 128);
            value >>>= 7;
        }
        out.write(value);
    }

    // Both halves travel together. This is randomized encoding, not secret-key encryption.
    // Adler-32 catches transport damage before any business operation can run.
    private static byte[] frame(byte[] plain) {
        Adler32 checksum = new Adler32();
        checksum.update(plain);
        byte[] bytes = new byte[4 + plain.length * 2];
        new SecureRandom().nextBytes(bytes);
        for (int i = 0; i < 4; i++) bytes[i] = (byte) (checksum.getValue() >>> (8 * i));
        for (int i = 0; i < plain.length; i++) bytes[5 + i * 2] = (byte) (bytes[4 + i * 2] ^ plain[i]);
        return bytes;
    }
}
