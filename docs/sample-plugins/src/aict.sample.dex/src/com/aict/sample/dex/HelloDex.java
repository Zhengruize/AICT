package com.aict.sample.dex;

import com.aichat.terminal.plugin.sdk.AictDexPlugin;
import com.aichat.terminal.plugin.sdk.DexPluginHost;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** AICT DEX 示例插件：shout 工具 + beforeRequest 提示词钩子。 */
public class HelloDex implements AictDexPlugin {
    private DexPluginHost host;

    @Override
    public void onRegister(DexPluginHost host) {
        this.host = host;
        host.registerTool("{\"id\":\"shout\",\"title\":\"DEX 大写\",\"description\":\"把输入文本转成大写（示例 DEX 工具）\","
            + "\"parameters\":{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\",\"description\":\"要转换的文本\"}},\"required\":[\"text\"]}}");
        host.registerHook("beforeRequest");
        host.log("HelloDex 已注册 shout 工具与 beforeRequest 钩子");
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
        return null;
    }

    private static String extractString(String json, String key) {
        if (json == null) return "";
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        if (!m.find()) return "";
        return m.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
    }
}
