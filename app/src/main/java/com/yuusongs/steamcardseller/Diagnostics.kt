package com.yuusongs.steamcardseller

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 本地诊断记录。
 *
 * 设计要点：
 * - 默认关闭，只有用户在「诊断报告」页主动开启后才记录；
 * - 只写入应用私有目录（context.filesDir），卸载即清除，不占用公共存储；
 * - 仅记录运行状态类信息，不含 SteamID、账号名、Cookie、令牌密钥与卡牌名；
 * - 写入前统一做脱敏，兜底过滤常见凭据格式；
 * - 日志保留 24 小时，过期自动清理；
 * - 不联网，不上传任何内容，导出完全由用户主动触发。
 */
object Diagnostics {

    private const val TAG = "SteamCardSeller"
    private const val DIR_NAME = "diagnostics"
    private const val PREFIX = "diag-"
    private const val SUFFIX = ".log"
    private const val RETENTION_MILLIS = 24L * 60L * 60L * 1000L

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "diagnostics-writer").apply { isDaemon = true }
    }
    private val enabled = AtomicBoolean(false)
    private var appContext: Context? = null
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        enabled.set(PreferenceState.isEnabled(context))
        installCrashHandler()
        if (enabled.get()) cleanupExpired()
    }

    fun isEnabled(): Boolean = enabled.get()

    fun setEnabled(context: Context, value: Boolean) {
        enabled.set(value)
        PreferenceState.setEnabled(context, value)
        if (value) {
            cleanupExpired()
            log("诊断记录已开启")
        }
    }

    fun log(message: String) {
        if (!enabled.get()) return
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
        log("$action 失败 · $detail")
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
                if (ctx != null && enabled.get()) {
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

/** 写入前的脱敏处理，兜底过滤常见凭据与标识格式。 */
object Redactor {

    private val rules: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        Regex("(?i)(steamLoginSecure|sessionid|refresh_token|identity_secret|access_token|cookie|authorization)\\s*[=:]\\s*[^\\s,;&\"']+") to { m ->
            m.groupValues.getOrNull(1)?.plus("=***") ?: "***"
        },
        Regex("(?<!\\d)7656119\\d{10}(?!\\d)") to { "***" },
        Regex("(?i)bearer\\s+[A-Za-z0-9._-]{16,}") to { "Bearer ***" },
        Regex("(?<![0-9a-fA-F])[0-9a-fA-F]{40,}(?![0-9a-fA-F])") to { "***" },
        Regex("(?<![A-Za-z0-9+/=])[A-Za-z0-9+/]{40,}={0,2}(?![A-Za-z0-9+/=])") to { "***" }
    )

    fun scrub(text: String): String {
        var result = text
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

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
    }
}
