package org.luaj.vm2;

import java.math.BigInteger;

/**
 * Exact 64-bit integer constant used by the GameGuardian Lua compiler profile.
 *
 * LuaJ's regular numeric representation stores integers in a Java {@code int}
 * and falls back to {@code double} for larger values. That loses low bits for
 * Lua 5.3 integer literals above 2^53, so this class keeps the original value
 * intact until the GG compiler lowers it into ordinary bitwise instructions.
 */
public final class LuaInteger64 extends LuaNumber {

    private static final BigInteger MIN_LONG = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger MAX_LONG = BigInteger.valueOf(Long.MAX_VALUE);
    private static final BigInteger MAX_UNSIGNED_LONG = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);

    private final long value;

    private LuaInteger64(long value) {
        this.value = value;
    }

    /**
     * Parses an integer-only Lua numeral, returning {@code null} for floats or
     * values outside the 64-bit integer range.
     */
    public static LuaNumber parseLiteral(String numeral) {
        String text = numeral.trim();
        if (text.isEmpty()) {
            return null;
        }

        boolean negative = text.charAt(0) == '-';
        boolean positive = text.charAt(0) == '+';
        String digits = (negative || positive) ? text.substring(1) : text;
        if (digits.isEmpty()) {
            return null;
        }

        boolean hexadecimal = digits.startsWith("0x") || digits.startsWith("0X");
        BigInteger parsed;
        try {
            if (hexadecimal) {
                String hexDigits = digits.substring(2);
                if (hexDigits.isEmpty() || hexDigits.indexOf('.') >= 0
                        || hexDigits.indexOf('p') >= 0 || hexDigits.indexOf('P') >= 0) {
                    return null;
                }
                parsed = new BigInteger(hexDigits, 16);
                if (parsed.compareTo(MAX_UNSIGNED_LONG) > 0) {
                    return null;
                }
                long value = parsed.longValue();
                if (negative) {
                    if (parsed.compareTo(BigInteger.ONE.shiftLeft(63)) > 0) {
                        return null;
                    }
                    value = -value;
                } else if (parsed.bitLength() > 63) {
                    // Lua 5.3 accepts a 64-bit hexadecimal bit pattern as an
                    // integer, interpreted as a signed two's-complement value.
                    value = parsed.longValue();
                }
                return fromLong(value);
            }

            parsed = new BigInteger(text, 10);
            if (parsed.compareTo(MIN_LONG) < 0 || parsed.compareTo(MAX_LONG) > 0) {
                return null;
            }
            return fromLong(parsed.longValue());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static LuaNumber fromLong(long value) {
        if (value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE) {
            return LuaInteger.valueOf((int) value);
        }
        return new LuaInteger64(value);
    }

    public long longValue() {
        return value;
    }

    @Override
    public boolean isint() {
        return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE;
    }

    @Override
    public boolean isinttype() {
        return true;
    }

    @Override
    public boolean islong() {
        return true;
    }

    @Override
    public byte tobyte() {
        return (byte) value;
    }

    @Override
    public char tochar() {
        return (char) value;
    }

    @Override
    public double todouble() {
        return value;
    }

    @Override
    public float tofloat() {
        return value;
    }

    @Override
    public int toint() {
        return (int) value;
    }

    @Override
    public long tolong() {
        return value;
    }

    @Override
    public short toshort() {
        return (short) value;
    }

    @Override
    public double optdouble(double defaultValue) {
        return value;
    }

    @Override
    public int optint(int defaultValue) {
        return (int) value;
    }

    @Override
    public long optlong(long defaultValue) {
        return value;
    }

    @Override
    public String tojstring() {
        return Long.toString(value);
    }

    @Override
    public LuaString strvalue() {
        return LuaString.valueOf(tojstring());
    }

    @Override
    public LuaValue tostring() {
        return strvalue();
    }

    @Override
    public int hashCode() {
        return (int) (value ^ (value >>> 32));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof LuaInteger64 && ((LuaInteger64) other).value == value;
    }

    @Override
    public boolean raweq(LuaValue other) {
        if (other instanceof LuaInteger64) {
            return ((LuaInteger64) other).value == value;
        }
        if (other instanceof LuaInteger) {
            return ((LuaInteger) other).v == value;
        }
        return other instanceof LuaDouble && raweq(other.todouble());
    }

    @Override
    public boolean raweq(double other) {
        return other == (double) value && value == (long) other;
    }

    @Override
    public boolean raweq(int other) {
        return value == other;
    }

    @Override
    public LuaValue neg() {
        // Keep unary minus in the exact integer domain. Lua 5.3 integer
        // negation wraps at the signed 64-bit boundary.
        return fromLong(-value);
    }
}
