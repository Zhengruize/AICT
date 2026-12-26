package com.aichat.terminal.plugin.sdk;

/**
 * AICT DEX 插件入口接口。
 *
 * <p>插件作者将实现该接口的类编译为 .class，再用 Android SDK build-tools 的 d8 转为 classes.dex，
 * 与 plugin.json 一起打包为 zip 即可安装。应用使用 DexClassLoader 加载 {@code plugin.json} 中
 * {@code entry} 指定的类。</p>
 *
 * <p>运行环境：插件代码运行在应用进程内，拥有与宿主相同的进程权限，因此只应安装可信来源的 DEX 插件。</p>
 */
public interface AictDexPlugin {
    /**
     * 插件加载时调用：通过 host 注册工具、提供商预设、工作流钩子等。
     * 该方法在插件启用时调用一次；插件被禁用或卸载时不会自动回收静态状态。
     */
    void onRegister(DexPluginHost host);

    /**
     * 调用插件注册的能力。
     *
     * @param type        {@code "tool"}、{@code "hook"}、{@code "panel"}、{@code "protocol"}、
     *                    {@code "action"}、{@code "category"} 或 {@code "ipc"}（V6 插件间通信通道）
     * @param id          tool/preset 的 id；hook 名称；panel 时为 {@code panelId + "/" + action}；
     *                    ipc 时为通道名
     * @param payloadJson JSON 字符串：tool/IPC 为参数对象，hook 为上下文对象，panel 为面板数据
     * @return 结果文本（tool）或 JSON 字符串（hook/panel）；无返回值时返回 null
     * @throws Exception 执行失败时抛出，宿主会将其转换为工具错误
     */
    String onInvoke(String type, String id, String payloadJson) throws Exception;

    /** 插件被禁用或卸载时调用，可用于清理资源。 */
    default void onUnload() {
    }
}
