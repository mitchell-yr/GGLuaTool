package mituran.gglua.tool.cppstudio;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteOrder;

/** Structural preflight for user-supplied module libraries before they enter a project. */
final class CppElfVerifier {
    private CppElfVerifier() {}

    static String check(File file) throws IOException {
        if (!file.isFile()) return "请选择 .so 文件";
        if (file.length() < 64 || file.length() > 64L * 1024 * 1024) return ".so 大小超出限制";
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            byte[] header = new byte[64];
            in.readFully(header);
            if (header[0] != 0x7f || header[1] != 'E' || header[2] != 'L' || header[3] != 'F')
                return "不是 ELF 文件";
            if (header[4] != 2 || header[5] != 1) return "仅支持 ELF64 小端";
            if (u16(header, 16) != 3 || u16(header, 18) != 183)
                return "需要 arm64-v8a 的动态库";
            long shoff = le64(header, 40);
            int shentsize = u16(header, 58), shnum = u16(header, 60);
            if (shentsize < 64 || shnum <= 0 || shnum > 4096 || shoff <= 0) return "ELF 段表无效";
            if (shoff + (long) shentsize * shnum > in.length()) return "ELF 段表超出文件";
            boolean runFound = false, freeFound = false;
            for (int i = 0; i < shnum; i++) {
                long base = shoff + (long) i * shentsize;
                in.seek(base);
                byte[] section = new byte[64];
                in.readFully(section);
                if (le32(section, 4) != 11) continue; // SHT_DYNSYM
                long symOffset = le64(section, 24), symSize = le64(section, 32);
                int link = (int) le32(section, 40);
                long entrySize = le64(section, 56);
                if (link < 0 || link >= shnum || entrySize < 24 || symSize % entrySize != 0)
                    return "ELF 动态符号表无效";
                in.seek(shoff + (long) link * shentsize);
                byte[] strings = new byte[64];
                in.readFully(strings);
                if (le32(strings, 4) != 3) return "ELF 字符串表无效";
                long strOffset = le64(strings, 24), strSize = le64(strings, 32);
                if (strOffset < 0 || strSize <= 0 || strOffset + strSize > in.length()) return "ELF 字符串表越界";
                long count = symSize / entrySize;
                if (count <= 0 || count > 200000) continue;
                byte[] sym = new byte[24];
                for (long j = 1; j < count; j++) {
                    long p = symOffset + j * entrySize;
                    if (p + 24 > in.length()) break;
                    in.seek(p);
                    in.readFully(sym);
                    int nameAt = (int) le32(sym, 0);
                    int info = sym[4] & 255, other = sym[5] & 255, shndx = u16(sym, 6);
                    int bind = info >> 4;
                    if (shndx == 0 || (other & 3) != 0 || (bind != 1 && bind != 2)) continue;
                    if (nameAt <= 0 || nameAt >= strSize) continue;
                    String name = readCString(in, strOffset + nameAt, Math.min(128, (int) (strSize - nameAt)));
                    if ("gg_module_run_v1".equals(name)) runFound = true;
                    if ("gg_module_free_v1".equals(name)) freeFound = true;
                }
                if (runFound && freeFound) return null;
                return "该 .so 未导出完整的 GGTool 多模块 ABI（gg_module_run_v1 / gg_module_free_v1）";
            }
            return "ELF 中没有动态符号表";
        }
    }

    private static String readCString(RandomAccessFile in, long offset, int max) throws IOException {
        if (max <= 0) return "";
        byte[] value = new byte[max];
        in.seek(offset);
        in.readFully(value);
        int n = 0;
        while (n < value.length && value[n] != 0) n++;
        return new String(value, 0, n, java.nio.charset.StandardCharsets.US_ASCII);
    }

    private static int u16(byte[] b, int o) { return (b[o] & 255) | ((b[o + 1] & 255) << 8); }
    private static long le32(byte[] b, int o) { return (b[o] & 255L) | ((b[o + 1] & 255L) << 8) | ((b[o + 2] & 255L) << 16) | ((b[o + 3] & 255L) << 24); }
    private static long le64(byte[] b, int o) { return le32(b, o) | (le32(b, o + 4) << 32); }
}
