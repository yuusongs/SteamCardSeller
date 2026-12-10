package com.yuusongs.steamcardseller

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 隐私条款页。
 *
 * 「关于」页中的「隐私条款」条目跳转至此，展示完整的隐私条款内容。
 * 条款正文取自 @string/privacy_body，与首启同意弹窗共用同一份资源，
 * 保证两处措辞始终一致。
 */
class PrivacyActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_privacy)

        findViewById<View>(R.id.privacyBack).setOnClickListener {
            Diagnostics.log("点击 · 隐私条款返回")
            finish()
        }
        findViewById<TextView>(R.id.privacyRepoLink).setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/yuusongs/SteamCardSeller")
                    )
                )
            } catch (_: Exception) {
                // 未找到可打开链接的应用时静默忽略
            }
        }
    }
}
