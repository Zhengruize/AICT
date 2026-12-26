package com.aichat.terminal.plugin.sdk;

/**
 * DEX 插件注册与宿主能力接口。所有 JSON 均为 UTF-8 字符串。
 */
public interface DexPluginHost {
    /**
     * 注册工具。metaJson 示例：
     * {"id":"word_count","title":"字数统计","description":"统计文本","parameters":{"type":"object","properties":{...},"required":[...]}}
     */
    void registerTool(String metaJson);

    /**
     * 注册提供商预设。metaJson 示例：
     * {"id":"myapi","name":"我的 API","protocol":"openai-chat","baseUrl":"https://api.example.com/v1",
     *  "models":[{"id":"my-model","name":"My Model","vision":false,"reasoning":false}]}
     */
    void registerProvider(String metaJson);

    /** 声明启用了工作流钩子：beforeRequest 或 afterTool。 */
    void registerHook(String name);

    /** 读取插件配置（plugin.json settings 表单保存的值，按字段类型转换为 JSON 对象）。 */
    String getConfig();

    /** 读取插件私有存储，键不存在返回 null。 */
    String getStorage(String key);

    /** 写入插件私有存储（值按字符串保存）。 */
    void setStorage(String key, String value);

    /** 删除插件私有存储。 */
    void removeStorage(String key);

    /**
     * 发起同步 HTTP 请求（仅限 plugin.json 中 networkDomains 声明的域名）。
     * requestJson：{"url":"https://...","method":"GET|POST|PUT|PATCH|DELETE","headers":{...},"body":"...","timeoutMs":10000}
     * 返回：{"ok":true,"status":200,"body":"...","headers":{...}} 或 {"ok":false,"error":"..."}
     */
    String http(String requestJson);

    /** 写一条插件日志（显示在插件详情页）。 */
    void log(String message);

    /** 在界面弹出提示消息。 */
    void notify(String message);

    // ---------------- V4 全权限 / 全组件接口（默认实现保证旧插件二进制兼容） ----------------

    /**
     * 调用宿主通用 API（与 JS 的 Aict.host(method, args) 相同，返回 {"ok":true,"result":...} JSON 信封）。
     * 可用方法见插件开发文档：app.info / settings.get / settings.update / providers.* / search.* /
     * sessions.* / tools.* / files.* / ui.* 等；具体可用性受插件权限矩阵控制。
     */
    default String call(String method, String argsJson) {
        return "{\"ok\":false,\"error\":\"host.call 不可用\"}";
    }

    /** 注册自定义协议（metaJson：{"id","name","description"}），之后 onInvoke("protocol","id/action",payload) 被调用。 */
    default void registerProtocol(String metaJson) {
    }

    /** 注册界面动作（metaJson：{"id","title","description","placement":"chat|settings"}）。 */
    default void registerAction(String metaJson) {
    }

    /** 注册主题预设（metaJson：{"id","name","primary":"#RRGGBB","secondary":"","background":""}）。 */
    default void registerTheme(String metaJson) {
    }

    /**
     * 注册「提供商」页的自定义分类（metaJson：{"id","title","subtitle","description","panel",
     * "entries":[{"id","title","subtitle","description","badge"}]}）。
     * 点击条目时宿主调用 onInvoke("category", "分类id/条目id", payloadJson)。
     */
    default void registerCategory(String metaJson) {
    }

    // ---------------- V6 插件间通信接口（默认实现保证旧插件二进制兼容） ----------------

    /**
     * 声明导出的插件间通信通道名（须与 plugin.json 的 provides 一致）。
     * 宿主随后会以 onInvoke("ipc", channel, payloadJson) 调用该通道。
     */
    default void registerIpcChannel(String name) {
    }

    /**
     * 声明订阅的自定义插件间通信事件名（宿主保留 on* 事件无需此声明）。
     * 宿主随后会以 onInvoke("hook", event, payloadJson) 投递该事件。
     */
    default void registerIpcEvent(String name) {
    }

    /** 广播自定义事件给订阅的其它插件（返回 {"ok":true,...} 信封）。 */
    default String emit(String event, String payloadJson) {
        return "{\"ok\":false,\"error\":\"emit 不可用\"}";
    }

    /** 点对点调用目标插件导出的具名通道（返回 {"ok":true,"result":...} 信封）。 */
    default String callPlugin(String pluginId, String channel, String argsJson) {
        return "{\"ok\":false,\"error\":\"callPlugin 不可用\"}";
    }
}
