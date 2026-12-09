package com.yuusongs.steamcardseller

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import coil.load

class AccountSwitchActivity : AppCompatActivity() {

    private lateinit var accountStore: AccountStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_account_switch)
        accountStore = AccountStore(this)

        findViewById<View>(R.id.accountSwitchBack).setOnClickListener { finish() }
        renderAccounts()
    }

    private fun renderAccounts() {
        val list = findViewById<LinearLayout>(R.id.accountList)
        list.removeAllViews()
        val accounts = accountStore.listAccounts()
        val currentId = accountStore.getCurrentAccount()?.steamId

        if (accounts.isEmpty()) {
            list.addView(
                TextView(this).apply {
                    text = "还没有保存账号"
                    setTextColor(getColor(R.color.text_muted))
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setPadding(0, dp(36), 0, dp(36))
                }
            )
        }

        accounts.forEach { account ->
            list.addView(accountRow(account, account.steamId == currentId))
        }
        list.addView(addAccountRow())
    }

    private fun accountRow(account: StoredAccount, isCurrent: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener {
                if (!isCurrent) {
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_STEAM_ID, account.steamId))
                    finish()
                }
            }
        }

        val avatar = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
            setBackgroundResource(R.drawable.bg_avatar_ring)
            setPadding(dp(2), dp(2), dp(2), dp(2))
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.ic_avatar_placeholder)
        }
        if (account.avatarUrl.isBlank()) {
            avatar.setImageResource(R.drawable.ic_avatar_placeholder)
        } else {
            avatar.load(account.avatarUrl) {
                crossfade(true)
                placeholder(R.drawable.ic_avatar_placeholder)
                error(R.drawable.ic_avatar_placeholder)
            }
        }
        row.addView(avatar)

        val textColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(14)
            }
        }
        textColumn.addView(
            TextView(this).apply {
                text = account.nickname.ifBlank { account.accountName.ifBlank { "Steam 玩家" } }
                setTextColor(getColor(R.color.text))
                textSize = 15f
                maxLines = 1
            }
        )
        if (isCurrent) {
            textColumn.addView(
                TextView(this).apply {
                    text = "当前账号"
                    setTextColor(getColor(R.color.accent))
                    textSize = 11f
                    setBackgroundResource(R.drawable.bg_pill_green)
                    setPadding(dp(9), dp(3), dp(9), dp(3))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                }
            )
        }
        row.addView(textColumn)

        row.addView(
            ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
                setImageResource(R.drawable.ic_chevron)
                alpha = if (isCurrent) 0.25f else 0.75f
            }
        )
        return row
    }

    private fun addAccountRow(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.bg_btn_ghost)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(54)
        ).apply { topMargin = dp(4) }
        setOnClickListener {
            setResult(RESULT_OK, Intent().putExtra(EXTRA_ADD_ACCOUNT, true))
            finish()
        }
        addView(
            TextView(this@AccountSwitchActivity).apply {
                text = "＋  添加账号"
                setTextColor(getColor(R.color.accent))
                textSize = 14f
                gravity = Gravity.CENTER
            }
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_STEAM_ID = "steamId"
        const val EXTRA_ADD_ACCOUNT = "addAccount"
    }
}
