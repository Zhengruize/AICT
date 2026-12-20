// 示例：注册一个 OpenAI Chat 兼容的提供商预设。
// 安装并启用后，它会出现在「提供商」页，可在那里填写 API Key 与修改 Base URL / 模型。
Aict.registerProvider({
  id: "siliconflow",
  name: "示例 · 硅基流动兼容",
  protocol: "openai-chat",
  baseUrl: "https://api.siliconflow.cn/v1",
  models: [
    {
      id: "deepseek-ai/DeepSeek-V3",
      name: "DeepSeek V3（示例）",
      reasoning: false,
      contextWindow: 65536
    },
    {
      id: "Qwen/Qwen2.5-72B-Instruct",
      name: "Qwen2.5 72B（示例）",
      reasoning: false,
      contextWindow: 32768
    }
  ]
});
