package mituran.gglua.tool.cppstudio;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Authoring-side conversion from hex/AOB or text to the byte+bit-mask form used
 * by {@code ggtool::search::BytePattern}. C++ receives only the two byte arrays;
 * it never parses UI text and there is only this one wildcard parser.
 *
 * <p>Hex input is whitespace-separated bytes. {@code ??} or {@code ?} is a
 * completely unconstrained byte; a nibble such as {@code A?} must match its
 * high nibble and leaves the low nibble free. UTF-8 and UTF-16LE text is exact,
 * so its mask is all 0xFF. Empty or larger-than-65536-byte patterns are
 * rejected before anything reaches a search session.</p>
 */
final class CppBytePatternParser {
    static final int MAX_BYTES = 65536;

    enum Encoding {
        UTF8("utf-8"), UTF16LE("utf-16le");

        final String key;

        Encoding(String key) { this.key = key; }

        static Encoding parse(String raw) {
            String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT).replace("_", "-");
            for (Encoding encoding : values())
                if (encoding.key.equals(value)) return encoding;
            throw new IllegalArgumentException("文本编码无效，可选 utf-8 或 utf-16le");
        }
    }

    static final class Pattern {
        final byte[] bytes;
        final byte[] mask;

        Pattern(byte[] bytes, byte[] mask) {
            if (bytes == null || mask == null || bytes.length != mask.length
                    || bytes.length == 0 || bytes.length > MAX_BYTES)
                throw new IllegalArgumentException("字节模式必须非空、长度相等且不超过 65536 字节");
            this.bytes = bytes.clone();
            this.mask = mask.clone();
        }

        int length() { return bytes.length; }
    }

    private CppBytePatternParser() {}

    static Pattern hex(String input) {
        if (input == null) throw new IllegalArgumentException("AOB/HEX 内容不能为空");
        String trimmed = input.trim();
        if (trimmed.isEmpty()) throw new IllegalArgumentException("AOB/HEX 内容不能为空");
        if (trimmed.length() > MAX_BYTES * 3) throw new IllegalArgumentException("AOB/HEX 模式超过 65536 字节");
        String[] tokens = trimmed.split("\\s+");
        if (tokens.length > MAX_BYTES) throw new IllegalArgumentException("AOB/HEX 模式超过 65536 字节");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(tokens.length);
        ByteArrayOutputStream mask = new ByteArrayOutputStream(tokens.length);
        for (int index = 0; index < tokens.length; ++index) {
            String token = tokens[index];
            if (token.equals("?") || token.equals("??")) {
                bytes.write(0);
                mask.write(0);
                continue;
            }
            if (token.length() != 2)
                throw new IllegalArgumentException("第 " + (index + 1) + " 字节必须写成两个十六进制字符或 ?，例如 DE A? ??");
            int low = nibble(token.charAt(1), index);
            int high = nibble(token.charAt(0), index);
            bytes.write((high < 0 ? 0 : high << 4) | (low < 0 ? 0 : low));
            mask.write((high < 0 ? 0 : 0xF0) | (low < 0 ? 0 : 0x0F));
        }
        if (bytes.size() == 0) throw new IllegalArgumentException("AOB/HEX 内容不能为空");
        return new Pattern(bytes.toByteArray(), mask.toByteArray());
    }

    static Pattern text(String value, Encoding encoding) {
        if (value == null || value.isEmpty()) throw new IllegalArgumentException("文本不能为空");
        if (encoding == null) throw new IllegalArgumentException("文本编码不能为空");
        byte[] bytes = value.getBytes(encoding == Encoding.UTF16LE
                ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > MAX_BYTES)
            throw new IllegalArgumentException("编码后的文本模式超过 65536 字节");
        byte[] mask = new byte[bytes.length];
        java.util.Arrays.fill(mask, (byte) 0xFF);
        return new Pattern(bytes, mask);
    }

    static Pattern text(String value, String encoding) {
        return text(value, Encoding.parse(encoding));
    }

    static String cppBytes(byte[] data) {
        if (data == null) throw new IllegalArgumentException("字节数组不能为空");
        StringBuilder out = new StringBuilder(data.length * 6 + 2).append('{');
        for (int index = 0; index < data.length; ++index) {
            if (index > 0) out.append(", ");
            out.append(String.format(Locale.ROOT, "0x%02X", data[index] & 0xFF));
        }
        return out.append('}').toString();
    }

    static String cppInitializer(Pattern pattern) {
        if (pattern == null) throw new IllegalArgumentException("字节模式不能为空");
        return "gg::search::BytePattern pattern;\npattern.bytes = " + cppBytes(pattern.bytes)
                + ";\npattern.mask = " + cppBytes(pattern.mask) + ";\n";
    }

    private static int nibble(char value, int index) {
        if (value == '?') return -1;
        int digit = Character.digit(value, 16);
        if (digit < 0) throw new IllegalArgumentException("第 " + (index + 1) + " 字节包含非十六进制字符");
        return digit;
    }
}
