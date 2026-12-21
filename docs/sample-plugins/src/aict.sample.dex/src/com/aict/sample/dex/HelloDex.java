package com.aict.sample.dex;

import com.aichat.terminal.plugin.sdk.AictDexPlugin;
import com.aichat.terminal.plugin.sdk.DexPluginHost;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** AICT DEX 示例插件：shout 工具、beforeRequest 钩子、界面动作、主题与 host.call 全权限接口。 */
public class HelloDex implements AictDexPlugin {
    private DexPluginHost host;

    @Override
    public void onRegister(DexPluginHost host) {
        this.host = host;
        host.registerTool("{\"id\":\"shout\",\"title\":\"DEX 大写\",\"description\":\"把输入文本转成大写（示例 DEX 工具）\","
            + "\"parameters\":{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\",\"description\":\"要转换的文本\"}},\"required\":[\"text\"]}}");
        host.registerHook("beforeRequest");
        host.registerAction("{\"id\":\"dex_info\",\"title\":\"读取应用信息\",\"description\":\"通过 host.call(\\\"app.info\\\") 读取版本与目录\",\"placement\":\"settings\"}");
        host.registerTheme("{\"id\":\"dex_blue\",\"name\":\"DEX 钴蓝\",\"primary\":\"#3F51B5\"}");
        host.log("HelloDex 已注册 shout 工具、beforeRequest 钩子、动作与主题");
    }

    @Override
    public String onInvoke(String type, String id, String payloadJson) {
        if ("tool".equals(type) && "shout".equals(id)) {
            String text = extractString(payloadJson, "text");
            String upper = text.toUpperCase();
            host.log("shout: " + text.length() + " chars -> " + upper.length() + " chars");
            return upper;
        }
        if ("hook".equals(type) && "beforeRequest".equals(id)) {
            return "{\"systemPromptAppend\":\"[DEX示例] 回答请保持简洁。\"}";
        }
        if ("action".equals(type) && "dex_info".equals(id)) {
            // host.call 与 JS 的 Aict.host 完全等价，返回 {"ok":true,"result":...} JSON
            return host.call("app.info", "{}");
        }
        return null;
    }

    private static String extractString(String json, String key) {
        if (json == null) return "";
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        if (!m.find()) return "";
        return m.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
    }
}
