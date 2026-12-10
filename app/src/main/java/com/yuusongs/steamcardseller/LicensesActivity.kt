package com.yuusongs.steamcardseller

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity

/**
 * 开源许可页。
 *
 * 独立成页是为了和「更新日志」「隐私条款」保持一致：关于页里的条目
 * 点击后都进入一个新页面，而不是在原页展开。此前只有它原地展开，
 * 交互方式与相邻条目不一致，容易让人以为是故障。
 */
class LicensesActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_licenses)

        findViewById<View>(R.id.licensesBack).setOnClickListener {
            Diagnostics.log("点击 · 开源许可返回")
            finish()
        }
    }
}
