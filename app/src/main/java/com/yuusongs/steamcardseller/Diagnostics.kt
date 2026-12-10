package com.yuusongs.steamcardseller

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 本地诊断记录。
 *
 * 设计要点：
 * - 默认开启：用户往往在出问题后才发现「要开日志才能复现」，
 *   而等他们找到开关时场景又已经过去了。默认开着，出问题时能直接拿到记录；
 * - 只写入应用私有目录（context.filesDir），卸载即清除，不占用公共存储；
 * - 写入前统一做脱敏：先把当前账号的真实凭据值精确替换掉，
 *   再用正则兜底过滤常见凭据与标识格式；
 * - 日志保留 24 小时，过期自动清理；
 * - 不联网，不上传任何内容，导出完全由用户主动触发。
 */
object Diagnostics {

    private const val TAG = "SteamCardSeller"
    private const val DIR_NAME = "diagnostics"
    private const val PREFIX = "diag-"
    private const val SUFFIX = ".log"
    private const val RETENTION_MILLIS = 24L * 60L * 60L * 1000L

    /** 失败日志保留的堆栈行数上限，避免日志被单个异常撑爆。 */
    private const val MAX_STACK_LINES = 12

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "diagnostics-writer").apply { isDaemon = true }
    }
    private val enabled = AtomicBoolean(false)

    /**
     * 用户是否已同意隐私条款。
     *
     * 同意之前不记录任何内容——哪怕日志默认开启，也要在用户知情的范围内运行。
     */
    private val consented = AtomicBoolean(false)

    private var appContext: Context? = null
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        installCrashHandler()
    }

    /**
     * 用户同意隐私条款后调用，此时才真正开始记录。
     *
     * 开关状态从持久化设置读取：用户若显式关过，就尊重他的选择；
     * 从未碰过开关的，按默认开启处理。
     */
    fun onPrivacyAccepted(context: Context) {
        consented.set(true)
        enabled.set(PreferenceState.isEnabled(context))
        if (enabled.get()) {
            cleanupExpired()
            log("诊断记录已开启")
        }
    }

    fun isEnabled(): Boolean = enabled.get()

    fun setEnabled(context: Context, value: Boolean) {
        enabled.set(value)
        PreferenceState.setEnabled(context, value)
        if (value) {
            cleanupExpired()
            log("诊断记录已开启")
        } else {
            // 关闭时清掉已写入的内容，避免用户以为关了还留着旧日志。
            clear(context)
        }
    }

    fun log(message: String) {
        if (!enabled.get() || !consented.get()) return
        val ctx = appContext ?: return
        executor.execute {
            try {
                val dir = logDir(ctx)
                if (!dir.exists()) dir.mkdirs()
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val file = File(dir, "$PREFIX$stamp$SUFFIX")
                file.appendText("[${timeStamp()}] ${Redactor.scrub(message)}\n")
                cleanupExpired()
            } catch (_: Exception) {
                // 诊断功能不得影响主流程
            }
        }
    }

    /** 记录一个失败结果，不包含任何凭据或卡牌信息。 */
    fun logFailure(action: String, error: Throwable?) {
        val detail = error?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "未知错误"
        val stack = error?.stackTrace
            ?.take(MAX_STACK_LINES)
            ?.joinToString("\n    at ") { frame -> frame.toString() }
            .orEmpty()
        if (stack.isBlank()) {
            log("$action 失败 · $detail")
        } else {
            log("$action 失败 · $detail\n    at $stack")
        }
    }

    /**
     * 设备环境快照。只记录定位问题所必需、且无法识别到个人的字段。
     *
     * 明确不采集：设备 ID、Android ID、IMEI、序列号、MAC、手机号、
     * 运营商、IP、已安装应用列表、通讯录、位置。机型名同一型号有数十万台，
     * 配合上述排除项后不构成可识别个人的信息。
     */
    fun logDeviceSnapshot(webViewVersion: String? = null) {
        if (!enabled.get() || !consented.get()) return
        val sb = StringBuilder("设备环境 · ")
        sb.append("${Build.MANUFACTURER} ${Build.MODEL}")
        sb.append(" · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        sb.append(" · ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}")
        sb.append(" · 应用 ${BuildConfig.VERSION_NAME}")
        if (!webViewVersion.isNullOrBlank()) sb.append(" · WebView $webViewVersion")
        log(sb.toString())
    }

    /** 记录一次限流事件的完整经过，便于区分「偶发」与「出口 IP 被限」。 */
    fun logRateLimit(endpoint: String, attempts: Int, waitedSec: Int, recovered: Boolean) {
        log(
            "限流 · $endpoint · 重试 $attempts 次 · 累计等待 ${waitedSec}s · " +
                if (recovered) "已恢复" else "最终放弃"
        )
    }

    fun listFiles(context: Context): List<File> {
        val dir = logDir(context)
        if (!dir.exists()) return emptyList()
        return dir.listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun totalSize(context: Context): Long =
        listFiles(context).sumOf { it.length() }

    /** 导出为单个文件，由调用方分享给用户。 */
    fun export(context: Context, target: File): Boolean {
        return try {
            val files = listFiles(context)
            target.parentFile?.mkdirs()
            target.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.append("Steam 卖卡助手 诊断报告\n")
                writer.append("导出时间：${timeStamp()}\n")
                writer.append("日志数量：${files.size}\n")
                writer.append("说明：内容已做脱敏处理，不含账号、凭据与卡牌信息。\n")
                // 设备型号本身不足以识别个人，但用户把它贴到公开场合前应当知情。
                // 此处不采集任何设备标识符，仅提示已包含哪些环境信息。
                writer.append("提示：本报告包含设备型号、系统版本、WebView 版本等环境信息，\n")
                writer.append("      用于复现问题。这些信息不含设备标识，但若公开发布请自行斟酌。\n")
                writer.append("=".repeat(48) + "\n")
                files.forEach { file ->
                    writer.append("--- ${file.name} ---\n")
                    writer.append(file.readText(Charsets.UTF_8))
                    writer.append("\n")
                }
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "导出诊断报告失败", e)
            false
        }
    }

    fun clear(context: Context) {
        listFiles(context).forEach { it.delete() }
    }

    /** 崩溃兜底：把异常写入私有目录后再交给系统处理。 */
    private fun installCrashHandler() {
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val ctx = appContext
                if (ctx != null && enabled.get() && consented.get()) {
                    val dir = logDir(ctx)
                    dir.mkdirs()
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    File(dir, "$PREFIX${stamp}-crash$SUFFIX").appendText(
                        "[${timeStamp()}] 应用崩溃 · ${error.javaClass.name}: ${error.message}\n" +
                            android.util.Log.getStackTraceString(error)
                            .lines()
                            .joinToString("\n") { Redactor.scrub(it) } + "\n"
                    )
                }
            } catch (_: Exception) {
                // 忽略
            }
            previousHandler?.uncaughtException(thread, error)
        }
    }

    private fun logDir(context: Context): File = File(context.filesDir, DIR_NAME)

    private fun cleanupExpired() {
        val ctx = appContext ?: return
        val dir = logDir(ctx)
        if (!dir.exists()) return
        val deadline = System.currentTimeMillis() - RETENTION_MILLIS
        dir.listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }
            ?.filter { it.lastModified() < deadline }
            ?.forEach { it.delete() }
    }

    private fun timeStamp(): String =
        SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
}

/**
 * 写入前的脱敏处理。
 *
 * 两层：
 * 1. 精确替换——把当前账号真实用到的凭据值（Cookie、sessionid、refresh token、
 *    令牌密钥、账号名、SteamID）逐字替换成 ***。这一层最可靠，
 *    因为它针对的是这个应用里实际存在的那些值，而不是猜格式；
 * 2. 正则兜底——过滤掉没登记过的、但长得像凭据或邮箱的内容。
 */
object Redactor {

    /**
     * 已登记的敏感值。
     *
     * 只放当前账号的值，切换账号时清空重填，避免内存里堆积历史凭据。
     */
    private val secrets: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /** 登记当前账号的真实敏感值，写入日志前会被逐字替换。 */
    fun registerSecrets(values: List<String>) {
        synchronized(secrets) {
            secrets.clear()
            values.filter { it.isNotBlank() && it.length >= 4 }
                .forEach { secrets.add(it) }
        }
    }

    fun clearSecrets() {
        synchronized(secrets) { secrets.clear() }
    }

    private val rules: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        Regex("(?i)(steamLoginSecure|sessionid|refresh_token|identity_secret|access_token|cookie|authorization)\\s*[=:]\\s*[^\\s,;&\"']+") to { m ->
            m.groupValues.getOrNull(1)?.plus("=***") ?: "***"
        },
        Regex("(?<!\\d)7656119\\d{10}(?!\\d)") to { "***" },
        Regex("(?i)bearer\\s+[A-Za-z0-9._-]{16,}") to { "Bearer ***" },
        // 邮箱：Steam 的错误文本偶尔会带上账号邮箱
        Regex("(?i)[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}") to { "***" },
        Regex("(?<![0-9a-fA-F])[0-9a-fA-F]{40,}(?![0-9a-fA-F])") to { "***" },
        Regex("(?<![A-Za-z0-9+/=])[A-Za-z0-9+/]{24,}={0,2}(?![A-Za-z0-9+/=])") to { "***" }
    )

    fun scrub(text: String): String {
        var result = text
        // 先按登记的敏感值逐字替换（长的优先，避免短值先命中导致漏替换）
        val sorted = synchronized(secrets) { secrets.sortedByDescending { it.length } }
        for (secret in sorted) {
            if (secret.isNotEmpty()) result = result.replace(secret, "***")
        }
        rules.forEach { (rule, transform) ->
            result = rule.replace(result) { match -> transform(match) }
        }
        return result
    }
}

/** 诊断开关的持久化状态。 */
private object PreferenceState {
    private const val FILE = "diagnostics_state"
    private const val KEY = "enabled"
    private const val KEY_USER_SET = "user_set"

    /**
     * 默认开启。
     *
     * 只有用户自己动过开关（user_set=true）才尊重他的选择，
     * 否则按默认开启处理——包括从旧版本升级上来的用户。
     */
    fun isEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_USER_SET, false)) return true
        return prefs.getBoolean(KEY, true)
    }

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY, value)
            .putBoolean(KEY_USER_SET, true)
            .apply()
    }
}
