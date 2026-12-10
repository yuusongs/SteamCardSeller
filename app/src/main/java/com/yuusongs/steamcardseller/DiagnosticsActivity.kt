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
            Diagnostics.clear(this)
            toast("已清空")
            refresh()
        }

        findViewById<android.view.View>(R.id.diagnosticsExportRow).setOnClickListener { exportReport() }

        refresh()
    }

    private fun refresh() {
        val files = Diagnostics.listFiles(this)
        val size = Diagnostics.totalSize(this)
        status.text = if (files.isEmpty()) {
            "暂无可导出的记录。诊断记录默认开启，出现异常时会自动记下；这里会显示已缓存的份数。"
        } else {
            "已缓存最近 24 小时的日志，共 ${files.size} 份 · ${size / 1024} KB。" +
                "点击生成报告并分享，遇到问题时把它发给开发者，能更快定位原因。"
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

        AlertDialog.Builder(this, R.style.DarkDialog)
            .setView(content)
            .setNegativeButton("取消", null)
            .setPositiveButton("继续导出") { _, _ -> doExport(files) }
            .show()
    }

    private fun doExport(files: List<File>) {
        val target = File(cacheDir, "SteamCardSeller-diagnostics.txt")
        if (!Diagnostics.export(this, target)) {
            toast("导出失败")
            return
        }
        // Android 7+ 不允许跨应用传 file:// URI，必须转成 content:// 并临时授权。
        val shareUri = androidx.core.content.FileProvider.getUriForFile(
            this,
            "${applicationContext.packageName}.diagnostics",
            target
        )
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Steam 卖卡助手 诊断报告")
            putExtra(Intent.EXTRA_STREAM, shareUri)
            // 原先是「已做脱敏处理，不含账号凭据信息」，容易被理解成完全没有个人信息，
            // 与报告实际包含设备环境信息不符，改为如实描述。
            putExtra(
                Intent.EXTRA_TEXT,
                "诊断报告：账号凭据已脱敏，但包含设备型号与系统版本等环境信息。"
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(share, "导出诊断报告"))
        } catch (_: Exception) {
            toast("未找到可分享的应用")
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
    }
}
