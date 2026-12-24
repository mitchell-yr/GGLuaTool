package mituran.gglua.tool.cppstudio;

/** User-facing reminders that must accompany a compiled or injected module. */
final class CppRunNotices {
    static final String REINJECT = "源码或产物变更后，请重新注入并安装新的目标包。";
    static final String RESTART = "安装后请强制停止并重新启动目标应用，新模块库才会生效；"
            + "已运行进程不会热替换模块库。";
    static final String INJECTION_RUNTIME = "安装新包后请强制停止并重新启动目标应用，新模块库才会生效；"
            + "仅返回后台或重新展开悬浮窗不会加载新库，已运行进程不支持热替换。";

    private CppRunNotices() {}

    static String afterCompile(String moduleName) {
        return "产物已保存 · " + moduleName + "\n" + REINJECT + "\n" + RESTART + "\n";
    }

    static String afterInjection() {
        return INJECTION_RUNTIME;
    }
}
