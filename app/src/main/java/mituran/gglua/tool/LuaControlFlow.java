package mituran.gglua.tool;

import org.luaj.vm2.LocVars;
import org.luaj.vm2.Prototype;

import java.util.Arrays;
import java.util.Random;

import static org.luaj.vm2.Lua.*;

import mituran.gglua.tool.LuaEncryptionModule.BytecodeResult;

/** 只处理本次导出新编译的原型。编辑、运行和调试使用的原型不经过此阶段。 */
final class LuaControlFlow {
    private static final int STRAIGHT_LINE_LIMIT = 12;
    private int functions, changed, tooLarge, moved, added;

    static BytecodeResult rewriteForExport(Prototype root) {
        LuaControlFlow pass = new LuaControlFlow();
        pass.visit(root);
        String detail = "重排 " + pass.changed + "/" + pass.functions + " 个函数（含主块），移动 "
                + pass.moved + " 个代码块，新增 " + pass.added + " 条跳转";
        int small = pass.functions - pass.changed - pass.tooLarge;
        if (small > 0) detail += "，无可重排块 " + small + " 个";
        if (pass.tooLarge > 0) detail += "，超过跳转范围跳过 " + pass.tooLarge + " 个";
        return new BytecodeResult(pass.changed > 0, pass.changed == 0 || pass.tooLarge > 0, detail);
    }

    private void visit(Prototype function) {
        functions++;
        if (function.code.length > MAXARG_sBx) {
            tooLarge++;
        } else {
            rewrite(function);
        }
        for (Prototype child : function.p) visit(child);
    }

    private void rewrite(Prototype function) {
        Layout layout = new Layout(function.code);
        if (layout.count < 2) return;
        int length = layout.plan();
        // 即使从最后一条跳回入口也必须在编译器允许的有符号偏移范围内。
        if (length > MAXARG_sBx) {
            tooLarge++;
            return;
        }
        int[] code = layout.emit(length);
        layout.verify(code);
        changed++;
        moved += layout.moved;
        added += length - function.code.length;
        function.code = code;
        // 重排后局部变量生存区间不再连续。导出走 DumpState.dump(strip=true)。
        function.locvars = new LocVars[0];
        function.lineinfo = new int[0];
    }

    private static boolean relative(int op) {
        return op == OP_JMP || op == OP_FORPREP || op == OP_FORLOOP || op == OP_TFORLOOP;
    }

    private static boolean test(int op) {
        return op >= OP_EQ && op <= OP_TESTSET;
    }

    private static boolean skips(int word) {
        int op = GET_OPCODE(word);
        return test(op) || (op == OP_LOADBOOL && GETARG_C(word) != 0);
    }

    private static int target(int pc, int word) {
        return pc + 1 + GETARG_sBx(word);
    }

    private static int redirect(int word, int pc, int destination) {
        int offset = destination - pc - 1;
        check(Math.abs(offset) <= MAXARG_sBx);
        // 保留 A。JMP A>0 会关闭 upvalue，新加的普通连接跳转始终 A=0。
        return (word & MASK_NOT_Bx) | ((offset + MAXARG_sBx) << POS_Bx);
    }

    private static void check(boolean valid) {
        if (!valid) throw new IllegalStateException("控制流结构校验失败");
    }

    private static final class Layout {
        final int[] old;
        final int[] start;
        final int[] position;
        final boolean[] data;
        final boolean[] linked;
        int count, moved;

        Layout(int[] code) {
            old = code;
            int n = old.length;
            check(n > 0 && GET_OPCODE(old[n - 1]) == OP_RETURN);
            start = new int[n];
            position = new int[n];
            data = new boolean[n];
            linked = new boolean[n];
            boolean[] leader = new boolean[n];
            for (int pc = 0; pc < n - 1; pc++) {
                int word = old[pc], op = GET_OPCODE(word);
                check(op < NUM_OPCODES && op != OP_EXTRAARG);
                if (op == OP_LOADKX || (op == OP_SETLIST && GETARG_C(word) == 0)) {
                    // 此版本 LuaJ 的扩展 SETLIST 后面是原始整数，低 6 位可能看起来像跳转。
                    check(pc + 2 < n);
                    if (op == OP_LOADKX) check(GET_OPCODE(old[pc + 1]) == OP_EXTRAARG);
                    data[++pc] = true;
                    linked[pc] = true;
                    continue;
                }
                if (relative(op)) {
                    int destination = target(pc, word);
                    check(destination >= 0 && destination < n);
                    leader[destination] = true;
                    leader[pc + 1] = true;
                }
                if (op == OP_RETURN) leader[pc + 1] = true;
                if (skips(word)) {
                    check(pc + 2 < n);
                    int next = GET_OPCODE(old[pc + 1]);
                    check(test(op) ? next == OP_JMP : next == OP_LOADBOOL);
                    linked[pc + 1] = true;
                    leader[pc + 2] = true;
                }
                if (op == OP_TFORCALL || op == OP_TAILCALL
                        || (op == OP_CALL && GETARG_C(word) == 0)
                        || (op == OP_VARARG && GETARG_B(word) == 0)) {
                    if (op == OP_TFORCALL) check(GET_OPCODE(old[pc + 1]) == OP_TFORLOOP);
                    if (op == OP_TAILCALL) check(GET_OPCODE(old[pc + 1]) == OP_RETURN);
                    linked[pc + 1] = true;
                }
            }
            // 保留编译器在每个函数末尾生成的隐式 RETURN，入口和出口不依赖额外寄存器。
            check(!linked[n - 1]);
            for (int pc = 0; pc < n - 1; pc++) {
                check(!data[pc] || !leader[pc]);
                if (!linked[pc] && (pc == 0 || leader[pc] || pc - start[count - 1] >= STRAIGHT_LINE_LIMIT)) {
                    start[count++] = pc;
                }
            }
            start[count] = n - 1;
        }

        /** 分配新地址后再修正所有相对偏移，包括指向成对指令中间的合法分支。 */
        int plan() {
            int[] order = new int[count + 1];
            for (int i = 0; i <= count; i++) order[i] = i;
            // 相同输入的布局可复现。至少三个块时让入口留在原处，省去一次跳转。
            Random random = new Random(Arrays.hashCode(old));
            int fixed = count > 2 ? 1 : 0;
            for (int i = count - 1; i > fixed; i--) {
                int j = fixed + random.nextInt(i - fixed);
                int swap = order[i];
                order[i] = order[j];
                order[j] = swap;
            }
            int cursor = order[0] == 0 ? 0 : 1;
            for (int i = 0; i < count; i++) {
                int block = order[i], end = start[block + 1];
                if (block != i) moved++;
                for (int pc = start[block]; pc < end; pc++) position[pc] = cursor++;
                if (end != start[order[i + 1]] && fallsThrough(end - 1)) cursor++;
            }
            position[old.length - 1] = cursor;
            return cursor + 1;
        }

        private boolean fallsThrough(int pc) {
            if (data[pc]) return true;
            int op = GET_OPCODE(old[pc]);
            // 条件指令可以跳过紧随其后的 JMP，到达下一块。
            if (op == OP_JMP) return pc > 0 && !data[pc - 1] && test(GET_OPCODE(old[pc - 1]));
            return op != OP_RETURN && op != OP_FORPREP && op != OP_TAILCALL;
        }

        int[] emit(int length) {
            int[] result = new int[length];
            if (position[0] != 0) result[0] = redirect(OP_JMP, 0, position[0]);
            for (int pc = 0; pc < old.length; pc++) {
                int at = position[pc], word = old[pc];
                result[at] = !data[pc] && relative(GET_OPCODE(word))
                        ? redirect(word, at, position[target(pc, word)]) : word;
                if (pc + 1 < old.length && position[pc + 1] != at + 1 && fallsThrough(pc)) {
                    result[at + 1] = redirect(OP_JMP, at + 1, position[pc + 1]);
                }
            }
            return result;
        }

        /** 按原指令逐条核对操作数、显式跳转和隐式后继。导出过程中不执行用户脚本。 */
        void verify(int[] code) {
            checkEdge(code, 0, position[0]);
            for (int pc = 0; pc < old.length; pc++) {
                int at = position[pc], word = old[pc], op = GET_OPCODE(word);
                if (linked[pc]) check(position[pc - 1] + 1 == at);
                if (!data[pc] && relative(op)) {
                    check((word & MASK_NOT_Bx) == (code[at] & MASK_NOT_Bx));
                    check(target(at, code[at]) == position[target(pc, word)]);
                } else {
                    check(word == code[at]);
                }
                if (data[pc] || op == OP_JMP || op == OP_FORPREP || op == OP_RETURN || op == OP_TAILCALL) continue;
                int step = skips(word) || data[pc + 1] ? 2 : 1;
                checkEdge(code, at + step, position[pc + step]);
            }
        }

        private static void checkEdge(int[] code, int from, int to) {
            if (from == to) return;
            check(from < code.length && GET_OPCODE(code[from]) == OP_JMP
                    && GETARG_A(code[from]) == 0 && target(from, code[from]) == to);
        }
    }
}
