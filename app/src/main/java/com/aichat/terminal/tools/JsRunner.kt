package com.aichat.terminal.tools

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Function
import org.mozilla.javascript.NativeJSON
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.WrapFactory
import java.util.Collections
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * `run_js` 工具的执行器：内置 Rhino JavaScript 引擎（解释模式），供模型做数值计算 / 数据处理。
 *
 * 隔离与限制：
 * - 禁止访问任何 Java 类（ClassShutter 全部拒绝，WrapFactory 不向脚本暴露 Java 对象）
 * - 无法访问网络、文件或系统能力
 * - 单次执行默认 10 秒超时（指令计数观察器 + 外层超时双保险）
 * - 输出上限 8000 字符，代码上限 20000 字符
 */
/**
 * run_js 内的 SDK 桥：tool 为工具名（draw-svg / draw-chart / draw-flow / draft / read_draft /
 * edit_draft / add_assets / reply），paramsJson 为参数对象 JSON，返回值必须是 JSON：
 * {"ok":true,"result":"工具返回的结果文本"} 或 {"ok":false,"error":"错误信息"}。
 * 应用侧通过它把对 SDK 的调用转成与直接调用工具完全相同的执行路径。
 */
fun interface JsToolBridge {
    fun call(toolName: String, paramsJson: String): String
}

object JsRunner {
    const val DEFAULT_TIMEOUT_MS = 10_000L

    /** run_js 内允许通过 SDK 调用的工具（与直接工具调用共用同一套实现与素材编号） */
    val SDK_TOOL_NAMES: Set<String> = setOf(
        "draw-svg", "draw-chart", "draw-flow",
        "draft", "read_draft", "edit_draft", "add_assets", "reply",
        "ask_user",
        "recall_context",
    )
    private const val MAX_CODE_CHARS = 20_000
    private const val MAX_OUTPUT_CHARS = 8_000
    private const val INSTRUCTION_CHECK_INTERVAL = 10_000

    private class JsTimeoutError(message: String) : Error(message)

    /**
     * 执行超时控制：普通 JS 计算按墙钟计时；阻塞在宿主调用（如 aict.askUser 等待用户回答）期间暂停计时，
     * 调用返回后重新给予完整预算，避免用户思考时间耗尽 JS 超时。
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

    /** 永不把任意 Java 对象暴露给脚本。 */
    private class SandboxWrapFactory : WrapFactory() {
        override fun wrap(
            cx: Context,
            scope: Scriptable,
            obj: Any?,
            staticType: Class<*>?,
        ): Any? = when (obj) {
            null -> null
            is String, is Number, is Boolean, is Scriptable, is Undefined -> obj
            else -> Undefined.instance
        }
    }

    fun run(
        code: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        bridge: JsToolBridge? = null,
        allowedToolNames: Set<String> = SDK_TOOL_NAMES,
    ): Result<String> {
        val source = code.trim()
        if (source.isEmpty()) return Result.failure(IllegalArgumentException("code 不能为空"))
        if (source.length > MAX_CODE_CHARS) {
            return Result.failure(IllegalArgumentException("代码过长（${source.length} 字符），请控制在 $MAX_CODE_CHARS 字符以内"))
        }
        val effectiveTimeout = timeoutMs.coerceIn(100L, 60_000L)
        val control = ExecutionControl(effectiveTimeout)
        val timedBridge = bridge?.let { b ->
            JsToolBridge { toolName, paramsJson ->
                control.enterHost()
                try {
                    b.call(toolName, paramsJson)
                } finally {
                    control.exitHost()
                }
            }
        }
        val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "aict-run-js").apply { isDaemon = true }
        }
        val future = executor.submit<String> { execute(source, effectiveTimeout, timedBridge, allowedToolNames, control) }
        return try {
            var done: Result<String>? = null
            while (done == null) {
                try {
                    done = Result.success(future.get(100, TimeUnit.MILLISECONDS))
                } catch (e: TimeoutException) {
                    if (control.expired()) {
                        future.cancel(true)
                        done = Result.failure(IllegalStateException("执行超时（超过 ${effectiveTimeout / 1000.0} 秒），已中止"))
                    }
                }
            }
            done
        } catch (e: ExecutionException) {
            val cause = e.cause ?: e
            val message = if (cause is JsTimeoutError) {
                cause.message ?: "执行超时"
            } else {
                formatError(cause)
            }
            Result.failure(IllegalStateException(message))
        } catch (e: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            Result.failure(IllegalStateException("执行被取消"))
        } finally {
            executor.shutdownNow()
        }
    }

    private fun execute(
        source: String,
        timeoutMs: Long,
        bridge: JsToolBridge?,
        allowedToolNames: Set<String>,
        control: ExecutionControl,
    ): String {
        val lines: MutableList<String> = Collections.synchronizedList(ArrayList())
        val timedOut = AtomicBoolean(false)

        val factory = object : ContextFactory() {
            override fun hasFeature(cx: Context, featureIndex: Int): Boolean = when (featureIndex) {
                Context.FEATURE_E4X, Context.FEATURE_ENHANCED_JAVA_ACCESS -> false
                else -> super.hasFeature(cx, featureIndex)
            }

            override fun makeContext(): Context {
                val cx = super.makeContext()
                // 解释模式：不生成 JVM 字节码，Android 上可用
                cx.optimizationLevel = -1
                cx.languageVersion = Context.VERSION_ES6
                cx.instructionObserverThreshold = INSTRUCTION_CHECK_INTERVAL
                // 拒绝一切 Java 类访问
                cx.setClassShutter(ClassShutter { false })
                cx.wrapFactory = SandboxWrapFactory()
                return cx
            }

            override fun observeInstructionCount(cx: Context, instructionCount: Int) {
                if (control.expired()) {
                    timedOut.set(true)
                    throw JsTimeoutError("执行超时（超过 ${timeoutMs / 1000.0} 秒），已中止")
                }
            }
        }

        var cx: Context? = null
        try {
            cx = factory.enterContext()
            val scope = cx.initStandardObjects()

            // 移除可能访问宿主环境或不需要的全局函数/对象
            for (name in listOf(
                "quit", "version", "load", "loadClass", "readFile", "readUrl",
                "runCommand", "spawn", "sync", "help", "exec", "print",
                "Packages", "java", "javax", "org", "com", "edu", "net",
                "JavaAdapter", "importPackage", "importClass", "getClass",
            )) {
                runCatching { scope.delete(name) }
            }

            // print(...)：逐行收集输出
            val printFn = object : BaseFunction() {
                override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<out Any?>?): Any? {
                    appendLine(cx, scope, lines, args)
                    return Undefined.instance
                }
            }
            ScriptableObject.putProperty(scope, "print", printFn)

            // console.log / info / warn / error
            val console = cx.newObject(scope)
            for (method in listOf("log", "info", "warn", "error")) {
                ScriptableObject.putProperty(
                    console,
                    method,
                    object : BaseFunction() {
                        override fun call(
                            cx: Context,
                            scope: Scriptable,
                            thisObj: Scriptable?,
                            args: Array<out Any?>?,
                        ): Any? {
                            appendLine(cx, scope, lines, args)
                            return Undefined.instance
                        }
                    },
                )
            }
            ScriptableObject.putProperty(scope, "console", console)

            if (bridge != null) installSdk(cx, scope, bridge, allowedToolNames)

            val result = cx.evaluateString(scope, source, "run_js.js", 1, null)
            if (timedOut.get()) throw JsTimeoutError("执行超时（超过 ${timeoutMs / 1000.0} 秒），已中止")

            val printed = synchronized(lines) { lines.toList() }
            val resultText = if (result == null || result is Undefined) null else displayValue(cx, scope, result)

            val sb = StringBuilder()
            if (printed.isNotEmpty()) sb.append(printed.joinToString("\n"))
            if (!resultText.isNullOrEmpty()) {
                val alreadyPrinted = printed.any { it.trim() == resultText.trim() }
                if (!alreadyPrinted) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(resultText)
                }
            }
            val out = sb.toString()
            return if (out.length > MAX_OUTPUT_CHARS) {
                out.take(MAX_OUTPUT_CHARS) + "\n…（输出过长，已截断，共 ${out.length} 字符）"
            } else {
                out
            }
        } catch (e: Throwable) {
            if (timedOut.get() || e is JsTimeoutError) {
                throw JsTimeoutError("执行超时（超过 ${timeoutMs / 1000.0} 秒），已中止")
            }
            throw e
        } finally {
            if (cx != null) runCatching { Context.exit() }
        }
    }

    /**
     * 在脚本作用域里安装全局 `aict` SDK 对象。所有 SDK 方法经内部桥 `__aict_call` 同步调用
     * 与直接工具调用相同的执行路径，返回值就是对应工具的结果文本（失败时抛出 Error）。
     */
    private fun installSdk(
        cx: Context,
        scope: Scriptable,
        bridge: JsToolBridge,
        allowedToolNames: Set<String>,
    ) {
        val hostCall = object : BaseFunction() {
            override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<out Any?>?): Any? {
                val toolName = args?.getOrNull(0)?.let { Context.toString(it) }?.trim().orEmpty()
                val params = args?.getOrNull(1)?.let { Context.toString(it) } ?: "{}"
                if (toolName !in allowedToolNames) {
                    val reason = if (toolName in SDK_TOOL_NAMES) {
                        "本会话未启用该工具或当前调用方式不允许通过 SDK 调用"
                    } else {
                        "不支持在 run_js 内调用该工具"
                    }
                    val usable = allowedToolNames.ifEmpty { SDK_TOOL_NAMES }.joinToString(" / ")
                    return buildJsonObject {
                        put("ok", false)
                        put("error", "无法调用「$toolName」：$reason；可用：$usable")
                    }.toString()
                }
                return runCatching { bridge.call(toolName, params) }.getOrElse { e ->
                    buildJsonObject {
                        put("ok", false)
                        put("error", e.message ?: "工具执行失败")
                    }.toString()
                }
            }
        }
        ScriptableObject.putProperty(scope, "__aict_call", hostCall)

        val bootstrap = """
            var aict = (function () {
              function call(name, params) {
                var raw = __aict_call(name, JSON.stringify(params === undefined || params === null ? {} : params));
                var r = JSON.parse(raw);
                if (!r.ok) { throw new Error(r.error || "工具执行失败"); }
                return r.result;
              }
              function asObject(v, key) {
                if (typeof v === "string") { var o = {}; o[key] = v; return o; }
                return v;
              }
              var api = {
                drawSvg: function (p) { return call("draw-svg", asObject(p, "svg")); },
                drawChart: function (p) { return call("draw-chart", p); },
                drawFlow: function (p) { return call("draw-flow", p); },
                draft: function (p) { return call("draft", asObject(p, "content")); },
                readDraft: function () { return call("read_draft", {}); },
                editDraft: function (p) { return call("edit_draft", p); },
                addAssets: function (p) { return call("add_assets", p); },
                reply: function () { return call("reply", {}); },
                askUser: function (p) { return call("ask_user", asObject(p, "question")); },
                recallContext: function (p) { return call("recall_context", asObject(p, "query")); },
                call: function (name, params) { return call(name, params); },
                callTool: function (name, params) { return call(name, params); }
              };
              api.draw_svg = api.drawSvg;
              api.draw_chart = api.drawChart;
              api.draw_flow = api.drawFlow;
              api.read_draft = api.readDraft;
              api.edit_draft = api.editDraft;
              api.add_assets = api.addAssets;
              api.ask_user = api.askUser;
              api.recall_context = api.recallContext;
              return api;
            })();
        """.trimIndent()
        cx.evaluateString(scope, bootstrap, "aict_sdk.js", 1, null)
    }

    private fun appendLine(cx: Context, scope: Scriptable, lines: MutableList<String>, args: Array<out Any?>?) {
        val text = (args ?: emptyArray()).joinToString(" ") { displayValue(cx, scope, it) }
        lines.add(text)
    }

    /** 把脚本值转成适合给模型看的文本：对象/数组优先 JSON，函数/BigInt 等退回 JS 字符串表示。 */
    private fun displayValue(cx: Context, scope: Scriptable, value: Any?): String = when (value) {
        null -> "null"
        is Undefined -> "undefined"
        is CharSequence -> value.toString()
        is Number, is Boolean, is Char -> Context.toString(value)
        is Function -> Context.toString(value)
        is Scriptable -> {
            val json = runCatching { NativeJSON.stringify(cx, scope, value, null, null) }.getOrNull()
            if (json is CharSequence && json.toString() != "undefined") json.toString() else Context.toString(value)
        }
        else -> Context.toString(value)
    }

    private fun formatError(t: Throwable): String {
        var e: Throwable = t
        while ((e is java.lang.reflect.InvocationTargetException || e is ExecutionException) && e.cause != null) {
            e = e.cause!!
        }
        if (e is JsTimeoutError) return e.message ?: "执行超时"
        if (e is RhinoException) {
            val detail = e.details()?.trim().orEmpty().ifBlank { e.message ?: "JS 执行失败" }
            val line = e.lineNumber()
            return if (line > 0) "JS 执行出错（第 $line 行）：$detail" else "JS 执行出错：$detail"
        }
        return "JS 执行出错：${e.message ?: e.javaClass.simpleName}"
    }
}
