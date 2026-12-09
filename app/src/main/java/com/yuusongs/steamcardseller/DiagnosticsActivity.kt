package com.yuusongs.steamcardseller

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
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
            putExtra(Intent.EXTRA_TEXT, "诊断报告已做脱敏处理，不含账号凭据信息。")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(share, "导出诊断报告"))
        } catch (_: Exception) {
            toast("未找到可分享的应用")
        }
    }

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
    }
}
