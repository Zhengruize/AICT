// AICT 插件示例：文字工具箱
// 注意：脚本在每次工具/钩子/面板调用时都会重新执行，不要在顶层保存跨调用状态；请用 ctx.storage。

AICT.registerTool({
  id: "word_count",
  title: "字数统计",
  description: "统计一段文本的字符数、去空白字符数、单词数与行数；适合需要精确字数统计的场景。",
  parameters: {
    type: "object",
    properties: {
      text: { type: "string", description: "要统计的文本" }
    },
    required: ["text"]
  },
  run: function (args, ctx) {
    var text = String(args.text == null ? "" : args.text);
    var words = (text.match(/[A-Za-z0-9_]+|[\u4e00-\u9fff]/g) || []).length;
    ctx.storage.set("last_text", text.slice(0, 200));
    return {
      chars: text.length,
      nonWhitespace: text.replace(/\s/g, "").length,
      words: words,
      lines: text.length === 0 ? 0 : text.split(/\r?\n/).length,
      mode: String(ctx.config.mode || "简洁")
    };
  }
});

AICT.registerTool({
  id: "text_transform",
  title: "文本转换",
  description: "按参数转换文本：op 支持 upper（大写）、lower（小写）、reverse（反转）、trim（去首尾空白）；不传 op 时按插件配置决定。",
  parameters: {
    type: "object",
    properties: {
      text: { type: "string", description: "原文本" },
      op: { type: "string", enum: ["upper", "lower", "reverse", "trim"], description: "转换方式" }
    },
    required: ["text"]
  },
  run: function (args, ctx) {
    var text = String(args.text == null ? "" : args.text);
    var op = String(args.op || "");
    if (!op) {
      op = (ctx.config.upper === true || ctx.config.upper === "true") ? "upper" : "trim";
    }
    if (op === "upper") return text.toUpperCase();
    if (op === "lower") return text.toLowerCase();
    if (op === "reverse") return text.split("").reverse().join("");
    if (op === "trim") return text.trim();
    throw new Error("不支持的转换方式：" + op);
  }
});

AICT.registerHook("beforeRequest", function (ctx) {
  var prefix = String(ctx.config.prefix || "").trim();
  if (!prefix) return null;
  return { systemPromptAppend: prefix + "（插件工作模式：" + String(ctx.config.mode || "简洁") + "）" };
});

AICT.registerHook("afterTool", function (ctx) {
  if (ctx.tool && ctx.tool.indexOf("_word_count") >= 0) {
    return { result: String(ctx.result) + "\n[文字工具箱] 统计结果已记录到插件面板。" };
  }
  return null;
});

AICT.registerPanelHandler("stats", function (action, data, ctx) {
  if (action === "get_last") {
    return {
      last: ctx.storage.get("last_text") || "",
      prefix: String(ctx.config.prefix || ""),
      mode: String(ctx.config.mode || "简洁")
    };
  }
  if (action === "clear") {
    ctx.storage.remove("last_text");
    return { cleared: true };
  }
  return { error: "未知操作：" + action };
});


// V4 示例：聊天输入栏动作按钮（placement: "chat" 显示在对话输入栏上方；其它值显示在插件详情）
AICT.registerAction({
  id: "cheatsheet",
  title: "字数小抄",
  description: "在聊天栏显示一个快捷按钮，点击后提示 word_count / text_transform 的用法",
  placement: "chat",
  run: function (ctx) {
    ctx.notify("文字工具箱：让模型调用 word_count 统计字数，或调用 text_transform 转换大小写/反转文本");
    return "文字工具箱动作已执行";
  }
});

// V4 示例：主题预设（插件详情页可一键应用主色到应用主题）
AICT.registerTheme({
  id: "toolbox_indigo",
  name: "工具靛蓝",
  primary: "#3949AB",
  secondary: "#5C6BC0",
  background: "#F5F6FF"
});
