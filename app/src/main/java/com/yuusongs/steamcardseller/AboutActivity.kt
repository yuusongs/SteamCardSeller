package com.yuusongs.steamcardseller

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.ViewFlipper
import androidx.appcompat.app.AppCompatActivity

/** 关于页：项目介绍、检查更新、更新日志、诊断报告与开源许可。 */
class AboutActivity : AppCompatActivity() {

    private lateinit var pages: ViewFlipper
    private lateinit var title: TextView
    private lateinit var licensesBody: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_about)

        pages = findViewById(R.id.aboutPages)
        title = findViewById(R.id.aboutTitle)
        licensesBody = findViewById(R.id.aboutLicensesBody)

        ChangelogActivity.render(findViewById(R.id.changelogContent))

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (pages.displayedChild == 1) showAbout() else finish()
            }
        })

        findViewById<View>(R.id.aboutBack).setOnClickListener {
            if (pages.displayedChild == 1) showAbout() else finish()
        }
        findViewById<TextView>(R.id.aboutVersion).text = "Version ${BuildConfig.VERSION_NAME}"
        findViewById<View>(R.id.aboutCheckUpdate).setOnClickListener {
            UpdateChecker.check(this)
        }
        findViewById<View>(R.id.aboutChangelog).setOnClickListener {
            pages.displayedChild = 1
            title.text = "更新日志"
        }
        findViewById<View>(R.id.changelogBack).setOnClickListener { showAbout() }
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

    private fun showAbout() {
        pages.displayedChild = 0
        title.text = "关于"
    }
}
