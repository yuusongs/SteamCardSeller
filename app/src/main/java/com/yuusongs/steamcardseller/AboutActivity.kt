package com.yuusongs.steamcardseller

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 关于页：开源许可、诊断报告、隐私条款与开源仓库。
 *
 * 这里不再放功能介绍——会下载这个应用的人已经知道它是干什么的。
 * 「检查更新」也移除了：GitHub 未认证接口每个 IP 每小时只有 60 次请求，
 * 国内共享出口 IP 很容易触发限流，用户点一下就弹一次报错，反而更烦。
 */
class AboutActivity : AppCompatActivity() {

    private lateinit var licensesBody: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_about)

        licensesBody = findViewById(R.id.aboutLicensesBody)

        findViewById<View>(R.id.aboutBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.aboutVersion).text = "Version ${BuildConfig.VERSION_NAME}"

        // 更新日志改为独立页面，风格与隐私条款页一致。
        findViewById<View>(R.id.aboutChangelog).setOnClickListener {
            startActivity(Intent(this, ChangelogActivity::class.java))
        }
        findViewById<View>(R.id.aboutDiagnostics).setOnClickListener {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        }
        findViewById<View>(R.id.aboutPrivacy).setOnClickListener {
            startActivity(Intent(this, PrivacyActivity::class.java))
        }
        findViewById<View>(R.id.aboutLicenses).setOnClickListener {
            licensesBody.visibility =
                if (licensesBody.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        findViewById<TextView>(R.id.aboutRepo).setOnClickListener {
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://github.com/yuusongs/SteamCardSeller")
                )
            )
        }
    }
}
