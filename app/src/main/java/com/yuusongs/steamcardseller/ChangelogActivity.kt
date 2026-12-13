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
        findViewById<View>(R.id.changelogBack).setOnClickListener {
            Diagnostics.log("点击 · 更新日志返回")
            finish()
        }
        render(findViewById(R.id.changelogContent))
    }

    companion object {
        private data class Group(val title: String, val items: List<String>)
        private data class Release(val version: String, val date: String, val groups: List<Group>)

        private val releases = listOf(
            Release(
                version = "1.0.10",
                date = "2026-12-13",
                groups = listOf(
                    Group("更新图标", listOf(
                        "更换全新的应用图标：蓝色渐变背景上的卡牌与导出箭头"
                    )),
                    Group("新增", listOf(
                        "在线状态按 Steam 官方配色显示：灰=离线、蓝=在线、绿=游戏中",
                        "钱包金额支持隐藏：点钱包旁的眼睛图标即可切换，" +
                            "隐藏时以圆点占位，隐藏期间刷新仍会同步最新金额"
                    )),
                    Group("改进", listOf(
                        "库存缓存增加 30 分钟有效期。超过该时间的缓存不再展示，" +
                            "避免把已卖掉的卡当成当前库存",
                        "冷启动与登录后自动获取钱包、地区与在线状态，无需手动下拉",
                        "网络异常提示改为可操作的说明，不再出现「IP 被限流」「请重新登录」" +
                            "这类与实际原因无关的引导",
                        "账号密码登录支持在 Steam 手机 App 中批准完成，" +
                            "与输入验证码两条路可同时等待"
                    )),
                    Group("说明", listOf(
                        "本版本尚不稳定：登录流程与在线状态的多个改动仍在验证中，" +
                            "可能存在问题。如遇异常请通过「导出诊断报告」反馈",
                        "免手动确认说明面板、确认弹窗的间距仍在调整"
                    ))
                )
            ),
            Release(
                version = "1.0.9",
                date = "2026-12-13",
                groups = listOf(
                    Group("新增", listOf(
                        "登录会话支持自动续期。此前登录凭据约一天后失效，需重新扫码；" +
                            "现在会在失效时自动换取新凭据，正常情况下可保持登录更长时间",
                        "登录页的密码框支持显示/隐藏密码"
                    )),
                    Group("改进", listOf(
                        "账号密码登录时若 Steam 手机 App 弹出批准请求，点击批准即可完成登录，" +
                            "不必再输入验证码；输入验证码与手机批准两条路可同时等待，互不打断",
                        "登录等待时间由固定次数改为最长 30 分钟，中途离开再回来批准也能生效",
                        "登录、切换账号等关键操作均写入诊断记录，包含发起方式与完成途径，" +
                            "凭据内容仍会脱敏",
                        "Steam 常见登录错误码给出具体原因：账号密码错误、登录过于频繁、" +
                            "令牌验证码错误或过期等",
                        "登录被 Steam 限流时锁定按钮并倒数，避免反复点击延长封锁",
                        "「退出当前账号」「清空诊断日志」等弹窗改用应用内深色样式，" +
                            "清空日志前需二次确认"
                    )),
                    Group("修复", listOf(
                        "在 Steam 手机 App 中批准登录后，应用没有响应、停留在验证码输入页",
                        "账号密码登录失败时不写入诊断记录，出问题无法追溯",
                        "免手动确认说明弹窗内容超出屏幕时无法滚动到底部",
                        "登录后钱包与地区不显示，需手动刷新一次",
                        "价格按账号实际币种显示，非人民币账号不再显示成人民币符号"
                    ))
                )
            ),
            Release(
                version = "1.0.8",
                date = "2026-12-11",
                groups = listOf(
                    Group("新增", listOf(
                        "「我的」页显示账号所在的国家/地区，换区后点头像更新即可看到最新值",
                        "库存页显示 Steam 钱包余额，与卡片列表一起随下拉刷新更新",
                        "头像底部新增「点击更新」，点一下即可拉取最新的昵称、头像与地区，" +
                            "有变化的项目会同步到库存页"
                    )),
                    Group("修复", listOf(
                        "价格按账号实际币种显示。此前一律按人民币处理，" +
                            "港区、欧元区等账号会把「HK\$ 1.50」显示成「¥ 1.50」",
                        "价格走势图跟随账号币种，不再固定显示人民币",
                        "预计到手金额改为按分累加，多张卡合计不再出现分位误差"
                    ))
                )
            ),
            Release(
                version = "1.0.7",
                date = "2026-12-11",
                groups = listOf(
                    Group("修复", listOf(
                        "上架卡牌不再被 Steam 拒绝。此前所有请求都被当作异常流量挡下，" +
                            "表现成「限流」或「物品上架出现问题」，重试与等待都无效",
                        "扫码登录后保存的登录凭据缺少必要信息，导致挂单失败；" +
                            "现在会等到凭据完整再保存",
                        "价格走势图恢复显示。此前该接口一直返回错误，走势区域始终无数据",
                        "上架间隔由每张 4 秒缩短到 2 秒"
                    ))
                )
            ),
            Release(
                version = "1.0.6",
                date = "2026-12-10",
                groups = listOf(
                    Group("新增", listOf(
                        "操作日志：记录页面切换、按钮点击、返回操作等行为，便于复现问题",
                        "库存缓存：冷启动时先显示上次的卡片，不再空白等网络",
                        "价格走势支持近一周、近一月、近一年、总览四档，时间格式随档位变化",
                        "价格走势配色与 Steam 一致：绿色价格线、蓝色成交量柱、双轴标注",
                        "诊断导出增加异常摘要，按时间倒序排列，失败记录一眼可见"
                    )),
                    Group("调整", listOf(
                        "登录页默认进入账号密码登录，扫码登录改为点选切换",
                        "二维码白边收紧，尺寸加大，更接近 Steam 官网样式",
                        "导出报告保存到「下载/SteamCardSeller诊断日志」，不再弹分享面板",
                        "应用启动即开始记录日志（含启动崩溃），不再等隐私条款同意",
                        "崩溃或连续登录失败时自动存一份报告，方便反馈问题",
                        "最低支持版本提升到 Android 10"
                    )),
                    Group("修复", listOf(
                        "从登录页返回会退出应用而非回到上一页",
                        "上架失败的卡仍被勾选，导致底部总价一直显示「查询中」",
                        "取价失败时无法区分限流与真的无人成交",
                        "切换账号时清 Cookie 阻塞界面造成的卡顿",
                        "返回箭头方向错误，六个页面统一为左向箭头",
                        "弹窗底部露出方形灰角",
                        "检查更新、开源许可等页面返回行为不一致",
                        "移除已删除按钮对应的过时提示文案"
                    ))
                )
            ),
            Release(
                version = "1.0.6-beta 2",
                date = "2026-12-10",
                groups = listOf(
                    Group("调整", listOf(
                        "库存统计改为按实物张数计算，与「已选」数字口径一致，不再出现对不上的两个数字",
                        "新增数量说明：列表条目数与实物张数不同时，点统计行右侧的问号可查看原因",
                        "首张上架失败的等待时间缩短一半，限流后每张卡的间隔缩到 1 秒"
                    ))
                )
            ),
            Release(
                version = "1.0.6-beta 1",
                date = "2026-12-10",
                groups = listOf(
                    Group("调整", listOf(
                        "上架失败后的重试间隔缩短到数秒，不再逐张长时间等待",
                        "同一批内确认被限流后，后续卡不再重复重试",
                        "上架过程中的提示只保留必要信息",
                        "全部失败时不再提示去 Steam App 确认",
                        "价格查询期间的选中文案统一显示「价格查询中…」，不再显示估算金额",
                        "价格查询进度标明按「种」计数，与卡牌张数区分"
                    ))
                )
            ),
            Release(
                version = "1.0.5",
                date = "2026-12-10",
                groups = listOf(
                    Group("改进", listOf(
                        "不再显示 SteamID。它是账号的唯一标识，在他人面前或截图分享时会暴露身份"
                    )),
                    Group("修复", listOf(
                        "修复打开应用即闪退的问题"
                    ))
                )
            ),
            Release(
                version = "1.0.4",
                date = "2026-12-10",
                groups = listOf(
                    Group("新增", listOf(
                        "库存页支持下拉刷新",
                        "上架成功但尚未确认的卡牌会标记「待确认」并排到列表后方，挂卡期间新掉落的卡不会再被埋没",
                        "价格获取失败时会显示具体原因，并可单独点「重新获取价格」重试，不必重刷整页"
                    )),
                    Group("改进", listOf(
                        "头像改为圆角，去掉了此前的环形描边",
                        "对话框改为与整体风格一致的深色圆角样式",
                        "诊断记录补充了限流重试、网页登录失败、自动确认结果与设备环境信息，问题定位更准",
                        "导出诊断报告前会先说明报告包含哪些内容"
                    )),
                    Group("修复", listOf(
                        "免手动确认的帮助页滚到底后无法再向上滑动的问题",
                        "「关于」页的开源许可改为独立页面，与其他条目一致",
                        "隐私条款里指引的诊断记录入口位置已更正"
                    ))
                )
            ),
            Release(
                version = "1.0.3",
                date = "2026-12-09",
                groups = listOf(
                    Group("修复", listOf(
                        "修复挂出价与 Steam 确认页显示不一致的问题。此前按 15% 一刀切估算手续费，实际 Steam 的手续费有最低金额限制，导致应用显示的挂出价和 Steam 上的实际价格对不上",
                        "挂出价改按 Steam 实际的手续费规则计算，手续费下限与费率会随你的钱包和游戏实际情况自动获取",
                        "价格低于 Steam 最低挂单价时自动抬到允许的最低价，不再被 Steam 拒绝",
                        "列表与详情页改为同时显示「买家付多少」和「实收多少」，口径与 Steam 挂单页一致"
                    )),
                    Group("调整", listOf(
                        "诊断记录改为默认开启，登录前不会记录任何内容",
                        "诊断记录会先按当前账号的真实凭据逐字脱敏，再写入本机",
                        "更新日志改为独立页面，样式与其他页面统一",
                        "移除「关于」页里的功能介绍与检查更新入口",
                        "隐私条款中醒目说明诊断记录的用途与脱敏方式"
                    ))
                )
            ),
            Release(
                version = "1.0.2",
                date = "2026-12-09",
                groups = listOf(
                    Group("修复", listOf(
                        "修复昵称显示成登录账号的问题。此前在离线或获取昵称失败时，头像旁会显示成你的登录名，现在始终显示 Steam 昵称",
                        "旧版本存下的错误昵称会在启动时自动清理，联网后重新获取正确昵称",
                        "修复诊断报告无法导出的问题",
                        "批量上架时若被 Steam 限流会自动等待重试，不再整批中断"
                    )),
                    Group("新增", listOf(
                        "「关于」页新增隐私条款入口，可随时查看完整条款"
                    ))
                )
            ),
            Release(
                version = "1.0.1",
                date = "2026-12-09",
                groups = listOf(
                    Group("修复", listOf(
                        "免手动确认此前无法生效，上架后不再需要逐条到 Steam App 确认",
                        "自动确认只处理自己挂出的订单，不会误确认其他待确认事项",
                        "自动确认改用 Steam 服务器时间计算确认凭据，不再受本机时间偏差影响",
                        "挂出价格改按 Steam 实际的手续费规则计算，实际挂出价不再高于你设定的价格",
                        "价格解析改用精确计算，¥0.29 这类价格不再被少算一分钱",
                        "修复诊断报告无法导出的问题",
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
                        "登录凭据与令牌密钥加密后仅保存在本机",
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
