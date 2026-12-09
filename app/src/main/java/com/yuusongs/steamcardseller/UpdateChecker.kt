package com.yuusongs.steamcardseller

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.max

/** Checks GitHub releases without downloading or installing anything. */
object UpdateChecker {
    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/yuusongs/SteamCardSeller/releases/latest"
    private const val USER_AGENT = "SteamCardSeller-Android/${BuildConfig.VERSION_NAME}"
    private val executor = Executors.newSingleThreadExecutor()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    @Volatile
    private var pending: Future<*>? = null

    private data class Release(
        val version: String,
        val url: String,
        val notes: String
    )

    fun check(activity: AppCompatActivity) {
        if (pending?.isDone == false) return

        val dialog = AlertDialog.Builder(activity)
            .setTitle("正在检查更新")
            .setMessage("正在获取最新版本…")
            .setCancelable(false)
            .create()
        dialog.show()
        activity.lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) {
                if (!dialog.isShowing) return
                dialog.dismiss()
            }
        })

        pending = executor.submit {
            try {
                val request = Request.Builder()
                    .url(LATEST_RELEASE_URL)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/vnd.github+json")
                    .get()
                    .build()
                val release = client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException(when (response.code) {
                            403, 429 -> "GitHub 请求过于频繁或已限流，请稍后再试"
                            404 -> "未找到发布版本"
                            in 500..599 -> "GitHub 服务暂时不可用（HTTP ${response.code}）"
                            else -> "检查更新失败（HTTP ${response.code}）"
                        })
                    }
                    val body = response.body?.string().orEmpty()
                    val json = JSONObject(body)
                    val version = json.optString("tag_name").trim().removePrefix("v").removePrefix("V")
                    val url = json.optString("html_url").trim()
                    if (version.isEmpty() || url.isEmpty()) {
                        throw IOException("发布信息不完整，请稍后再试")
                    }
                    val notes = json.optString("body").trim().ifEmpty { "此版本未提供更新说明。" }
                    Release(version, url, notes)
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    dialog.dismiss()
                    if (compareVersions(release.version, BuildConfig.VERSION_NAME) > 0) {
                        showUpdateDialog(activity, release)
                    } else {
                        Toast.makeText(activity, "当前已是最新版本", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: java.util.concurrent.CancellationException) {
                throw e
            } catch (e: IOException) {
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    dialog.dismiss()
                    val message = if (e is java.net.UnknownHostException ||
                        e is java.net.SocketTimeoutException ||
                        e is java.net.ConnectException
                    ) {
                        "网络连接失败，请检查网络或代理后重试"
                    } else {
                        e.message ?: "检查更新失败，请稍后重试"
                    }
                    Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                }
            } catch (e: org.json.JSONException) {
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    dialog.dismiss()
                    Toast.makeText(activity, "无法解析发布信息，请稍后再试", Toast.LENGTH_LONG).show()
                }
            } catch (_: IllegalArgumentException) {
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    dialog.dismiss()
                    Toast.makeText(activity, "发布版本号格式异常，请稍后再试", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showUpdateDialog(activity: AppCompatActivity, release: Release) {
        val notesView = android.widget.TextView(activity).apply {
            text = release.notes
            setTextColor(resources.getColor(R.color.text_sub, activity.theme))
            textSize = 13f
            setLineSpacing(0f, 1.2f)
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, padding)
        }
        val scroll = android.widget.ScrollView(activity).apply {
            addView(notesView)
        }
        AlertDialog.Builder(activity)
            .setTitle("发现新版本 v${release.version}")
            .setView(scroll)
            .setPositiveButton("前往下载") { _, _ -> openRelease(activity, release.url) }
            .setNegativeButton("暂不", null)
            .show()
    }

    private fun openRelease(activity: AppCompatActivity, url: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, "未找到可打开网页的浏览器", Toast.LENGTH_LONG).show()
        }
    }

    /** Compares dot-separated versions; leading v/V and SemVer build metadata are ignored. */
    internal fun compareVersions(left: String, right: String): Int {
        fun parse(value: String): Pair<List<Int>, String?> {
            val cleaned = value.trim().removePrefix("v").removePrefix("V").substringBefore("+")
            val dash = cleaned.indexOf('-')
            val core = if (dash >= 0) cleaned.substring(0, dash) else cleaned
            val pre = if (dash >= 0) cleaned.substring(dash + 1) else null
            val numbers = core.split(".").map { part ->
                part.toIntOrNull() ?: throw IllegalArgumentException("Invalid version: $value")
            }
            require(numbers.isNotEmpty() && numbers.size <= 4 && numbers.all { it >= 0 }) {
                "Invalid version: $value"
            }
            return numbers to pre
        }

        val a = parse(left)
        val b = parse(right)
        val length = max(a.first.size, b.first.size)
        for (i in 0 until length) {
            val comparison = (a.first.getOrElse(i) { 0 }).compareTo(b.first.getOrElse(i) { 0 })
            if (comparison != 0) return comparison
        }
        // A release is newer than its corresponding prerelease.
        if (a.second == null && b.second != null) return 1
        if (a.second != null && b.second == null) return -1
        if (a.second == b.second) return 0
        val aParts = a.second.orEmpty().split(".")
        val bParts = b.second.orEmpty().split(".")
        for (i in 0 until max(aParts.size, bParts.size)) {
            val aPart = aParts.getOrNull(i)
            val bPart = bParts.getOrNull(i)
            if (aPart == null) return -1
            if (bPart == null) return 1
            val aNumber = aPart.toIntOrNull()
            val bNumber = bPart.toIntOrNull()
            val comparison = when {
                aNumber != null && bNumber != null -> aNumber.compareTo(bNumber)
                aNumber != null -> -1
                bNumber != null -> 1
                else -> aPart.compareTo(bPart, ignoreCase = false)
            }
            if (comparison != 0) return comparison
        }
        return 0
    }
}
