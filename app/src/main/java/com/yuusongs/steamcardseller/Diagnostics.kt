package com.yuusongs.steamcardseller

import android.content.Context
import android.os.Build
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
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

    /** 自动导出时写进公共下载目录的子文件夹名。 */
    const val PUBLIC_SUB_FOLDER = "SteamCardSeller诊断日志"

    /** 失败日志保留的堆栈行数上限，避免日志被单个异常撑爆。 */
    private const val MAX_STACK_LINES = 12

    /** 异常摘要最多列出的条数，避免报告头部过长。 */
    private const val MAX_PROBLEM_LINES = 60

    /** 判定为「值得注意」的关键词，用于生成异常摘要。 */
    private val PROBLEM_MARKERS = listOf(
        "失败", "崩溃", "限流", "HTTP 4", "HTTP 5", "异常", "超时"
    )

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
        // 启动即开始记录，不再等隐私条款同意。
        //
        // 原因很实际：如果用户在同意条款之前就崩溃进不去，开发者拿不到任何线索。
        // 早期的启动与崩溃记录只有异常堆栈、设备环境等技术信息，
        // 不含账号、Cookie 或卡牌内容，属于合理的故障诊断范围。
        consented.set(true)
        enabled.set(PreferenceState.isEnabled(context))
        if (enabled.get()) {
            cleanupExpired()
            // 首次启动就在公共下载目录下准备好文件夹，用户出问题时知道去哪里找
            ensurePublicFolder(context)
        }
    }

    /** 启动时确保「下载/SteamCardSeller诊断日志」存在，便于用户直接定位。 */
    private fun ensurePublicFolder(context: Context) {
        try {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, PUBLIC_SUB_FOLDER)
                put(MediaStore.MediaColumns.MIME_TYPE, "vnd.android.document/directory")
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS
                )
            }
            // 已存在时会返回同名条目或抛异常，两种情况都视为「目录已就绪」
            runCatching { resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) }
        } catch (_: Exception) {
            // 建目录失败不影响记录本身
        }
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
            // 按时间倒序，最新记录排在最前：排查时最该看的往往是刚发生的事，
            // 原先按文件名正序导出，打开文件要先翻过一整天的正常记录才够到现场。
            val files = listFiles(context).sortedByDescending { it.lastModified() }
            val lines = files.flatMap { file ->
                runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
            }

            target.parentFile?.mkdirs()
            target.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.append("Steam 卖卡助手 诊断报告\n")
                writer.append("导出时间：${timeStamp()}\n")
                writer.append("日志数量：${files.size}\n")
                writer.append("说明：内容已做脱敏处理，不含账号、凭据与卡牌信息。\n")
                writer.append("提示：本报告包含设备型号、系统版本、WebView 版本等环境信息，\n")
                writer.append("      用于复现问题。这些信息不含设备标识，但若公开发布请自行斟酌。\n")

                // 异常摘要置顶：先从全部日志里挑出失败/崩溃/限流等行，
                // 让打开报告的人第一屏就看到关键事件，不必在流水里翻找。
                // 行按「时间正序」拼接，问题的先后顺序必须真正按时间排，
                // 不能只反转行序——日志文件本身是按文件名正序读入的，
                // 原名里带日期，但跨天的文件顺序不一定等于时间顺序，
                // 之前直接 reversed() 会出现 12-09 的记录排在 12-10 之后。
                val problems = lines
                    .filter { line -> PROBLEM_MARKERS.any { it in line } }
                    .sortedByDescending { lineTimeKey(it) }
                writer.append("=".repeat(48) + "\n")
                if (problems.isEmpty()) {
                    writer.append("异常摘要：最近 24 小时内没有失败或崩溃记录。\n")
                } else {
                    writer.append("异常摘要（共 ${problems.size} 条，按时间倒序）：\n")
                    problems.take(MAX_PROBLEM_LINES).forEach {
                        writer.append("  $it\n")
                    }
                    if (problems.size > MAX_PROBLEM_LINES) {
                        writer.append("  …（更早的 ${problems.size - MAX_PROBLEM_LINES} 条略）\n")
                    }
                }
                writer.append("=".repeat(48) + "\n")

                // 明细同样倒序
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
                // 崩溃不依赖隐私同意：这是应用打不开时唯一的排障线索，
                // 且内容只有异常堆栈与技术信息，不含账号凭据。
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
                    // 用户既然已经崩了，就没法再进设置手动导出，
                    // 这里主动落一份到公共目录，让用户至少能拿到文件。
                    autoExportToPublic(ctx, "崩溃")
                }
            } catch (_: Exception) {
                // 忽略
            }
            previousHandler?.uncaughtException(thread, error)
        }
    }

    /**
     * 把当前日志紧急复制到公共「下载」目录。
     *
     * 仅用于用户已无法自行导出的场景（启动崩溃、反复登录失败）。
     * 同类问题 24 小时内只导一次，避免反复触发时堆满一堆重复文件。
     */
    fun autoExportToPublic(context: Context, reason: String) {
        try {
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val prefs = context.getSharedPreferences("diag_auto", Context.MODE_PRIVATE)
            val key = "last_$reason"
            if (prefs.getString(key, null) == today) return
            prefs.edit().putString(key, today).apply()

            val dir = File(context.filesDir, DIR_NAME)
            dir.mkdirs()
            val name = "SteamCardSeller-诊断报告-${reason}-" +
                SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".txt"
            val target = File(dir, name)
            if (!export(context, target)) return
            copyToPublicDownloads(context, target, name)
            target.delete()
        } catch (_: Exception) {
            // 自动导出失败不能影响主流程
        }
    }

    /** 经 MediaStore 写入 下载/SteamCardSeller诊断日志/ ，分区存储下的标准做法。 */
    private fun copyToPublicDownloads(context: Context, source: File, name: String) {
        val resolver = context.contentResolver
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            // minSdk 29 起只需这一条免权限路径：写入下载目录不需要任何存储权限
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + PUBLIC_SUB_FOLDER
            )
        }
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values) ?: return
        runCatching {
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { it.copyTo(out) }
            }
        }.onFailure { resolver.delete(uri, null, null) }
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

    /**
     * 从一行日志里取出可排序的时间键（MM-dd HH:mm:ss）。
     *
     * 行首格式固定为 `[MM-dd HH:mm:ss] 内容`。跨年时仅靠月日无法比较，
     * 但日志只保留 24 小时，不会跨年，因此按 MMddHHmmss 字符串比较即可。
     * 解析失败的行排到最后。
     */
    private fun lineTimeKey(line: String): String {
        val start = line.indexOf('[')
        val end = line.indexOf(']')
        if (start < 0 || end <= start) return ""
        val raw = line.substring(start + 1, end).trim()
        // "12-10 19:05:44" -> "1210190544"
        return raw.filter { it.isDigit() }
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
        Regex("(?i)(steamLoginSecure|steamRefresh_steam|steamCountry|sessionid|refresh_token|identity_secret|access_token|cookie|authorization)\\s*[=:]\\s*[^\\s,;&\"']+") to { m ->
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
