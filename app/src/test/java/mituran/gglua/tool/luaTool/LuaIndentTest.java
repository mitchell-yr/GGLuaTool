package mituran.gglua.tool.luaTool;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class LuaIndentTest {
    private static void check(String input, String expected) {
        assertEquals(expected, LuaIndent.format(input));
        assertEquals("Formatting twice should be stable", expected, LuaIndent.format(expected));
    }

    @Test public void alignsBranchesAndLoopBodies() {
        check(" local function f(x)\nif x then\nfor i=1,3 do\nprint(i)\nend\n"
                        + "elseif y then\nwhile y do\nbreak\nend\nelse\nrepeat\nx=x+1\nuntil x\nend\nend",
                "local function f(x)\n    if x then\n        for i=1,3 do\n            print(i)\n        end\n"
                        + "    elseif y then\n        while y do\n            break\n        end\n"
                        + "    else\n        repeat\n            x=x+1\n        until x\n    end\nend");
    }

    @Test public void balancesInlineBlocksAndNestedTables() {
        check("local t = {\nfn = function(x)\nif x then return {1} else return {} end\nend,\n"
                        + "data = {\n1, 2,\n},\n}\nreturn t\n",
                "local t = {\n    fn = function(x)\n        if x then return {1} else return {} end\n    end,\n"
                        + "    data = {\n        1, 2,\n    },\n}\nreturn t\n");
    }

    @Test public void ignoresEmbeddedKeywordsAndEscapedQuotes() {
        String line = "local weekend, 中文end = 'it\\'s end', \"\\\" then {\" -- do repeat";
        check("do\n" + line + "\n--[[end]] print(weekend)\nend",
                "do\n    " + line + "\n    --[[end]] print(weekend)\nend");
    }

    @Test public void keepsLongLiteralsAndCommentsAndScansAfterTheirClosingDelimiter() {
        String literal = "s = [==[\r\n   ]=] end\r\n\t{ --[[\n  ]==]";
        String comment = "--[=[\n   end ]] \n\t]=]";
        check("do\n" + literal + "\n" + comment + " if ok then\nf()\nend\nend",
                "do\n    " + literal + "\n    " + comment + " if ok then\n        f()\n    end\nend");
    }

    @Test public void preservesShortStringContinuationsAndWhitespaceEscapes() {
        String line = "print('a\\\r\n  end\\\n\tthen', \"x\\z \r\n \n  }\\\"y\")";
        check("do\n" + line + "\nf()\nend", "do\n    " + line + "\n    f()\nend");
    }

    @Test public void preservesBlankLinesBomShebangAndMixedNewlines() {
        String header = "\uFEFF#!/usr/bin/lua -- function\n";
        check(header + "\tdo\r\n \t\r\n\tx()  \rend\n", header + "do\r\n \t\r\n    x()  \rend\n");
        check("", "");
        check("  \t", "  \t");
    }

    @Test public void leavesUnfinishedMultilineContentsAlone() {
        check("do\nx = [[\n  end\n\t", "do\n    x = [[\n  end\n\t");
        check("do\n--[==[\n\tend\n\n", "do\n    --[==[\n\tend\n\n");
    }

    @Test(expected = IllegalArgumentException.class)
    public void refusesExcessiveIndentationGrowth() {
        LuaIndent.format("do\n".repeat(128) + "x()\n".repeat(8192));
    }
}
