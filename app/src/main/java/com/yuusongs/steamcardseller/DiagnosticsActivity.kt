package com.yuusongs.steamcardseller

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import java.io.File

/** 诊断页：日志开关、导出入口与说明。 */
class DiagnosticsActivity : AppCompatActivity() {

    companion object {
        /** 导出文件所在子文件夹：下载/SteamCardSeller诊断日志 */
        const val SUB_FOLDER = "SteamCardSeller诊断日志"
    }

    private lateinit var switch: SwitchCompat
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diagnostics)

        switch = findViewById(R.id.diagnosticsSwitch)
        status = findViewById(R.id.diagnosticsStatus)

        findViewById<android.view.View>(R.id.diagnosticsBack).setOnClickListener { finish() }

        switch.isChecked = Diagnostics.isEnabled()
        switch.setOnCheckedChangeListener { _, checked ->
            Diagnostics.setEnabled(this, checked)
            toast(if (checked) "已开启诊断记录" else "已关闭诊断记录，已保存的内容一并清除")
            refresh()
        }

        findViewById<Button>(R.id.diagnosticsClear).setOnClickListener {
            // 清空不可撤销，且按钮就在页面上容易误触，先二次确认。
            // 用自定义布局而不是 AlertDialog 标题模板：模板的标题区顶部留白过大，
            // 且 dialogPreferredPadding 只影响左右，改不出想要的效果。
            showConfirmDialog(
                title = "清空诊断日志？",
                message = "将删除本机已记录的全部诊断日志，且无法恢复。\n" +
                    "如果正准备反馈问题，建议先导出报告再清空。",
                positiveText = "清空",
                positiveColor = 0xFFEF6461.toInt()
            ) {
                Diagnostics.clear(this)
                toast("已清空")
                refresh()
            }
        }

        findViewById<android.view.View>(R.id.diagnosticsExportRow).setOnClickListener { exportReport() }

        refresh()
    }

    /**
     * 应用内统一的确认弹窗。
     *
     * 不使用 AlertDialog 的标题模板，原因：
     * 1) 该模板在标题上方自带较大留白，且只能通过 dialogPreferredPadding 调，
     *    而那个属性只作用于左右，于是「左右变窄、上下依旧很宽」；
     * 2) 按钮颜色要单独取 Button 再设置，不如直接写在布局里。
     */
    private fun showConfirmDialog(
        title: String,
        message: String,
        positiveText: String,
        positiveColor: Int,
        onConfirm: () -> Unit
    ) {
        val view = layoutInflater.inflate(R.layout.dialog_confirm, null)
        view.findViewById<TextView>(R.id.confirmDialogTitle).text = title
        view.findViewById<TextView>(R.id.confirmDialogMessage).text = message
        val positive = view.findViewById<Button>(R.id.confirmDialogPositive)
        positive.text = positiveText
        positive.setTextColor(positiveColor)

        val dialog = AlertDialog.Builder(this, R.style.DarkDialog_Transparent)
            .setView(view)
            .create()
        view.findViewById<Button>(R.id.confirmDialogNegative).setOnClickListener { dialog.dismiss() }
        positive.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }
        dialog.show()
    }

    private fun refresh() {
        val files = Diagnostics.listFiles(this)
        val size = Diagnostics.totalSize(this)
        status.text = if (files.isEmpty()) {
            "暂无可导出的记录。诊断记录默认开启，出现异常时会自动记下；这里会显示已缓存的份数。"
        } else {
            "已缓存最近 24 小时的日志，共 ${files.size} 份 · ${size / 1024} KB。" +
                "点击生成报告并保存到文件，遇到问题时把它发给开发者，能更快定位原因。"
        }
    }

    private fun exportReport() {
        val files = Diagnostics.listFiles(this)
        if (files.isEmpty()) {
            toast("暂无可导出的诊断记录")
            return
        }
        // 导出前必须先让用户知道报告里有什么。
        // 只把提示写在文件头部是不够的：用户分享出去时看到的是转发界面，
        // 不打开文件就永远看不到那行字，等于没告知。
        // 用自定义视图而非 setMessage：默认消息区的内边距与行距在各系统差异大，
        // 深色面板下容易贴边，自己排更可控。
        val content = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(8))
        }
        content.addView(android.widget.TextView(this).apply {
            text = "导出前请确认"
            setTextColor(getColor(R.color.text))
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        content.addView(android.widget.TextView(this).apply {
            text = "这份报告除运行记录外，还包含："
            setTextColor(getColor(R.color.text_sub))
            textSize = 13f
            setPadding(0, dp(16), 0, 0)
        })
        content.addView(android.widget.TextView(this).apply {
            text = "· 设备型号与厂商（如 Xiaomi 23127PN0CC）\n" +
                "· 安卓系统版本、CPU 架构\n" +
                "· 应用与 WebView 内核版本"
            setTextColor(getColor(R.color.text_sub))
            textSize = 13f
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(10), 0, 0)
        })
        content.addView(android.widget.TextView(this).apply {
            text = "其中不含设备标识符、手机号、IP、已安装应用列表。\n" +
                "账号凭据、令牌密钥、卡牌名称也已在写入前脱敏。"
            setTextColor(getColor(R.color.text_sub))
            textSize = 13f
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(12), 0, 0)
        })
        content.addView(android.widget.TextView(this).apply {
            text = "如果要把报告发给别人或公开发布，请自行斟酌。"
            setTextColor(getColor(R.color.gold))
            textSize = 13f
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(12), 0, 0)
        })

        // 正文较长，用一个略宽松的样式：只轻微上移，避免文字贴边。
        AlertDialog.Builder(this, R.style.DarkDialog_Roomier)
            .setView(content)
            .setNegativeButton("取消", null)
            .setPositiveButton("继续导出") { _, _ -> doExport(files) }
            .show()
    }

    private fun doExport(files: List<File>) {
        // 直接写入手机的「下载」目录，不再走私有目录 + 分享面板。
        //
        // 原先的做法对普通用户很不友好：文件落在 App 私有目录，
        // 分享面板里多数应用读不到，只能用 MT 管理器这类工具「定位」，
        // 还会因为私有目录受限被迫先挪到临时目录。
        // targetSdk 34 属于分区存储，公共目录必须经 MediaStore 写入，
        // 这样文件在文件管理器和「下载」里直接可见，任何应用都能打开。
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
            .format(java.util.Date())
        val name = "SteamCardSeller-诊断报告-$stamp.txt"

        val uri = try {
            challengeMediaStore(name)
        } catch (_: Exception) {
            null
        }
        if (uri == null) {
            toast("导出失败，请检查存储空间")
            return
        }
        toast("已保存到：\n/storage/emulated/0/Download/" + SUB_FOLDER + "/\n" + name)
    }

    private fun challengeMediaStore(name: String): android.net.Uri? {
        val resolver = contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(
                android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                android.os.Environment.DIRECTORY_DOWNLOADS + "/" + SUB_FOLDER
            )
        }
        val collection = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values) ?: return null
        val ok = resolver.openOutputStream(uri)?.use { out ->
            val tmp = File(cacheDir, "export-tmp.txt")
            if (!Diagnostics.export(this, tmp)) return@use false
            tmp.inputStream().use { it.copyTo(out) }
            tmp.delete()
            true
        } ?: false
        if (!ok) {
            resolver.delete(uri, null, null)
            return null
        }
        return uri
    }

    /** dp 转像素：导出确认弹窗排版用到。 */
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
    }
}
