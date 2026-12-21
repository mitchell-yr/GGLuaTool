package mituran.gglua.tool.debugger;

import org.luaj.vm2.*;
import java.util.function.*;
import java.util.regex.*;

import static org.luaj.vm2.LuaValue.*;

/** A bounded expression grammar. No compilation, function dispatch or table metamethods. */
final class DebugExpression {
    record Binding(String name, Supplier<LuaValue> get, Consumer<LuaValue> set,
                   LuaTable table, LuaValue key, BooleanSupplier valid,
                   DebugVm.Frame owner, int slot, UpValue up) {}
    record Assignment(Binding target,LuaValue value) {}
    private final Globals g;
    private final DebugVm.Frame frame;
    private final String source;
    private int at, tokens, depth;
    private String token;
    private static final Pattern TOKEN=Pattern.compile(
            "[a-zA-Z_][a-zA-Z_0-9]*|0[xX][a-fA-F0-9]+|(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?|"+
            "\"(?:[^\"\\\\]|\\\\.)*+\"|'(?:[^'\\\\]|\\\\.)*+'|==|~=|<=|>=|//|<<|>>|[+*/()%\\[\\].<>=&|~^\\-]");
    private DebugExpression(Globals g, DebugVm.Frame frame,String text) {
        if(text==null || text.length()>512) throw invalid("表达式最多 512 个字符");
        this.g=g;
        this.frame=frame;
        source=text;
        next();
    }
    private static IllegalArgumentException invalid(String s) { return new IllegalArgumentException(s); }
    private void next() {
        if(++tokens>128) throw invalid("表达式过于复杂");
        while(at<source.length() && Character.isWhitespace(source.charAt(at))) at++;
        if(at==source.length()) { token=""; return; }
        Matcher matcher=TOKEN.matcher(source).region(at,source.length());
        if(!matcher.lookingAt()) throw invalid("不支持第 "+(at+1)+" 个字符");
        token=matcher.group();
        at=matcher.end();
    }
    private boolean eat(String s) {
        if(!token.equals(s)) return false;
        next();
        return true;
    }
    private void expect(String s) {
        if(!eat(s)) throw invalid("需要 "+s);
    }
    private void end() {
        if(!token.isEmpty()) throw invalid("仅支持只读表达式，禁止函数调用、赋值和其他语句");
    }
    static LuaValue evaluate(Globals g, DebugVm.Frame frame, String text) {
        DebugExpression p=new DebugExpression(g,frame,text);
        LuaValue value=p.expr(1,true);
        p.end();
        return value;
    }
    static Assignment assignment(Globals g,DebugVm.Frame frame,String text) {
        DebugExpression p=new DebugExpression(g,frame,text);
        Binding target=p.path(true);
        p.expect("=");
        LuaValue value=p.expr(1,true);
        p.end();
        return new Assignment(target,value);
    }
    static Binding bind(Globals g,DebugVm.Frame frame,String text) {
        DebugExpression p=new DebugExpression(g,frame,text);
        Binding result=p.path(true);
        p.end();
        return result;
    }
    private static int priority(String op) {
        return switch(op) {
            case "or" -> 1;
            case "and" -> 2;
            case "==","~=","<",">","<=",">=" -> 3;
            case "|" -> 4;
            case "~" -> 5;
            case "&" -> 6;
            case "<<",">>" -> 7;
            case "+","-" -> 8;
            case "*","/","%","//" -> 9;
            case "^" -> 11;
            default -> 0;
        };
    }
    private LuaValue expr(int min,boolean read) {
        if(++depth>24) throw invalid("表达式嵌套过深");
        LuaValue left=atom(read);
        int prec;
        while((prec=priority(token))>=min) {
            String op=token;
            next();
            boolean skip=op.equals("and") && !left.toboolean() || op.equals("or") && left.toboolean();
            LuaValue right=expr(prec+(op.equals("^")?0:1),read && !skip);
            if(read && !skip) left=binary(op,left,right);
        }
        depth--;
        return left;
    }
    private LuaValue atom(boolean read) {
        if(eat("(")) {
            LuaValue value=expr(1,read);
            expect(")");
            return value;
        }
        if(eat("true")) return TRUE;
        if(eat("false")) return FALSE;
        if(eat("nil")) return NIL;
        if(eat("not")) return valueOf(!expr(10,read).toboolean());
        String s=token;
        if(eat("-") || eat("~")) {
            if(s.equals("-") && eat("9223372036854775808")) return DebugValues.parse("整数","-9223372036854775808");
            LuaValue v=expr(10,read);
            if(!read) return NIL;
            number(v);
            return s.equals("-")?v.neg():GgOperators.not(v);
        }
        if(s.isEmpty()) throw invalid("表达式不完整");
        if(s.startsWith("\"") || s.startsWith("'")) {
            next();
            StringBuilder out=new StringBuilder();
            for(int i=1;i<s.length()-1;i++) {
                char c=s.charAt(i);
                if(c=='\\') c=switch(s.charAt(++i)) {
                    case 't' -> '\t';
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    case '\\','\'','"' -> s.charAt(i);
                    default -> throw invalid("不支持此转义符");
                };
                out.append(c);
            }
            return valueOf(out.toString());
        }
        if(Character.isDigit(s.charAt(0)) || s.startsWith(".")) {
            next();
            if(s.matches("0[xX].*|[0-9]+")) return DebugValues.parse("整数",s);
            return DebugValues.parse("浮点",s);
        }
        Binding ref=path(read);
        return read ? ref.get.get() : NIL;
    }
    private String name() {
        String s=token;
        if(!s.matches("[a-zA-Z_][a-zA-Z_0-9]*") || s.matches("and|or|not|nil|false|true"))
            throw invalid("需要变量或字段名");
        next();
        return s;
    }
    private Binding path(boolean read) {
        String name=name();
        Binding ref=read ? root(name) : null;
        int levels=0;
        while(token.equals(".") || token.equals("[")) {
            if(++levels>16) throw invalid("访问路径过深");
            LuaValue key;
            if(eat(".")) key=valueOf(name());
            else {
                expect("[");
                key=expr(1,read);
                expect("]");
            }
            if(!read) continue;
            LuaValue parent=ref.get.get();
            if(!(parent instanceof LuaTable t)) throw invalid("路径中存在非表值");
            if(!(key instanceof LuaNumber || key instanceof LuaString || key.isboolean()) || !key.isvalidkey())
                throw invalid("只支持标量键");
            ref=field(t,key);
        }
        return ref;
    }
    private static Binding field(LuaTable t,LuaValue key) {
        if(t.rawget(key).isnil() && t.getmetatable()!=null)
            throw invalid("原始字段不存在，禁止执行元方法");
        return new Binding(DebugValues.describe(key),()->t.rawget(key),v->t.rawset(key,v),t,key,()->true,null,-1,null);
    }
    private Binding root(String name) {
        Prototype proto=frame.closure.p;
        Binding local=null;
        LuaValue localEnv=null;
        int slot=0;
        if(proto.locvars!=null) for(LocVars v:proto.locvars) {
            if(v==null || v.startpc>frame.pc) break;
            if(v.endpc<=frame.pc) continue;
            int i=slot++;
            if(v.varname!=null && "_ENV".equals(v.varname.tojstring()) && i<frame.slots.length)
                localEnv=frame.slots[i];
            if(v.varname!=null && v.varname.tojstring().equals(name) && i<frame.slots.length && frame.slots[i]!=null)
                local=new Binding(name,()->frame.slots[i],x->frame.slots[i]=x,null,null,
                        ()->frame.live && frame.pc>=v.startpc && frame.pc<v.endpc,frame,i,null);
        }
        if(local!=null) return local;
        LuaValue env=g;
        for(int i=0;i<frame.closure.upValues.length;i++) {
            UpValue up=frame.closure.upValues[i];
            if(up==null || proto.upvalues[i].name==null) continue;
            String id=proto.upvalues[i].name.tojstring();
            if(id.equals("_ENV")) env=up.getValue();
            else if(id.equals(name)) return new Binding(name,up::getValue,up::setValue,null,null,()->true,null,-1,up);
        }
        if(localEnv!=null) env=localEnv;
        if(!(env instanceof LuaTable t) || t.rawget(name).isnil())
            throw invalid(name+" 在当前作用域不可用");
        return field(t,valueOf(name));
    }
    private static void number(LuaValue v) {
        if(!(v instanceof LuaNumber)) throw invalid("只支持数值运算，禁止元方法");
    }
    static boolean equal(LuaValue a,LuaValue b) {
        if(a==b) return !(a instanceof LuaNumber && Double.isNaN(a.todouble()));
        if(a instanceof LuaNumber && b instanceof LuaNumber && a.islong() && b.islong()) return a.tolong()==b.tolong();
        return a.raweq(b);
    }
    static LuaValue binary(String op,LuaValue a,LuaValue b) {
        if(op.equals("and")||op.equals("or")) return b;
        if(op.equals("==")||op.equals("~=")) return valueOf(equal(a,b)==op.equals("=="));
        if(priority(op)==3) {
            int cmp;
            if(a instanceof LuaString x && b instanceof LuaString y) cmp=x.strcmp(y);
            else {
                number(a);number(b);
                if(Double.isNaN(a.todouble())||Double.isNaN(b.todouble())) return FALSE;
                cmp=a.islong() && b.islong()?Long.compare(a.tolong(),b.tolong()):
                        a.todouble()==b.todouble()?0:Double.compare(a.todouble(),b.todouble());
            }
            return valueOf(switch(op) {
                case "<" -> cmp<0;
                case ">" -> cmp>0;
                case "<=" -> cmp<=0;
                default -> cmp>=0;
            });
        }
        number(a);number(b);
        // LuaInteger64 inherits fallback arithmetic from LuaValue. Do not dispatch metatags here.
        if(a instanceof LuaInteger64 || b instanceof LuaInteger64) {
            if(a.islong() && b.islong()) {
                long x=a.tolong(),y=b.tolong();
                switch(op) {
                    case "+": return LuaInteger64.parseLiteral(Long.toString(x+y));
                    case "-": return LuaInteger64.parseLiteral(Long.toString(x-y));
                    case "*": return LuaInteger64.parseLiteral(Long.toString(x*y));
                    case "%":
                        if(y==0) throw invalid("整数除数不能为零");
                        return LuaInteger64.parseLiteral(Long.toString(Math.floorMod(x,y)));
                }
            }
            if(priority(op)>=8 && !op.equals("//")) {
                a=valueOf(a.todouble());
                b=valueOf(b.todouble());
            }
        }
        return switch(op) {
            case "+" -> a.add(b);
            case "-" -> a.sub(b);
            case "*" -> a.mul(b);
            case "/" -> a.div(b);
            case "%" -> a.mod(b);
            case "^" -> a.pow(b);
            case "//" -> GgOperators.binary(Lua.OP_IDIV,a,b);
            case "<<" -> GgOperators.binary(Lua.OP_SHL,a,b);
            case ">>" -> GgOperators.binary(Lua.OP_SHR,a,b);
            case "&" -> GgOperators.binary(Lua.OP_BAND,a,b);
            case "|" -> GgOperators.binary(Lua.OP_BOR,a,b);
            case "~" -> GgOperators.binary(Lua.OP_BXOR,a,b);
            default -> throw invalid("不支持该运算符");
        };
    }
}
