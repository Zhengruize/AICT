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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** 插件 JS 沙箱访问宿主的唯一桥：method 为宿主方法名，argsJson 为 JSON 参数，返回字符串。 */
fun interface PluginHostBridge {
    fun call(method: String, argsJson: String): String
}

/**
 * 插件 JavaScript 运行时（Rhino 解释模式）。
 *
 * - 默认沙箱模式：禁止 Java 类访问，只暴露宿主注入的 AICT API（兼容别名 Aict）。
 * - `allowJava = true`（插件声明 `java` 权限或 `*` 且用户未关闭）：移除 ClassShutter 与 WrapFactory 限制，
 *   脚本可直接使用 `java` / `Packages` / `__aict_app` / `__aict_android_context` 等 Java 对象；
 *   指令计数超时仍然生效，但阻塞式 Java 调用无法被中断。
 *
 * 每次调用都会重新执行插件脚本：describe 只收集注册元数据，tool/hook/panel/protocol/action 模式调用对应处理函数。
 */
object PluginJsRuntime {
    private const val MAX_SCRIPT_CHARS = 400_000
    private const val INSTRUCTION_CHECK_INTERVAL = 10_000

    private class JsTimeoutError(message: String) : Error(message)

    /**
     * JS 执行超时控制：普通执行按墙钟计时；阻塞在宿主调用（例如 ui.ask 等待用户回答）期间暂停计时，
     * 调用返回后重新给予完整执行预算，避免用户思考时间耗尽 JS 超时。
     */
    private class ExecutionControl(private val timeoutMs: Long) {
        val deadline = AtomicLong(System.currentTimeMillis() + timeoutMs)
        val hostBusy = AtomicInteger(0)

        fun enterHost() { hostBusy.incrementAndGet() }
        fun exitHost() {
            deadline.set(System.currentTimeMillis() + timeoutMs)
            hostBusy.decrementAndGet()
        }
        fun expired(): Boolean = hostBusy.get() == 0 && System.currentTimeMillis() > deadline.get() + 300
    }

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
        allowJava: Boolean = false,
        javaObjects: Map<String, Any> = emptyMap(),
    ): Result<String> {
        if (script.length > MAX_SCRIPT_CHARS) {
            return Result.failure(IllegalArgumentException("插件脚本过长（${script.length} 字符），上限 $MAX_SCRIPT_CHARS"))
        }
        val effectiveTimeout = timeoutMs.coerceIn(500L, 120_000L)
        val control = ExecutionControl(effectiveTimeout)
        val timedBridge = PluginHostBridge { method, argsJson ->
            control.enterHost()
            try {
                bridge.call(method, argsJson)
            } finally {
                control.exitHost()
            }
        }
        val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "aict-plugin-js").apply { isDaemon = true }
        }
        val future = executor.submit<String> { execute(script, mode, payloadJson, timedBridge, effectiveTimeout, allowJava, javaObjects, control) }
        return try {
            var done: Result<String>? = null
            while (done == null) {
                try {
                    done = Result.success(future.get(100, TimeUnit.MILLISECONDS))
                } catch (e: TimeoutException) {
                    if (control.expired()) {
                        future.cancel(true)
                        done = Result.failure(IllegalStateException("插件 JS 执行超时（超过 ${effectiveTimeout / 1000.0} 秒）"))
                    }
                }
            }
            done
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
        allowJava: Boolean,
        javaObjects: Map<String, Any>,
        control: ExecutionControl,
    ): String {
        val timedOut = AtomicBoolean(false)
        val factory = object : ContextFactory() {
            override fun hasFeature(cx: Context, featureIndex: Int): Boolean = when (featureIndex) {
                Context.FEATURE_E4X -> false
                // 不启用 FEATURE_ENHANCED_JAVA_ACCESS：普通 Java 互操作即可访问公开类/方法，
                // 增强模式会在 JDK 强封装下反射访问 java.lang 私有成员而报错。
                Context.FEATURE_ENHANCED_JAVA_ACCESS -> false
                else -> super.hasFeature(cx, featureIndex)
            }

            override fun makeContext(): Context {
                val cx = super.makeContext()
                cx.optimizationLevel = -1
                cx.languageVersion = Context.VERSION_ES6
                cx.instructionObserverThreshold = INSTRUCTION_CHECK_INTERVAL
                if (!allowJava) {
                    cx.setClassShutter(ClassShutter { false })
                    cx.wrapFactory = SandboxWrapFactory()
                }
                return cx
            }

            override fun observeInstructionCount(cx: Context, instructionCount: Int) {
                if (control.expired()) {
                    timedOut.set(true)
                    throw JsTimeoutError("插件 JS 执行超时（超过 ${timeoutMs / 1000.0} 秒）")
                }
            }
        }
        var cx: Context? = null
        try {
            cx = factory.enterContext()
            val scope = cx.initStandardObjects()
            if (!allowJava) {
                for (name in listOf(
                    "quit", "version", "load", "loadClass", "readFile", "readUrl",
                    "runCommand", "spawn", "sync", "help", "exec", "print",
                    "Packages", "java", "javax", "org", "com", "edu", "net",
                    "JavaAdapter", "importPackage", "importClass", "getClass",
                )) {
                    runCatching { scope.delete(name) }
                }
            } else {
                for ((name, obj) in javaObjects) {
                    runCatching {
                        ScriptableObject.putProperty(scope, name, Context.javaToJS(obj, scope))
                    }
                }
            }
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
                            val msg = org.mozilla.javascript.NativeJSON.stringify(
                                cx, scope, e.message ?: e.javaClass.simpleName, null, null,
                            )
                            """{"ok":false,"error":$msg}"""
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
var AICT = (function () {
  var tools = {};
  var hooks = {};
  var panels = {};
  var protocols = {};
  var actions = {};
  var themes = {};
  var categories = {};

  function post(method, obj) {
    return String(__aict_host(method, JSON.stringify(obj === undefined ? {} : obj)));
  }
  function parseHost(raw) {
    var r;
    try { r = JSON.parse(String(raw)); } catch (e) { throw new Error("宿主返回无法解析：" + String(raw).slice(0, 200)); }
    if (!r || r.ok !== true) { throw new Error((r && r.error) ? r.error : "宿主调用失败"); }
    return r.result;
  }
  function host(method, args) {
    return parseHost(__aict_host("host", JSON.stringify({ method: method, args: args === undefined ? {} : args })));
  }

  function callUiAsk(question, options, opts) {
    if (question && typeof question === "object") { return host("ui.ask", question); }
    var req = { question: String(question === undefined || question === null ? "" : question) };
    if (options !== undefined && options !== null) { req.options = options; }
    if (opts && typeof opts === "object") {
      for (var k in opts) {
        if (Object.prototype.hasOwnProperty.call(opts, k)) { req[k] = opts[k]; }
      }
    }
    return host("ui.ask", req);
  }

  function registerTool(def) {
    if (!def || !def.id) { throw new Error("AICT.registerTool 需要 id"); }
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
    if (!def || !def.id) { throw new Error("AICT.registerProvider 需要 id"); }
    if (__AICT_MODE === "describe") { post("registerProvider", def); }
  }
  function registerHook(name, fn) {
    name = String(name);
    if (typeof fn !== "function") { throw new Error("AICT.registerHook(" + name + ") 需要函数"); }
    if (__AICT_MODE === "describe") { post("registerHook", { name: name }); return; }
    hooks[name] = fn;
  }
  function registerPanelHandler(panelId, fn) {
    if (typeof fn !== "function") { throw new Error("AICT.registerPanelHandler 需要函数"); }
    if (__AICT_MODE !== "describe") { panels[String(panelId)] = fn; }
  }
  function registerProtocol(def) {
    if (!def || !def.id) { throw new Error("AICT.registerProtocol 需要 id"); }
    var id = String(def.id);
    if (__AICT_MODE === "describe") {
      post("registerProtocol", { id: id, name: String(def.name || id), description: String(def.description || "") });
    }
    protocols[id] = def;
  }
  function registerAction(def) {
    if (!def || !def.id) { throw new Error("AICT.registerAction 需要 id"); }
    var id = String(def.id);
    if (__AICT_MODE === "describe") {
      post("registerAction", {
        id: id,
        title: String(def.title || id),
        description: String(def.description || ""),
        placement: String(def.placement || "settings")
      });
    }
    actions[id] = def;
  }
  function registerTheme(def) {
    if (!def || !def.id) { throw new Error("AICT.registerTheme 需要 id"); }
    if (__AICT_MODE === "describe") {
      post("registerTheme", {
        id: String(def.id),
        name: String(def.name || def.id),
        primary: String(def.primary || ""),
        secondary: String(def.secondary || ""),
        background: String(def.background || "")
      });
    }
    themes[String(def.id)] = def;
  }

  function registerCategory(def) {
    if (!def || !def.id) { throw new Error("AICT.registerCategory 需要 id"); }
    var id = String(def.id);
    var entries = [];
    if (def.entries && def.entries.length) {
      for (var i = 0; i < def.entries.length && i < 50; i++) {
        var e = def.entries[i];
        if (typeof e === "string") {
          entries.push({ id: e, title: e, subtitle: "", description: "", badge: "" });
        } else if (e && typeof e === "object") {
          var eid = String(e.id || e.title || ("entry" + (i + 1)));
          entries.push({
            id: eid,
            title: String(e.title || eid),
            subtitle: String(e.subtitle || ""),
            description: String(e.description || ""),
            badge: String(e.badge || "")
          });
        }
      }
    }
    if (__AICT_MODE === "describe") {
      post("registerCategory", {
        id: id,
        title: String(def.title || id),
        subtitle: String(def.subtitle || ""),
        description: String(def.description || ""),
        panel: String(def.panel || def.panelId || ""),
        entries: entries
      });
    }
    categories[id] = def;
  }

  function makeCtx() {
    var cfg = JSON.parse(String(__aict_host("getConfig", "{}")));
    var api = {};
    api.config = cfg;
    api.http = function (req) {
      return JSON.parse(String(__aict_host("http", JSON.stringify(req === undefined ? {} : req))));
    };
    api.storage = {
      get: function (key) { return JSON.parse(String(__aict_host("storageGet", JSON.stringify({ key: String(key) })))); },
      set: function (key, value) {
        __aict_host("storageSet", JSON.stringify({ key: String(key), value: String(value === undefined ? "" : value) }));
      },
      remove: function (key) { __aict_host("storageRemove", JSON.stringify({ key: String(key) })); }
    };
    api.log = function (message) { __aict_host("log", JSON.stringify({ message: String(message) })); };
    api.notify = function (message) { __aict_host("notify", JSON.stringify({ message: String(message) })); };
    api.host = host;
    api.app = { info: function () { return host("app.info", {}); } };
    api.settings = {
      get: function () { return host("settings.get", {}); },
      update: function (patch) { return host("settings.update", patch || {}); }
    };
    api.providers = {
      list: function () { return host("providers.list", {}); },
      add: function (p) { return host("providers.add", p || {}); },
      update: function (p) { return host("providers.update", p || {}); },
      remove: function (id) { return host("providers.remove", { id: String(id) }); },
      setApiKey: function (id, key) { return host("providers.setApiKey", { id: String(id), key: String(key) }); },
      getApiKey: function (id) { return host("providers.getApiKey", { id: String(id) }); },
      setCurrent: function (providerId, modelId) {
        return host("providers.setCurrent", { providerId: String(providerId), modelId: String(modelId) });
      }
    };
    api.search = {
      list: function () { return host("search.list", {}); },
      add: function (p) { return host("search.add", p || {}); },
      update: function (p) { return host("search.update", p || {}); },
      remove: function (id) { return host("search.remove", { id: String(id) }); },
      setApiKey: function (id, key) { return host("search.setApiKey", { id: String(id), key: String(key) }); },
      setCurrent: function (id) { return host("search.setCurrent", { id: String(id) }); }
    };
    api.sessions = {
      list: function () { return host("sessions.list", {}); },
      get: function (id) { return host("sessions.get", { id: String(id) }); },
      create: function (s) { return host("sessions.create", s || {}); },
      update: function (s) { return host("sessions.update", s || {}); },
      remove: function (id) { return host("sessions.remove", { id: String(id) }); }
    };
    api.tools = {
      list: function () { return host("tools.list", {}); },
      call: function (name, args) { return host("tools.call", { name: String(name), arguments: args || {} }); }
    };
    api.files = {
      read: function (path) { return host("files.read", { path: String(path) }); },
      write: function (path, content) { return host("files.write", { path: String(path), content: String(content) }); },
      append: function (path, content) { return host("files.append", { path: String(path), content: String(content) }); },
      readBase64: function (path) { return host("files.readBase64", { path: String(path) }); },
      writeBase64: function (path, base64) { return host("files.writeBase64", { path: String(path), base64: String(base64) }); },
      exists: function (path) { return host("files.exists", { path: String(path) }); },
      list: function (path) { return host("files.list", { path: String(path === undefined ? "." : path) }); },
      delete: function (path) { return host("files.delete", { path: String(path) }); },
      mkdirs: function (path) { return host("files.mkdirs", { path: String(path) }); },
      stat: function (path) { return host("files.stat", { path: String(path) }); }
    };
    api.ui = {
      notify: function (message) { return host("ui.notify", { message: String(message) }); },
      setThemeColor: function (hex) { return host("ui.setThemeColor", { color: String(hex) }); },
      dialog: function (spec) { return host("ui.dialog", spec === undefined || spec === null ? {} : spec); },
      ask: callUiAsk
    };
    return api;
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
    on: registerHook,
    registerPanelHandler: registerPanelHandler,
    registerProtocol: registerProtocol,
    registerAction: registerAction,
    registerTheme: registerTheme,
    registerCategory: registerCategory,
    host: host,
    app: { info: function () { return host("app.info", {}); } },
    settings: { get: function () { return host("settings.get", {}); }, update: function (p) { return host("settings.update", p || {}); } },
    files: {
      read: function (p) { return host("files.read", { path: String(p) }); },
      write: function (p, c) { return host("files.write", { path: String(p), content: String(c) }); },
      exists: function (p) { return host("files.exists", { path: String(p) }); },
      list: function (p) { return host("files.list", { path: String(p === undefined ? "." : p) }); },
      delete: function (p) { return host("files.delete", { path: String(p) }); },
      mkdirs: function (p) { return host("files.mkdirs", { path: String(p) }); }
    },
    ui: {
      notify: function (message) { return host("ui.notify", { message: String(message) }); },
      setThemeColor: function (hex) { return host("ui.setThemeColor", { color: String(hex) }); },
      dialog: function (spec) { return host("ui.dialog", spec === undefined || spec === null ? {} : spec); },
      ask: callUiAsk
    },
    __makeCtx: makeCtx,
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
    },
    __runProtocol: function (protocolId, action, data) {
      var p = protocols[String(protocolId)];
      if (!p) { throw new Error("插件没有注册协议：" + protocolId); }
      var api = makeCtx();
      var out;
      if (action === "build") {
        if (typeof p.buildRequest !== "function") { throw new Error("协议缺少 buildRequest"); }
        out = p.buildRequest(data, api);
      } else if (action === "event") {
        if (typeof p.onEvent !== "function") { throw new Error("协议缺少 onEvent"); }
        out = p.onEvent(data.event, data.state || {}, api);
      } else if (action === "response") {
        if (typeof p.onResponse !== "function") { throw new Error("协议缺少 onResponse"); }
        out = p.onResponse(data.body, data.state || {}, api);
      } else {
        throw new Error("未知协议动作：" + action);
      }
      return stringify(out);
    },
    __runAction: function (id, ctx) {
      var a = actions[String(id)];
      if (!a || typeof a.run !== "function") { throw new Error("插件没有实现动作：" + id); }
      var full = makeCtx();
      for (var k in ctx) {
        if (Object.prototype.hasOwnProperty.call(ctx, k)) { full[k] = ctx[k]; }
      }
      return stringify(a.run(full));
    },
    __runCategory: function (categoryId, entryId, data) {
      var c = categories[String(categoryId)];
      if (!c) { throw new Error("插件没有注册分类：" + categoryId); }
      var fn = c.onEntry || c.onAction || c.handler;
      if (typeof fn !== "function") { return ""; }
      var full = makeCtx();
      for (var k in data) {
        if (Object.prototype.hasOwnProperty.call(data, k)) { full[k] = data[k]; }
      }
      var out = fn(String(entryId), full);
      if (out === undefined || out === null) { return ""; }
      return stringify(out);
    }
  };
})();
// 兼容旧插件：Aict 作为 AICT 的别名继续可用
var Aict = AICT;
    """.trimIndent()

    private val DISPATCH = """
(function () {
  try {
    if (__AICT_MODE === "describe") { return JSON.stringify({ ok: true, result: "" }); }
    var p = JSON.parse(__AICT_PAYLOAD);
    var res;
    if (__AICT_MODE === "tool") {
      res = AICT.__runTool(p.id, p.args || {});
    } else if (__AICT_MODE === "hook") {
      res = AICT.__runHook(p.name, p.ctx || {});
    } else if (__AICT_MODE === "panel") {
      res = AICT.__runPanel(p.panelId, p.action, p.data || {});
    } else if (__AICT_MODE === "protocol") {
      res = AICT.__runProtocol(p.protocolId, p.action, p.data || {});
    } else if (__AICT_MODE === "action") {
      res = AICT.__runAction(p.id, p.ctx || {});
    } else if (__AICT_MODE === "category") {
      res = AICT.__runCategory(p.categoryId, p.entryId, p.data || {});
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
