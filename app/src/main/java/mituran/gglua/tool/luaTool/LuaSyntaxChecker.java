package mituran.gglua.tool.luaTool;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.luaj.vm2.compiler.LuaC;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LuaSyntaxChecker {

    /**
     * 检查结果类
     */
    public static class CheckResult {
        private boolean valid;
        private String errorMessage;
        private int errorLine;
        private int errorColumn;

        public CheckResult(boolean valid) {
            this.valid = valid;
            this.errorMessage = "";
            this.errorLine = -1;
            this.errorColumn = -1;
        }

        public CheckResult(boolean valid, String errorMessage, int errorLine) {
            this.valid = valid;
            this.errorMessage = errorMessage;
            this.errorLine = errorLine;
        }

        public boolean isValid() {
            return valid;
        }

        public String getErrorMessage() {
            return errorMessage;
        }

        public int getErrorLine() {
            return errorLine;
        }

        public int getErrorColumn() {
            return errorColumn;
        }

        @Override
        public String toString() {
            if (valid) {
                return "语法正确";
            } else {
                String result = "语法错误: " + errorMessage;
                if (errorLine > 0) {
                    result += " (第 " + errorLine + " 行)";
                }
                return result;
            }
        }
    }

    private static final Pattern LOCATION = Pattern.compile(":(\\d+):\\s*");

    /** Compile text only. No globals are initialized and no script is invoked. */
    public CheckResult checkSyntax(String luaScript) {
        if (luaScript == null || luaScript.trim().isEmpty()) {
            return new CheckResult(false, "脚本内容为空", 0);
        }
        try {
            LuaC.ggInstance.compile(new ByteArrayInputStream(
                    luaScript.getBytes(StandardCharsets.UTF_8)), "@code.lua");
            return new CheckResult(true);
        } catch (StackOverflowError error) {
            return new CheckResult(false, "代码嵌套过深", -1);
        } catch (Exception error) {
            String raw = String.valueOf(error.getMessage());
            Matcher location = LOCATION.matcher(raw);
            int line = -1;
            if (location.find()) {
                line = Integer.parseInt(location.group(1));
                raw = raw.substring(location.end());
            }
            return new CheckResult(false, explain(raw) + "\n" + raw, line);
        }
    }

    private static String explain(String raw) {
        if (raw.contains("unfinished long comment")) return "长注释未闭合，请检查结束括号";
        if (raw.contains("unfinished")) return "字符串未闭合，请检查引号或长括号";
        if (raw.contains("malformed number")) return "数字格式不正确";
        if (raw.contains("'end' expected")) return "代码块缺少 end";
        if (raw.contains("'then' expected")) return "条件后缺少 then，请用 == 比较是否相等";
        if (raw.contains("expected")) return "缺少必要的符号或关键字，请检查报错位置及上一行";
        if (raw.contains("<eof>")) return "脚本意外结束，请检查括号和代码块是否闭合";
        return "语法错误，请检查附近的表达式";
    }

    /**
     * 检查 Lua 脚本文件
     */
    public CheckResult checkSyntaxFromFile(String filePath) {
        try {
            String content = readFile(filePath);
            return checkSyntax(content);
        } catch (Exception e) {
            return new CheckResult(false, "读取文件失败: " + e.getMessage(), -1);
        }
    }

    /**
     * 读取文件内容
     */
    private String readFile(String filePath) throws Exception {
        java.io.File file = new java.io.File(filePath);
        java.io.FileInputStream fis = new java.io.FileInputStream(file);
        byte[] data = new byte[(int) file.length()];
        fis.read(data);
        fis.close();
        return new String(data, "UTF-8");
    }
}
