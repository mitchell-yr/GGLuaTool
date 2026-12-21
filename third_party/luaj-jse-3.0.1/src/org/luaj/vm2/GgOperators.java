package org.luaj.vm2;

/** Execution of the extended instructions already emitted by the GG compiler. */
public final class GgOperators {
    private GgOperators() {}
    private static long integer(LuaValue value) {
        if (value instanceof LuaInteger64) return value.tolong();
        double number = value.checkdouble();
        if (number < -0x1p63 || number >= 0x1p63 || number != (long) number) {
            throw new LuaError("位运算需要整数，实际值为 " + value.tojstring());
        }
        return (long) number;
    }

    private static LuaNumber result(long n) {
        // Retain LuaJ's standard numeric behavior whenever conversion is lossless.
        if (n >= -(1L << 53) && n <= (1L << 53)) return LuaInteger.valueOf(n);
        return LuaInteger64.fromLong(n);
    }

    public static LuaNumber not(LuaValue value) {
        return result(~integer(value));
    }

    public static LuaNumber binary(int opcode, LuaValue left, LuaValue right) {
        if (opcode == Lua.OP_IDIV && (!left.islong() || !right.islong())) {
            return LuaDouble.valueOf(Math.floor(left.checkdouble() / right.checkdouble()));
        }
        long a = integer(left), b = integer(right);
        switch (opcode) {
            case Lua.OP_IDIV:
                if (b == 0) throw new LuaError("整数除数不能为零");
                return result(Math.floorDiv(a, b));
            case Lua.OP_BAND: return result(a & b);
            case Lua.OP_BOR: return result(a | b);
            case Lua.OP_BXOR: return result(a ^ b);
            case Lua.OP_SHL:
            case Lua.OP_SHR:
                if (b <= -64 || b >= 64) return LuaInteger.valueOf(0);
                if (opcode == Lua.OP_SHR) b = -b;
                return result(b < 0 ? a >>> -b : a << b);
            default: throw new IllegalArgumentException("Unexpected opcode " + opcode);
        }
    }
}
