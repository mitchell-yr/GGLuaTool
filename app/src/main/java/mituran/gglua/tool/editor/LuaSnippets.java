package mituran.gglua.tool.editor;

import java.util.List;

import io.github.rosemoe.sora.lang.completion.CompletionItem;
import io.github.rosemoe.sora.lang.completion.SimpleSnippetCompletionItem;
import io.github.rosemoe.sora.lang.completion.SnippetDescription;
import io.github.rosemoe.sora.lang.completion.snippet.parser.CodeSnippetParser;

final class LuaSnippets {
    private static final String[][] BLOCKS = {
        {"if", "if … then", "if ${1:条件} then\n    $0\nend"},
        {"if", "if … else", "if ${1:条件} then\n    ${2:-- 成立}\nelse\n    $0\nend"},
        {"if", "if … elseif … else", "if ${1:条件} then\n    ${2:-- 成立}\nelseif ${3:条件} then\n    ${4:-- 其他条件}\nelse\n    $0\nend"},
        {"for", "for i = …", "for ${1:i} = ${2:1}, ${3:10} do\n    $0\nend"},
        {"for", "for … in pairs", "for ${1:k}, ${2:v} in pairs(${3:t}) do\n    $0\nend"},
        {"while", "while … do", "while ${1:条件} do\n    $0\nend"},
        {"repeat", "repeat … until", "repeat\n    ${1:-- 循环体}\nuntil ${2:条件}$0"},
        {"function", "function … end", "function ${1:name}(${2:args})\n    $0\nend"},
        {"local", "local function …", "local function ${1:name}(${2:args})\n    $0\nend"}
    };

    static void add(List<CompletionItem> items, String prefix) {
        if (prefix.length() < 2) return;
        for (String[] block : BLOCKS) {
            if (!block[0].startsWith(prefix)) continue;
            items.add(new SimpleSnippetCompletionItem(block[1], "代码块",
                    new SnippetDescription(prefix.length(), CodeSnippetParser.parse(block[2]), true)));
        }
    }
}
