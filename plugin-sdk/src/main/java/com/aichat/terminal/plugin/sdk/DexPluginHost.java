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
}
