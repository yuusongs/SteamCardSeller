package com.yuusongs.steamcardseller

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.TextView

/**
 * 首次启动的隐私说明。
 *
 * 按应用审核要求，首次启动需以明确文案告知信息处理规则，并提供可清晰表达意愿的
 * 「同意」与「不同意」两个选项，不使用「好的」「我知道了」这类模糊表述。
 */
object PrivacyNotice {

    private const val FILE = "privacy_state"
    private const val KEY = "accepted"

    fun isAccepted(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setAccepted(context: Context, accepted: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, accepted).apply()
    }

    fun show(activity: Activity, onAccepted: () -> Unit) {
        if (isAccepted(activity)) {
            onAccepted()
            return
        }
        val view = activity.layoutInflater.inflate(R.layout.dialog_privacy_notice, null)
        // 与其它弹窗统一样式；否则外层会套一层系统默认对话框背景，
        // 在自定义布局外面露出方角与不同底色。
        val dialog = androidx.appcompat.app.AlertDialog.Builder(activity, R.style.DarkDialog)
            .setView(view)
            .setCancelable(false)
            .create()

        view.findViewById<TextView>(R.id.privacyAgree).setOnClickListener {
            setAccepted(activity, true)
            dialog.dismiss()
            onAccepted()
        }
        view.findViewById<TextView>(R.id.privacyDecline).setOnClickListener {
            setAccepted(activity, false)
            dialog.dismiss()
            activity.finish()
        }
        view.findViewById<View>(R.id.privacyPolicyLink).setOnClickListener {
            try {
                activity.startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/yuusongs/SteamCardSeller")
                    )
                )
            } catch (_: Exception) {
                // 忽略
            }
        }
        dialog.show()
    }
}
