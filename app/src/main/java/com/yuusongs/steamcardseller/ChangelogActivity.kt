package com.yuusongs.steamcardseller

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.roundToInt

/** 更新日志页。 */
class ChangelogActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_changelog)
        findViewById<View>(R.id.changelogBack).setOnClickListener { finish() }
        render(findViewById(R.id.changelogContent))
    }

    companion object {
        private data class Group(val title: String, val items: List<String>)
        private data class Release(val version: String, val date: String, val groups: List<Group>)

        private val releases = listOf(
            Release(
                version = "1.0.2",
                date = "2026-12-09",
                groups = listOf(
                    Group("修复", listOf(
                        "修复昵称位置错误显示账户名的问题。此前在离线或抓取昵称失败时，会把登录用的账户名当作昵称显示，并保存到本地",
                        "修复首次扫码登录后昵称未能写入内存的问题",
                        "修复诊断报告在部分 Android 版本上无法导出的问题",
                        "上架接口遇到 Steam 限流时自动退避重试"
                    )),
                    Group("隐私条款", listOf(
                        "条款内容改用书面表述，明确数据收集范围、存储方式与使用边界",
                        "新增「关于 → 隐私条款」独立页面，可随时查阅完整条款",
                        "首启弹窗与条款页共用同一份内容，两处措辞保持一致"
                    ))
                )
            ),
            Release(
                version = "1.0.1",
                date = "2026-12-09",
                groups = listOf(
                    Group("修复", listOf(
                        "免手动确认改用 Steam 实际存在的批量确认接口，此前版本该功能无法生效",
                        "自动确认只处理市场挂单确认，不再连带确认交易确认",
                        "自动确认改用 Steam 服务器时间，避免本机时钟偏差导致确认被拒",
                        "定价改用 Steam 真实手续费规则（平台费 5% + 发行商费 10%，各最低 1 分），避免实际挂出价高于目标价",
                        "修复价格解析的浮点误差，¥0.29 等价格不再被少算 1 分",
                        "修复诊断报告分享在 Android 7 及以上无法导出的问题",
                        "上架接口遇到 Steam 限流时自动退避重试"
                    ))
                )
            ),
            Release(
                version = "1.0.0",
                date = "2026-12-09",
                groups = listOf(
                    Group("核心功能", listOf(
                        "批量上架：勾选一批卡统一上架，实时显示成功、失败与跳过数量",
                        "定价与实收：普通卡与闪卡分别定价，支持单卡改价并实时显示预计实收",
                        "免手动确认：填入本地令牌密钥后自动批量确认挂单",
                        "多账号：保存多个账号并随时切换，各自独立保存凭据与设置"
                    )),
                    Group("价格参考", listOf(
                        "最低价、中位价与 24 小时销量",
                        "价格走势图与成交量柱状图，支持触摸查看任意时间点",
                        "近一周、近一月与全部历史切换"
                    )),
                    Group("登录方式", listOf(
                        "Steam 手机 App 扫码登录",
                        "账号密码登录，支持手机令牌与邮箱验证码",
                        "网页登录作为备用入口"
                    )),
                    Group("隐私", listOf(
                        "登录凭据与令牌密钥经 AES-256-GCM 加密后仅保存在本机",
                        "可选开启的诊断报告，仅保留 24 小时且已做脱敏处理"
                    ))
                )
            )
        )

        fun render(container: LinearLayout) {
            container.removeAllViews()
            val context = container.context
            val density = context.resources.displayMetrics.density
            fun dp(value: Int) = (value * density).roundToInt()

            releases.forEachIndexed { index, release ->
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(18), dp(18), dp(18))
                    setBackgroundResource(R.drawable.bg_card)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = if (index == 0) 0 else dp(14) }
                }
                val header = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                header.addView(TextView(context).apply {
                    text = "v${release.version}"
                    setTextColor(resources.getColor(R.color.text, context.theme))
                    textSize = 18f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                header.addView(TextView(context).apply {
                    text = release.date
                    setTextColor(resources.getColor(R.color.text_muted, context.theme))
                    textSize = 11f
                    gravity = Gravity.END
                })
                card.addView(header)
                release.groups.forEach { group ->
                    card.addView(TextView(context).apply {
                        text = group.title
                        setTextColor(resources.getColor(R.color.accent, context.theme))
                        textSize = 13f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(16) }
                    })
                    group.items.forEach { item ->
                        card.addView(TextView(context).apply {
                            text = "•  $item"
                            setTextColor(resources.getColor(R.color.text_sub, context.theme))
                            textSize = 13f
                            setLineSpacing(0f, 1.15f)
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = dp(7) }
                        })
                    }
                }
                container.addView(card)
            }
        }
    }
}
