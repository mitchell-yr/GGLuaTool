package mituran.gglua.tool.cppstudio;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CppRunNoticesTest {
    @Test public void compileNoticeRequiresReinjectionAndColdRestart() {
        String notice = CppRunNotices.afterCompile("验收模块");
        assertTrue(notice.contains("验收模块"));
        assertTrue(notice.contains("重新注入"));
        assertTrue(notice.contains("强制停止"));
        assertTrue(notice.contains("重新启动目标应用"));
        assertTrue(notice.contains("不会热替换"));
        assertTrue(notice.contains("新模块库才会生效"));
        assertFalse(notice.contains("自动热更新"));
    }

    @Test public void injectionNoticeDoesNotPromiseBackgroundReload() {
        String notice = CppRunNotices.afterInjection();
        assertTrue(notice.contains("强制停止"));
        assertTrue(notice.contains("重新启动目标应用"));
        assertTrue(notice.contains("仅返回后台或重新展开悬浮窗不会加载新库"));
        assertTrue(notice.contains("不支持热替换"));
    }
}
