package mituran.gglua.tool.tutorial;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;


import io.noties.markwon.Markwon;
import mituran.gglua.tool.R;

import java.util.ArrayList;
import java.util.List;

public class EncryptTutorialActivity extends AppCompatActivity {

    private Markwon markwon;
    private List<TutorialChapter> chapters;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_tutorial);

        // 初始化Markwon
        markwon = Markwon.create(this);

        initChapters();
        new TutorialReader(this, "Lua 脚本加密教程", chapters, markwon);
    }

    private void initChapters() {
        chapters = new ArrayList<>();

        chapters.add(new TutorialChapter(
                "第一章：加密的目的",
                "# 为什么要加密Lua脚本？\n\n" +
                        "## 加密的必要性\n\n" +
                        "在开发GameGuardian脚本时，加密脚本可以：\n\n" +
                        "- **保护知识产权**：防止脚本被他人直接复制和盗用\n" +
                        "- **防止逆向分析**：增加破解难度，保护核心算法\n" +
                        "- **商业用途**：为付费脚本提供基础保护\n" +
                        "- **防止篡改**：避免脚本被恶意修改后传播\n\n" +
                        "## 加密的局限性\n\n" +
                        "需要注意的是：\n\n" +
                        "- 没有绝对安全的加密方式\n" +
                        "- 加密会增加脚本执行开销，即浪费更多时间\n" +
                        "- 过度加密可能影响用户体验，如加载时间过长\n" +
                        "- 加密不能替代良好的代码设计\n\n"+
                        "\n\n\n\n\n\n\n\n"
        ));

        chapters.add(new TutorialChapter(
                "第二章：Lua字节码",
                "# Lua字节码基础\n\n" +
                        "## 什么是Lua字节码？\n\n" +
                        "Lua字节码是Lua源代码编译后的二进制格式，类似于Java的.class文件。\n\n" +
                        "## 字节码的特点\n\n" +
                        "- **体积更小**：相比源代码更紧凑\n" +
                        "- **加载更快**：跳过语法分析阶段\n" +
                        "- **轻度混淆**：不直接可读，但可以被反编译\n\n" +
                        "## 编译为字节码\n\n" +
                        "```lua\n" +
                        "-- lua实现使用loadstring编译代码\n" +
                        "local code = [[print('Hello World')]]\n" +
                        "local compiled = string.dump(loadstring(code))\n\n" +
                        "-- 执行字节码\n" +
                        "local func = load(compiled)\n" +
                        "func()\n" +
                        "```\n\n" +
                        "如以下lua代码:\n\n" +
                        "```lua\n" +
                        "a=\"请输入密码\"\n" +
                        "b=\"1284\"\n" +
                        "function right()\n" +
                        " d=\"成功\"\n" +
                        " print(d)\n" +
                        " gg.setRanges(gg.REGION_JAVA_HEAP)\n" +
                        "  gg.searchNumber(\"360;0;0;1;-1;1;2;2;0\", gg.TYPE_FLOAT, false, gg.SIGN_EQUAL, 0, -1)\n" +
                        "  gg.searchNumber(\"1\", gg.TYPE_FLOAT, false, gg.SIGN_EQUAL, 0, -1)\n" +
                        "  gg.getResults(14)\n" +
                        "  gg.editAll(\"1000\", gg.TYPE_FLOAT)\n" +
                        "  gg.searchNumber(\"1000\", gg.TYPE_FLOAT, false, gg.SIGN_EQUAL, 0, -1)\n" +
                        "  gg.getResults(14)\n" +
                        "  gg.editAll(\"1\", gg.TYPE_FLOAT)\n" +
                        "  gg.toast(\"开启成功\")\n" +
                        "end\n" +
                        "c=gg.prompt({a},{\"\"},{\"Text\"})\n" +
                        "if c[1]==b then\n" +
                        " right()\n" +
                        "else\n" +
                        " os.exit()\n" +
                        "end\n" +
                        "```\n\n" +
                        "编译后得到如下字节码（已转义）：\n\n" +
                        "```lua\n" +
                        "\027LuaR\001\004\004\004\b\025\194\141\n\026\n\001\005\029\b@@\194\136\b\194\141@\194\136%\b\194\136\006\194\141A\\a\194\141AK\194\136\194\141@d@\194\136\194\141\194\136\194\141\002\194\136@\194\136\194\141\194\136\001A\002\194\136@\194\136\029\194\136\002\b\194\136\194\141\006@A\\a\194\141BF\194\136@\024@\023\194\136\194\141\006A\029@\194\136\023\194\136\194\141\006\194\141B\\aC\029@\194\136\031\194\141\n\004\002a\004\020请输入密码\004\002b\004\0051284\004\006right\004\002c\004\003gg\004\\aprompt\004\001\004\005Text\003\194\191?\004\003os\004\005exit\001\003\017\\aC\b@@\194\136\006\194\141@F@\029@\001\006\194\141@\\aAF\194\136@G@\194\136\029@\001\006\194\141@\\a\194\141AA\194\136\001\194\136\194\141@\194\136B\001\194\136\006\194\141@\\aAB\002A\194\136\002\194\136\194\141\002\029@\194\136\003\006\194\141@\\a\194\141AA\003\194\136\194\141@\194\136B\001\194\136\006\194\141@\\aAB\002A\194\136\002\194\136\194\141\002\029@\194\136\003\006\194\141@\\a@CA\194\136\003\029@\001\006\194\141@\\a\194\141CA\004\194\136\194\141@\194\136B\001\029@\194\136\001\006\194\141@\\a\194\141AA\004\194\136\194\141@\194\136B\001\194\136\006\194\141@\\aAB\002A\194\136\002\194\136\194\141\002\029@\194\136\003\006\194\141@\\a@CA\194\136\003\029@\001\006\194\141@\\a\194\141CA\003\194\136\194\141@\194\136B\001\029@\194\136\001\006\194\141@\\a@DA\194\136\004\029@\001\031\194\136\147\004\002d\004\\a成功\004\006print\004\003gg\004\017setRanges\004\033REGION_JAVA_HEAP\004\023searchNumber\004!360;0;0;1;-1;1;2;2;0\004\rtYPE_FLOAT\004\rsIGN_EQUAL\003\003\194\191\004\0021\004\rgetResults\003,@\004\016editAll\004\0051000\004\006toast\004\017开启成功\001\001\001" +
                        "```\n\n" +
                        "## 注意事项\n\n" +
                        "字节码**不是**真正的加密，只能提供基础的混淆效果，干扰对代码的直接分析，但是可以容易的反编译。\n\n"
        ));


        chapters.add(new TutorialChapter(
                "第三章：字符串加密",
                "# 常用的加密技术\n\n"

        ));

        chapters.add(new TutorialChapter(
                "第四章：添加防御",
                "# 多层加密技术\n\n"

        ));

        chapters.add(new TutorialChapter(
                "第五章：lua实现脚本加密",
                "# 完整的加密脚本示例\n\n"

        ));

        chapters.add(new TutorialChapter(
                "第六章：制作加密工具",
                "# 增强安全性的技巧\n\n"

        ));

        chapters.add(new TutorialChapter(
                "第七章：总结",
                "# 加密脚本的最佳实践\n\n"
        ));
    }
}
