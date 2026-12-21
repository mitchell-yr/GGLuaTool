package mituran.gglua.tool.debugger;

import org.luaj.vm2.*;
import static org.luaj.vm2.Lua.*;

/** A data breakpoint follows one binding. It never re-resolves a shadowed name. */
final class DebugProbe {
    enum Mode { CHANGE, EQUAL, ABOVE, BELOW, INSTRUCTION, WRITE }
    String description() {
        return label+" · "+switch(mode) {
            case CHANGE -> "行级变化";
            case EQUAL -> "变为 "+DebugValues.describe(target);
            case ABOVE -> "超过 "+DebugValues.describe(target);
            case BELOW -> "低于 "+DebugValues.describe(target);
            case INSTRUCTION -> "指令级变化";
            case WRITE -> "直接写入";
        };
    }
    final DebugExpression.Binding binding;
    final String label;
    final Mode mode;
    final LuaValue target;
    private LuaValue previous;
    private DebugVm.Frame writer;
    private int writerLine, previousLine;
    private String previousFile;

    DebugProbe(DebugExpression.Binding binding,String label,Mode mode,LuaValue target,DebugVm.Frame location) {
        this.binding=binding;
        this.label=label;
        this.mode=mode;
        this.target=target;
        previous=binding.get().get();
        if(mode==Mode.ABOVE || mode==Mode.BELOW) test(previous);
        previousFile=location.file;
        previousLine=location.line;
    }
    void reset() { writer=null; previous=binding.get().get(); }
    private boolean test(LuaValue value) {
        if(mode==Mode.EQUAL) return DebugExpression.equal(value,target);
        return DebugExpression.binary(mode==Mode.ABOVE?">":"<",value,target).toboolean();
    }
    String check(DebugVm.Frame frame,boolean entered) {
        boolean wrote=writer==frame;
        if(!entered && mode!=Mode.INSTRUCTION && mode!=Mode.WRITE) return null;
        LuaValue current=binding.get().get();
        boolean changed=!DebugExpression.equal(previous,current);
        boolean hit=switch(mode) {
            case CHANGE, INSTRUCTION -> changed;
            case WRITE -> wrote;
            default -> changed && test(current) && !test(previous);
        };
        String reason=null;
        if(hit) {
            String at=wrote?frame.file+":"+writerLine:previousFile+":"+previousLine;
            reason="数据断点 · "+label+"  "+DebugValues.describe(previous)+" → "+DebugValues.describe(current)
                    +"  · "+(wrote?"写入 ":"上次采样 ")+at;
        }
        previous=current;
        previousFile=frame.file;
        previousLine=frame.line;
        if(wrote) writer=null;
        return reason;
    }
    private static LuaValue operand(DebugVm.Frame f,int index) {
        return index>255 ? f.closure.p.k[index&255] : f.slots[index];
    }
    // Report only confirmed, direct bytecode writes. A failed instruction has no next event in its frame.
    void before(DebugVm.Frame f) {
        if(mode!=Mode.WRITE) return;
        int instruction=f.closure.p.code[f.pc], op=GET_OPCODE(instruction);
        int a=GETARG_A(instruction), b=GETARG_B(instruction);
        boolean hit=false;
        if(binding.table()!=null && (op==OP_SETTABLE || op==OP_SETTABUP)) {
            LuaValue receiver=op==OP_SETTABLE?f.slots[a]:f.closure.upValues[a].getValue();
            hit=receiver==binding.table() && DebugExpression.equal(operand(f,b),binding.key())
                    && (!receiver.rawget(binding.key()).isnil() || receiver.getmetatable()==null);
        } else if(binding.up()!=null && op==OP_SETUPVAL) {
            hit=f.closure.upValues[b]==binding.up();
        } else if(binding.owner()==f) {
            int i=binding.slot();
            hit=switch(op) {
                case OP_LOADNIL -> a<=i && i<=a+b;
                case OP_MOVE,OP_LOADK,OP_LOADKX,OP_LOADBOOL,OP_GETUPVAL,OP_GETTABUP,OP_GETTABLE,
                     OP_NEWTABLE,OP_ADD,OP_SUB,OP_MUL,OP_DIV,OP_MOD,OP_POW,OP_IDIV,OP_BAND,OP_BOR,
                     OP_BXOR,OP_SHL,OP_SHR,OP_UNM,OP_NOT,OP_LEN,OP_CONCAT,OP_CLOSURE -> a==i;
                default -> false;
            };
        }
        if(hit) { writer=f; writerLine=f.line; }
    }
}
