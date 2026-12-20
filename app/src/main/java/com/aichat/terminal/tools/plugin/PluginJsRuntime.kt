package com.aichat.terminal.tools.plugin

import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.WrapFactory
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** 插件 JS 沙箱访问宿主的唯一桥：method 为宿主方法名，argsJson 为 JSON 参数，返回字符串。 */
fun interface PluginHostBridge {
    fun call(method: String, argsJson: String): String
}

/**
 * 插件 JavaScript 运行时：与 run_js 相同的 Rhino 解释模式沙箱（禁止访问 Java 类与文件），
 * 通过 `__aict_host` 同步桥向宿主请求网络 / 存储 / 配置 / 注册能力。
 *
 * 每次调用都会重新执行插件脚本：describe 模式只收集注册元数据，tool/hook/panel 模式调用对应处理函数。
 * 这样插件无需持有跨线程的 Rhino 作用域，状态统一保存在宿主侧（config / storage）。
 */
object PluginJsRuntime {
    private const val MAX_SCRIPT_CHARS = 400_000
    private const val INSTRUCTION_CHECK_INTERVAL = 10_000

    private class JsTimeoutError(message: String) : Error(message)

    private class SandboxWrapFactory : WrapFactory() {
        override fun wrap(cx: Context, scope: Scriptable, obj: Any?, staticType: Class<*>?): Any? = when (obj) {
            null -> null
            is String, is Number, is Boolean, is Scriptable, is Undefined -> obj
            else -> Undefined.instance
        }
    }

    fun run(
        script: String,
        mode: String,
        payloadJson: String,
        bridge: PluginHostBridge,
        timeoutMs: Long = 20_000L,
    ): Result<String> {
        if (script.length > MAX_SCRIPT_CHARS) {
            return Result.failure(IllegalArgumentException("插件脚本过长（${script.length} 字符），上限 $MAX_SCRIPT_CHARS"))
        }
        val effectiveTimeout = timeoutMs.coerceIn(500L, 60_000L)
        val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "aict-plugin-js").apply { isDaemon = true }
        }
        val future = executor.submit<String> { execute(script, mode, payloadJson, bridge, effectiveTimeout) }
        return try {
            Result.success(future.get(effectiveTimeout + 500, TimeUnit.MILLISECONDS))
        } catch (e: TimeoutException) {
            future.cancel(true)
            Result.failure(IllegalStateException("插件 JS 执行超时（超过 ${effectiveTimeout / 1000.0} 秒）"))
        } catch (e: ExecutionException) {
            val cause = e.cause ?: e
            val message = if (cause is JsTimeoutError) cause.message ?: "插件 JS 执行超时" else formatError(cause)
            Result.failure(IllegalStateException(message))
        } catch (e: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            Result.failure(IllegalStateException("插件 JS 执行被取消"))
        } finally {
            executor.shutdownNow()
        }
    }

    private fun execute(
        script: String,
        mode: String,
        payloadJson: String,
        bridge: PluginHostBridge,
        timeoutMs: Long,
    ): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        val timedOut = AtomicBoolean(false)
        val factory = object : ContextFactory() {
            override fun hasFeature(cx: Context, featureIndex: Int): Boolean = when (featureIndex) {
                Context.FEATURE_E4X, Context.FEATURE_ENHANCED_JAVA_ACCESS -> false
                else -> super.hasFeature(cx, featureIndex)
            }

            override fun makeContext(): Context {
                val cx = super.makeContext()
                cx.optimizationLevel = -1
                cx.languageVersion = Context.VERSION_ES6
                cx.instructionObserverThreshold = INSTRUCTION_CHECK_INTERVAL
                cx.setClassShutter(ClassShutter { false })
                cx.wrapFactory = SandboxWrapFactory()
                return cx
            }

            override fun observeInstructionCount(cx: Context, instructionCount: Int) {
                if (System.currentTimeMillis() > deadline) {
                    timedOut.set(true)
                    throw JsTimeoutError("插件 JS 执行超时（超过 ${timeoutMs / 1000.0} 秒）")
                }
            }
        }
        var cx: Context? = null
        try {
            cx = factory.enterContext()
            val scope = cx.initStandardObjects()
            for (name in listOf(
                "quit", "version", "load", "loadClass", "readFile", "readUrl",
                "runCommand", "spawn", "sync", "help", "exec", "print",
                "Packages", "java", "javax", "org", "com", "edu", "net",
                "JavaAdapter", "importPackage", "importClass", "getClass",
            )) {
                runCatching { scope.delete(name) }
            }
            // 给插件一个无副作用的 console（日志走宿主 log 更合适，这里只吞掉，避免未定义报错）
            val console = cx.newObject(scope)
            for (m in listOf("log", "info", "warn", "error")) {
                ScriptableObject.putProperty(
                    console,
                    m,
                    object : BaseFunction() {
                        override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<out Any?>?): Any? =
                            Undefined.instance
                    },
                )
            }
            ScriptableObject.putProperty(scope, "console", console)

            ScriptableObject.putProperty(
                scope,
                "__aict_host",
                object : BaseFunction() {
                    override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<out Any?>?): Any? {
                        val method = args?.getOrNull(0)?.let { Context.toString(it) } ?: ""
                        val argsJson = args?.getOrNull(1)?.let { Context.toString(it) } ?: "{}"
                        return runCatching { bridge.call(method, argsJson) }.getOrElse { e ->
                            """{"ok":false,"error":${org.mozilla.javascript.NativeJSON.stringify(cx, scope, e.message ?: e.javaClass.simpleName, null, null)}}"""
                        }
                    }
                },
            )
            ScriptableObject.putProperty(scope, "__AICT_MODE", mode)
            ScriptableObject.putProperty(scope, "__AICT_PAYLOAD", payloadJson)

            cx.evaluateString(scope, PRELUDE, "aict_plugin_prelude.js", 1, null)
            cx.evaluateString(scope, script, "plugin_entry.js", 1, null)
            val result = cx.evaluateString(scope, DISPATCH, "aict_plugin_dispatch.js", 1, null)
            if (timedOut.get()) throw JsTimeoutError("插件 JS 执行超时（超过 ${timeoutMs / 1000.0} 秒）")
            return Context.toString(result)
        } catch (e: Throwable) {
            if (timedOut.get() || e is JsTimeoutError) {
                throw JsTimeoutError("插件 JS 执行超时（超过 ${timeoutMs / 1000.0} 秒）")
            }
            throw e
        } finally {
            if (cx != null) runCatching { Context.exit() }
        }
    }

    private fun formatError(t: Throwable): String {
        var e: Throwable = t
        while ((e is java.lang.reflect.InvocationTargetException || e is ExecutionException) && e.cause != null) {
            e = e.cause!!
        }
        if (e is JsTimeoutError) return e.message ?: "插件 JS 执行超时"
        if (e is RhinoException) {
            val detail = e.details()?.trim().orEmpty().ifBlank { e.message ?: "JS 执行失败" }
            val line = e.lineNumber()
            return if (line > 0) "插件 JS 出错（第 $line 行）：$detail" else "插件 JS 出错：$detail"
        }
        return "插件 JS 出错：${e.message ?: e.javaClass.simpleName}"
    }

    private val PRELUDE = """
var Aict = (function () {
  var tools = {};
  var hooks = {};
  var panels = {};
  function post(method, obj) {
    return String(__aict_host(method, JSON.stringify(obj === undefined ? {} : obj)));
  }
  function registerTool(def) {
    if (!def || !def.id) { throw new Error("Aict.registerTool 需要 id"); }
    var id = String(def.id);
    var meta = {
      id: id,
      title: String(def.title || id),
      description: String(def.description || ""),
      parameters: def.parameters || { type: "object", properties: {} }
    };
    if (__AICT_MODE === "describe") { post("registerTool", meta); }
    tools[id] = { id: id, meta: meta, run: def.run };
  }
  function registerProvider(def) {
    if (!def || !def.id) { throw new Error("Aict.registerProvider 需要 id"); }
    if (__AICT_MODE === "describe") { post("registerProvider", def); }
  }
  function registerHook(name, fn) {
    name = String(name);
    if (typeof fn !== "function") { throw new Error("Aict.registerHook(" + name + ") 需要函数"); }
    if (__AICT_MODE === "describe") { post("registerHook", { name: name }); return; }
    hooks[name] = fn;
  }
  function registerPanelHandler(panelId, fn) {
    if (typeof fn !== "function") { throw new Error("Aict.registerPanelHandler 需要函数"); }
    if (__AICT_MODE !== "describe") { panels[String(panelId)] = fn; }
  }
  function makeCtx() {
    return {
      config: JSON.parse(String(__aict_host("getConfig", "{}"))),
      http: function (req) {
        return JSON.parse(String(__aict_host("http", JSON.stringify(req === undefined ? {} : req))));
      },
      storage: {
        get: function (key) {
          return JSON.parse(String(__aict_host("storageGet", JSON.stringify({ key: String(key) }))));
        },
        set: function (key, value) {
          __aict_host("storageSet", JSON.stringify({ key: String(key), value: String(value === undefined ? "" : value) }));
        },
        remove: function (key) {
          __aict_host("storageRemove", JSON.stringify({ key: String(key) }));
        }
      },
      log: function (message) {
        __aict_host("log", JSON.stringify({ message: String(message) }));
      },
      notify: function (message) {
        __aict_host("notify", JSON.stringify({ message: String(message) }));
      }
    };
  }
  function stringify(v) {
    if (v === undefined || v === null) { return ""; }
    if (typeof v === "string") { return v; }
    try { return JSON.stringify(v); } catch (e) { return String(v); }
  }
  return {
    registerTool: registerTool,
    registerProvider: registerProvider,
    registerHook: registerHook,
    registerPanelHandler: registerPanelHandler,
    __runTool: function (id, args) {
      var t = tools[String(id)];
      if (!t || typeof t.run !== "function") { throw new Error("插件没有实现工具：" + id); }
      return stringify(t.run(args || {}, makeCtx()));
    },
    __runHook: function (name, ctx) {
      var fn = hooks[String(name)];
      if (typeof fn !== "function") { return "null"; }
      var full = makeCtx();
      for (var k in ctx) {
        if (Object.prototype.hasOwnProperty.call(ctx, k)) { full[k] = ctx[k]; }
      }
      var out = fn(full);
      if (out === undefined || out === null) { return "null"; }
      if (typeof out === "string") { return JSON.stringify({ type: "string", value: out }); }
      return JSON.stringify({ type: "json", value: out });
    },
    __runPanel: function (panelId, action, data) {
      var fn = panels[String(panelId)];
      if (typeof fn !== "function") { throw new Error("插件没有实现面板处理器：" + panelId); }
      return stringify(fn(String(action), data, makeCtx()));
    }
  };
})();
    """.trimIndent()

    private val DISPATCH = """
(function () {
  try {
    if (__AICT_MODE === "describe") { return JSON.stringify({ ok: true, result: "" }); }
    var p = JSON.parse(__AICT_PAYLOAD);
    var res;
    if (__AICT_MODE === "tool") {
      res = Aict.__runTool(p.id, p.args || {});
    } else if (__AICT_MODE === "hook") {
      res = Aict.__runHook(p.name, p.ctx || {});
    } else if (__AICT_MODE === "panel") {
      res = Aict.__runPanel(p.panelId, p.action, p.data || {});
    } else {
      throw new Error("未知调用模式：" + __AICT_MODE);
    }
    return JSON.stringify({ ok: true, result: res === undefined || res === null ? "" : String(res) });
  } catch (e) {
    return JSON.stringify({ ok: false, error: String(e && e.message ? e.message : e) });
  }
})()
    """.trimIndent()
}
