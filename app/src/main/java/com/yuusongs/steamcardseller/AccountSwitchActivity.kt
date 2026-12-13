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

        findViewById<View>(R.id.accountSwitchBack).setOnClickListener {
            Diagnostics.log("切换账号页 · 点击返回")
            finish()
        }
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

        accounts.forEachIndexed { index, account ->
            list.addView(accountRow(account, index, account.steamId == currentId))
        }
        list.addView(addAccountRow())
    }

    private fun accountRow(account: StoredAccount, index: Int, isCurrent: Boolean): View {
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
                    // 记录切换的目标与序号，但不记 SteamID（它是账号唯一标识，
                    // 出现在日志里等于暴露身份）。序号按列表顺序，足够定位是哪个号。
                    Diagnostics.log("切换账号页 · 选择账号（列表第 ${index + 1} 个）")
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_STEAM_ID, account.steamId))
                    finish()
                }
            }
        }

        val avatar = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
            setBackgroundResource(R.drawable.bg_avatar_rounded_medium)
            clipToOutline = true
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
            // 直接拉起一个新的 MainActivity 实例进入添加流程。
            //
            // 不用 setResult 回调：setResult 必须配合 finish() 才触发，
            // 而本页一旦关闭，用户从登录页返回时就回不到这里。
            //
            // 这里不加 REORDER_TO_FRONT：那会把已有的 MainActivity 重新排序到栈顶，
            // 栈里就出现两份 MainActivity，用户按返回直接滑出应用。
            // 新起一个实例反而干净：栈为 … → 切换账号页 → 新 MainActivity，
            // 登录页取消时 finish 掉它，自然退回切换账号页。
            Diagnostics.log("切换账号页 · 点击添加账号")
            startActivity(
                Intent(this@AccountSwitchActivity, MainActivity::class.java).apply {
                    putExtra(EXTRA_START_ADD, true)
                }
            )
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

        /** 由切换账号页发起：进入添加账号流程。 */
        const val EXTRA_START_ADD = "startAddAccount"
    }
}
