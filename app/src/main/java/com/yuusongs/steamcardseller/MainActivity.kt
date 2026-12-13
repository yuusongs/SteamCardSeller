package com.yuusongs.steamcardseller

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLDecoder
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToLong

class MainActivity : AppCompatActivity() {

    private lateinit var loginPanel: View
    private lateinit var mainPanel: View
    private lateinit var webView: WebView
    private lateinit var qrGroup: View
    private lateinit var passwordGroup: View
    private lateinit var loginModeQr: TextView
    private lateinit var loginModePassword: TextView
    private lateinit var qrImage: ImageView
    private lateinit var qrHint: TextView
    private lateinit var qrRefresh: Button
    private lateinit var qrCopy: Button
    private lateinit var accountInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var passwordToggle: android.widget.ImageButton
    /** 密码当前是否以明文显示。 */
    private var passwordVisible = false
    private lateinit var guardInput: EditText
    private lateinit var guardHint: TextView
    private lateinit var loginBtn: Button
    private lateinit var loginStatus: TextView
    private lateinit var fallbackWebBtn: Button

    private lateinit var inventoryPage: View
    private lateinit var profilePage: View
    private lateinit var avatarImage: ImageView
    private lateinit var nicknameText: TextView
    private lateinit var steamIdText: TextView
    private lateinit var profileAvatar: ImageView
    private lateinit var profileNickname: TextView
    private lateinit var profileSteamId: TextView
    private lateinit var profileRegion: TextView
    private lateinit var avatarUpdateOverlay: View
    private lateinit var avatarUpdateIcon: ImageView
    private lateinit var avatarUpdateLabel: TextView
    private lateinit var walletRow: View
    private lateinit var walletBalanceText: TextView
    /** 头像旁的在线状态：内容取自 Steam 资料页 XML，不做本地推测。 */
    private lateinit var onlineStatePill: TextView
    private lateinit var walletToggle: android.widget.ImageButton

    /**
     * 钱包金额当前是否可见。
     *
     * 只影响**显示**，不影响数据：余额始终在 [Currency.walletBalanceCents] 里更新，
     * 隐藏期间刷新也会正常写入，取消隐藏时立即展示最新值。
     * 这样「隐藏着卖了卡 → 刷新 → 取消隐藏」拿到的就是新金额，不会出现旧值。
     */
    private var walletVisible = true
    /** 正在刷新资料，防止连点重复请求。 */
    private var profileRefreshing = false
    /**
     * 本次登录的发起方式。
     *
     * 不能靠 credSession 是否为 null 判断：它在流程中间会被清空，
     * 清空之后再判断就一律显示成「扫码」，与实际不符。
     * 扫码与账号密码最终都走同一套轮询（用户可能都是点 App 批准），
     * 但发起点不同，排查时需要能区分。
     */
    private var loginMethodLabel = ""

    /** 本次登录是否由 Steam App 里的「批准」完成（而非输入验证码）。 */
    private var approvedInApp = false

    /** 本次登录过程中是否提交过验证码。 */
    private var guardCodeSubmitted = false

    /** 登录失效提示只弹一次，避免批量操作时反复打扰。 */
    private var authExpiredNotified = false

    /** 库存缓存的最长可用时间：超过即视为过期，冷启动不再展示。 */
    private val CACHE_MAX_AGE_MS = 30 * 60 * 1000L
    /** 正在静默续期，避免多个 401 并发触发重复续期。 */
    private var authRefreshInFlight = false
    private lateinit var normalOptions: LinearLayout
    private lateinit var foilOptions: LinearLayout
    private lateinit var filterAll: TextView
    private lateinit var filterNormal: TextView
    private lateinit var filterFoil: TextView
    private lateinit var selectAllBtn: TextView
    private lateinit var statsView: TextView
    private lateinit var cardList: RecyclerView
    private lateinit var bottomSellBar: View
    private lateinit var selectionSummary: TextView
    private lateinit var selectionEstimate: TextView
    private lateinit var sellBtn: Button
    private lateinit var navInventory: View
    private lateinit var navProfile: View
    private lateinit var autoConfirmSwitch: SwitchCompat
    private lateinit var identitySecretInput: EditText

    private lateinit var adapter: CardAdapter
    private val allItems = mutableListOf<CardItem>()

    /**
     * 已上架、尚未确认的资产：assetId 集合，持久化到本机。
     *
     * 之所以要落盘而不只放内存：上架与确认之间可能隔着很长的等待，
     * 期间应用被杀、设备重启都会让内存标记丢失，用户就再也看不到哪些还没确认。
     *
     * 维护规则：
     * - 上架成功 → 加入集合；
     * - 刷新后该资产已不在库存 → 说明挂单成交或已被移除，从集合剔除；
     * - 上架失败不记录，列表恢复成未上架的样子。
     */
    private val pendingAssetIds = mutableSetOf<String>()

    private lateinit var swipeRefresh: androidx.swiperefreshlayout.widget.SwipeRefreshLayout

    private fun pendingPrefs() = getSharedPreferences("pending_assets", MODE_PRIVATE)

    private fun loadPendingAssets(steamId: String) {
        pendingAssetIds.clear()
        if (steamId.isBlank()) return
        pendingPrefs().getStringSet(keyFor(steamId), emptySet())
            ?.let { pendingAssetIds.addAll(it) }
    }

    private fun savePendingAssets() {
        if (steamId.isBlank()) return
        pendingPrefs().edit()
            .putStringSet(keyFor(steamId), pendingAssetIds.toSet())
            .apply()
    }

    private fun keyFor(steamId: String) = "pending_$steamId"
    private var api: SteamApi? = null
    private var steamId = ""
    private var sessionId = ""
    private var cookies = ""

    /**
     * 是否已经因登录失败而自动导出过报告。
     *
     * 用户反复重试的耐心有限，没必要等到积累若干次才留证据；
     * 第一次失败就落一份，后续再失败也不重复生成，避免刷屏。
     */
    private var loginFailExported = false

    /**
     * 「切换账号 → 添加账号」流程中暂存的原账号快照。
     *
     * resetSessionForLogin 会清空内存与持久化凭据，若不在这里留一份，
     * 用户一旦从这个登录页返回，原账号就再也找不回来，只能重登。
     * 非 null 同时表示「当前正处于添加账号流程」。
     */
    private var addAccountBackup: StoredAccount? = null

    /** 本实例是「添加账号」启动的，同意隐私条款后需直接进登录页。 */
    private var pendingStartAdd = false

    private lateinit var loginBackBar: android.view.View

    /**
     * 登录失败统一处理。
     *
     * 登录是进入应用的唯一入口，任何形态的失败都意味着用户可能彻底用不了，
     * 因此这里集中做两件事：记日志、首次失败时自动把报告存到公共目录。
     */
    private fun onLoginFailed() {
        if (loginFailExported) return
        loginFailExported = true
        Diagnostics.autoExportToPublic(this, "登录失败")
    }
    private var accountName = ""
    private var refreshToken = ""
    private var currentAccount: StoredAccount? = null
    private var loadingAccount = false
    private var authJob: Job? = null
    private var qrSession: SteamAuth.QrSession? = null
    private var credSession: SteamAuth.CredSession? = null
    private var pendingAccount = ""
    private var normalModeIndex = 0
    private var foilModeIndex = 0
    private var filterMode = 0 // 0=全部 1=普通 2=闪卡
    private var refreshing = false
    private var inventoryRequestId = 0L

    private val normalLabels = listOf("抢最低", "最低价", "中位价")
    private val foilLabels = listOf("暂不卖", "抢最低", "最低价", "中位价")

    private val securePreferences by lazy { SecurePreferences(this) }
    private val accountStore by lazy { AccountStore(this) }
    private lateinit var accountSwitchLauncher: ActivityResultLauncher<Intent>
    private fun prefs() = securePreferences

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        accountSwitchLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == RESULT_OK) {
                val data = result.data
                if (data?.getBooleanExtra(AccountSwitchActivity.EXTRA_ADD_ACCOUNT, false) == true) {
                    prepareAddAccount()
                } else {
                    data?.getStringExtra(AccountSwitchActivity.EXTRA_STEAM_ID)?.let { selectedId ->
                        if (selectedId != steamId) {
                            persistCurrentAccount()
                            accountStore.setCurrent(selectedId)
                            accountStore.getCurrentAccount()?.let { applyAccount(it) }
                        }
                    }
                }
            }
        }

        Diagnostics.init(this)

        setContentView(R.layout.activity_main)
        bindViews()
        setupOptions()
        setupListeners()

        adapter = CardAdapter(
            mutableListOf(),
            onItemClick = {
                Diagnostics.log("点击 · 打开卡片详情")
                showCardDetail(it)
            },
            onSelectionChanged = { updateSelectionSummary() },
            modeProvider = { modeFor(it) },
            onRetryPrice = { retryCardPrice(it) }
        )
        cardList.layoutManager = LinearLayoutManager(this)
        cardList.adapter = adapter

        // 由切换账号页带 EXTRA_START_ADD 启动时，直接进入添加账号流程
        if (savedInstanceState == null &&
            intent?.getBooleanExtra(AccountSwitchActivity.EXTRA_START_ADD, false) == true
        ) {
            intent.removeExtra(AccountSwitchActivity.EXTRA_START_ADD)
            pendingStartAdd = true
        }

        PrivacyNotice.show(this) {
            // 用户同意隐私条款后才开始记录诊断日志
            Diagnostics.onPrivacyAccepted(this)
            // 设备环境快照只写一次（含 WebView 内核版本），
            // 老版本 WebView 是网页登录失败的常见根因，排障时需要先看这一行。
            Diagnostics.logDeviceSnapshot(webViewVersionName())
            if (pendingStartAdd) {
                // 添加账号：不恢复原账号，直接展示登录页
                pendingStartAdd = false
                prepareAddAccountForNewInstance()
            } else {
                restoreSession()
            }
        }
    }

    private fun restoreSession() {
        // 先修旧版本留下的脏数据：昵称字段里存的是账户名（登录标识）而非社区昵称。
        // 不清掉的话，离线进入时昵称位置会一直显示成登录名。
        try {
            accountStore.purgeAccountNameAsNickname()
        } catch (_: Exception) {
            // 清理失败不应影响启动
        }
        val savedAccount = try {
            accountStore.migrateLegacyIfNeeded()
        } catch (_: Exception) {
            // Keystore or storage failure must never crash the app on launch.
            null
        }
        if (savedAccount != null) {
            applyAccount(savedAccount)
        } else {
            // 默认进入账号密码登录：不再自动开扫码，
            // 用户点「扫码登录」时才去拉二维码，避免白白发一次请求。
            showLogin()
        }
    }

    override fun onPause() {
        try {
            persistCurrentAccount()
        } catch (_: Exception) {
            // Ignore storage failures while leaving the screen.
        }
        super.onPause()
    }

    override fun onStop() {
        // onStop is the last callback before the process may be killed, so persist here
        // as well; the write is synchronous, so a swipe-away cannot lose the login state.
        try {
            persistCurrentAccount()
        } catch (_: Exception) {
            // Ignore storage failures while leaving the screen.
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Activity 实例被复用时从这里进来：切换账号页发起了「添加账号」
        if (intent.getBooleanExtra(AccountSwitchActivity.EXTRA_START_ADD, false)) {
            intent.removeExtra(AccountSwitchActivity.EXTRA_START_ADD)
            prepareAddAccount()
        }
    }

    override fun onDestroy() {
        Diagnostics.log("MainActivity 销毁")
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // 切后台再回来时不要重新生成二维码：保留当前会话和已显示的码，
        // 否则用户刚截的图会失效。只有会话已经结束才重新拉取。
        if (qrSession != null && authJob?.isActive == true) return
        // 只有停在扫码面板时才恢复扫码；用密码登录时不该凭空拉二维码
        if (qrGroup.visibility == View.VISIBLE && qrSession != null) {
            startQrLogin()
        }
    }

    private fun applyAccount(account: StoredAccount, refresh: Boolean = true) {
        try {
            applyAccountInternal(account, refresh)
            Diagnostics.log(
                "切换账号 · 完成（刷新=${if (refresh) "是" else "否"}）"
            )
        } catch (e: Exception) {
            // Never let a storage/Keystore failure crash the app; fall back to the login page.
            // 但必须留痕：这里一旦失败就会被退回登录页，
            // 不记录的话用户只会看到「突然要重新登录」，无从判断是凭据损坏还是别的原因。
            Diagnostics.logFailure("切换账号 · 失败并退回登录页", e)
            loadingAccount = false
            resetSessionForLogin()
        }
    }

    /**
     * @param refresh 是否联网刷新库存与资料。
     *   取消「添加账号」时要恢复原账号，但不能再打一次网络请求——
     *   用户刚拿到的价格与勾选状态都在内存里，重刷等于把它们丢掉。
     */
    private fun applyAccountInternal(account: StoredAccount, refresh: Boolean = true) {
        loadingAccount = true
        inventoryRequestId++
        refreshing = false
        authJob?.cancel()
        // 清 Cookie 是同步磁盘操作，放在主线程会明显卡顿（切换账号尤其明显），
        // 挪到后台执行；本方法随后会立刻用新账号的 Cookie 覆盖，不存在竞态问题。
        lifecycleScope.launch(Dispatchers.IO) {
            CookieManager.getInstance().removeAllCookies(null)
        }
        steamId = account.steamId
        sessionId = account.sessionId
        cookies = account.cookies
        refreshToken = account.refreshToken
        accountName = account.accountName
        loadPendingAssets(account.steamId)
        // 双保险：加载账号时若昵称恰好等于账户名，说明是旧版本写入的脏数据，
        // 直接丢弃，等联网抓取真实社区昵称后回填。
        currentAccount = if (
            account.nickname.isNotBlank() &&
            account.nickname.trim() == account.accountName.trim()
        ) {
            account.copy(nickname = "")
        } else {
            account
        }
        api = SteamApi(cookies).also { it.onAuthExpired = { handleAuthExpired() } }
        // 登记本账号的真实敏感值，写日志前会逐字替换成 ***
        registerSensitiveValues()

        prefs().edit()
            .putString("cookies", cookies)
            .putString("steamId", steamId)
            .putString("sessionId", sessionId)
            .putString("refreshToken", refreshToken)
            .putString("accountName", accountName)
            .putString("identitySecret", account.identitySecret)
            .putBoolean("autoConfirm", account.autoConfirm)
            .putInt("normalMode", account.normalMode)
            .putInt("foilMode", account.foilMode)
            .apply()

        autoConfirmSwitch.isChecked = account.autoConfirm
        identitySecretInput.setText(account.identitySecret)
        setupOptions()
        // 恢复列表：
        // - 联网刷新时先铺本地缓存，界面立刻有内容（冷启动不再空白数秒）；
        // - 不刷新时（取消添加账号）列表本来就还在内存里，直接保留，
        //   绝不 clear，否则用户刚拿到的价格和勾选会全部丢失。
        if (refresh) {
            val snapshot = InventoryCache.loadSnapshot(this, account.steamId)
            allItems.clear()
            adapter.items.clear()
            // 缓存只用于「冷启动先有内容」，不能当成当前库存：
            // 期间可能已经卖掉、确认或撤单，卡片早已不在库存里。
            // 超过 30 分钟的快照直接丢弃，宁可从空白开始，也不展示过期数据；
            // 未过期的也清掉勾选与价格——那些是上一次的临时状态，
            // 沿用会导致「已卖掉的卡还打着勾、等着查价」。
            if (snapshot != null && snapshot.savedAt > 0 &&
                System.currentTimeMillis() - snapshot.savedAt <= CACHE_MAX_AGE_MS
            ) {
                // 只清掉「已上架」那些的勾选：它们可能已被卖掉或确认，
                // 沿用勾选会让用户以为还要再挂一次。
                // 未上架的保留勾选——用户重启后本来就是接着上架，
                // 一律清空等于每次都要重新勾一遍。
                snapshot.items.forEach { item ->
                    if (item.sellState != SellState.NONE) item.selected = false
                }
                allItems.addAll(snapshot.items)
                val mins = ((System.currentTimeMillis() - snapshot.savedAt) / 60000).coerceAtLeast(0)
                Diagnostics.log("库存缓存 · 命中 ${snapshot.items.size} 张 · 距今 ${mins} 分钟")
            } else if (snapshot != null) {
                val mins = ((System.currentTimeMillis() - snapshot.savedAt) / 60000).coerceAtLeast(0)
                Diagnostics.log("库存缓存 · 已过期（${mins} 分钟），已清除")
                InventoryCache.clear(this, account.steamId)
            } else {
                Diagnostics.log("库存缓存 · 无缓存")
            }
            applyFilter()
            updateSelectionSummary()
        }
        showMain()
        loadingAccount = false
        // 地区与钱包是独立于库存的数据，冷启动（不打网络）也要显示上一次的值。
        // 早先只在 refresh == true 的分支里初始化，覆盖安装后直接冷启动时
        // 这两块永远不会出现，看上去就像功能没做。
        applyRegionLabel()
        applyWalletBalance()
        // 冷启动也补一次地区与钱包：进程重启后内存里的值会丢，
        // 只画一次空数据等于什么都没做。不带刷新时这一步单独跑，不牵动库存。
        if (!refresh && steamId.isNotBlank() && api != null) {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    runCatching { api?.fetchPricingConfig() }
                }
                applyRegionLabel()
                applyWalletBalance()
            }
        }
        if (refresh) {
            loadProfile()
            // 币种与费率必须在查价之前就绪：查价用的是当前币种拼请求参数，
            // 价格也按当前钱包规则换算。若与库存并行，头几张卡会按默认的人民币
            // 计算，非人民币账号会算出错误的挂出价。
            // 这里先等它落地再刷新库存，代价只是一次网络往返，且发生在进库存页之前。
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    runCatching { api?.fetchPricingConfig() }
                }
                // 币种拿到后地区也就定了，顺手把「我的」页那一行刷出来。
                applyRegionLabel()
                applyWalletBalance()
                refreshInventory(silent = true)
            }
        }
    }

    /**
     * 把当前账号的真实敏感值登记到脱敏器。
     *
     * 诊断日志写入前会拿这些值做逐字替换，确保凭据即使出现在
     * Steam 返回的错误文本里也不会落盘。
     */
    private fun registerSensitiveValues() {
        val values = mutableListOf<String>()
        if (cookies.isNotBlank()) {
            values.add(cookies)
            // Cookie 是以 "; " 分隔的键值对，逐条拆开登记
            cookies.split(';').forEach { part ->
                val v = part.trim()
                if (v.isNotEmpty()) values.add(v)
                val eq = v.indexOf('=')
                if (eq > 0) values.add(v.substring(eq + 1).trim())
            }
        }
        if (sessionId.isNotBlank()) values.add(sessionId)
        if (refreshToken.isNotBlank()) values.add(refreshToken)
        if (steamId.isNotBlank()) values.add(steamId)
        if (accountName.isNotBlank()) values.add(accountName)
        val secret = identitySecretInput.text.toString().trim()
        if (secret.isNotBlank()) values.add(secret)
        Redactor.registerSecrets(values)
    }

    private fun persistCurrentAccount() {
        if (loadingAccount || !SteamApi.isValidSteamId64(steamId) || cookies.isBlank()) return
        val existing = currentAccount
        // 只用真正的社区昵称落库。账户名（登录标识）不是昵称，
        // 一旦用它兜底写进 nickname，离线再进来就会显示成登录名。
        val knownNickname = existing?.nickname?.takeIf { it.isNotBlank() && it != "Steam 玩家" }
        val account = StoredAccount(
            steamId = steamId,
            nickname = knownNickname ?: "",
            avatarUrl = existing?.avatarUrl ?: "",
            cookies = cookies,
            sessionId = sessionId,
            refreshToken = refreshToken.ifBlank { existing?.refreshToken.orEmpty() },
            accountName = accountName,
            identitySecret = identitySecretInput.text.toString().trim(),
            autoConfirm = autoConfirmSwitch.isChecked,
            normalMode = normalModeIndex,
            foilMode = foilModeIndex
        )
        accountStore.saveAccount(account)
        currentAccount = account
    }

    /**
     * 由切换账号页新起的实例进入添加流程。
     *
     * 与 prepareAddAccount 的区别：这里不需要备份原账号——
     * 原账号在返回栈下方的旧实例里完好保存，本实例只负责提供登录界面，
     * 取消时直接 finish 即可回到切换账号页。
     */
    private fun prepareAddAccountForNewInstance() {
        Diagnostics.log("进入添加账号 · 新实例")
        // 清 Cookie 是同步磁盘操作，放后台避免主线程卡顿
        lifecycleScope.launch(Dispatchers.IO) {
            CookieManager.getInstance().removeAllCookies(null)
        }
        resetSessionForLogin()
        loginBackBar.visibility = android.view.View.VISIBLE
    }

    private fun prepareAddAccount() {
        persistCurrentAccount()
        // 备份当前账号：resetSessionForLogin 会清空内存与持久化凭据，
        // 没有这份快照，用户取消添加后就再也回不到原账号。
        addAccountBackup = currentAccount ?: accountStore.listAccounts()
            .firstOrNull { it.steamId == steamId }
        Diagnostics.log("进入添加账号 · 原账号=${if (steamId.isBlank()) "无" else "有"}")
        resetSessionForLogin()
        loginBackBar.visibility = android.view.View.VISIBLE
    }

    /**
     * 从添加账号的登录页返回。
     *
     * 恢复进入添加流程前的账号；若当时就没有账号（首次使用），则回到切换账号页。
     * 关键在于不能把用户扔在登录页上——原实现的返回会直接退出应用。
     */
private fun cancelAddAccount() {
        // 取消添加账号：恢复原账号，然后结束本页，让切换账号页回到前台。
        //
        // 这里必须 finish()：切换账号页在发起添加时留在返回栈里，
        // 只有结束 MainActivity，用户才会真正「退回到上一页」，
        // 而不是先看到库存页、再按一次才回到切换账号页。
        // 恢复账号数据是为了让下次进入时仍是原账号，不是为了让界面停留。
        authJob?.cancel()
        Diagnostics.log("取消添加账号 · 返回上一页")
        loginBackBar.visibility = android.view.View.GONE
        val backup = addAccountBackup
        addAccountBackup = null
        if (backup != null) {
            accountStore.setCurrent(backup.steamId)
            restoreAccountState(backup)
        }
        finish()
    }

    /**
     * 只恢复账号数据，不改动界面也不联网。
     *
     * cancelAddAccount 随后会 finish()，界面即将被销毁，
     * 因此这里只需把内存与持久化状态还原，避免下次启动落到登录页。
     */
    private fun restoreAccountState(account: StoredAccount) {
        runCatching {
            steamId = account.steamId
            sessionId = account.sessionId
            cookies = account.cookies
            refreshToken = account.refreshToken
            accountName = account.accountName
            currentAccount = account
            api = SteamApi(account.cookies).also { it.onAuthExpired = { handleAuthExpired() } }
            persistCurrentAccount()
            loadingAccount = false
        }
    }



    private fun resetSessionForLogin() {
        loadingAccount = true
        inventoryRequestId++
        refreshing = false
        authJob?.cancel()
        lifecycleScope.launch(Dispatchers.IO) {
            CookieManager.getInstance().removeAllCookies(null)
        }
        api = null
        steamId = ""
        sessionId = ""
        cookies = ""
        refreshToken = ""
        accountName = ""
        currentAccount = null
        Redactor.clearSecrets()
        prefs().edit()
            .remove("cookies")
            .remove("steamId")
            .remove("sessionId")
            .remove("refreshToken")
            .remove("accountName")
            .remove("identitySecret")
            .remove("autoConfirm")
            .remove("normalMode")
            .remove("foilMode")
            .apply()
        autoConfirmSwitch.isChecked = false
        identitySecretInput.setText("")
        setupOptions()
        avatarImage.setImageResource(R.drawable.ic_avatar_placeholder)
        profileAvatar.setImageResource(R.drawable.ic_avatar_placeholder)
        nicknameText.text = "Steam 玩家"
        profileNickname.text = "Steam 玩家"
        steamIdText.text = ""
        profileSteamId.text = ""
        InventoryCache.clear(this, steamId)
        allItems.clear()
        adapter.items.clear()
        adapter.notifyDataSetChanged()
        updateSelectionSummary()
        showLogin()
        loadingAccount = false
    }

    private fun bindViews() {
        loginPanel = findViewById(R.id.loginPanel)
        mainPanel = findViewById(R.id.mainPanel)
        webView = findViewById(R.id.webView)
        loginBackBar = findViewById(R.id.loginBackBar)
        qrGroup = findViewById(R.id.qrGroup)
        passwordGroup = findViewById(R.id.passwordGroup)
        loginModeQr = findViewById(R.id.loginModeQr)
        loginModePassword = findViewById(R.id.loginModePassword)
        qrImage = findViewById(R.id.qrImage)
        qrHint = findViewById(R.id.qrHint)
        qrRefresh = findViewById(R.id.qrRefresh)
        qrCopy = findViewById(R.id.qrCopy)
        accountInput = findViewById(R.id.accountInput)
        passwordInput = findViewById(R.id.passwordInput)
        passwordToggle = findViewById(R.id.passwordToggle)
        // 显示/隐藏密码：切换 inputType 会重置光标位置与字体，需要手动恢复到末尾，
        // 否则用户输入到一半点一下「眼睛」，光标会跳回开头。
        passwordToggle.setOnClickListener {
            passwordVisible = !passwordVisible
            val sel = passwordInput.selectionEnd.coerceAtLeast(0)
            passwordInput.inputType = if (passwordVisible) {
                android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            passwordInput.setSelection(sel.coerceAtMost(passwordInput.text.length))
            passwordToggle.setImageResource(
                if (passwordVisible) R.drawable.ic_eye_visible else R.drawable.ic_eye_hidden
            )
            Diagnostics.log(if (passwordVisible) "点击 · 显示密码" else "点击 · 隐藏密码")
        }
        guardInput = findViewById(R.id.guardInput)
        guardHint = findViewById(R.id.guardHint)
        loginBtn = findViewById(R.id.loginBtn)
        loginStatus = findViewById(R.id.loginStatus)
        fallbackWebBtn = findViewById(R.id.fallbackWebBtn)

        inventoryPage = findViewById(R.id.inventoryPage)
        profilePage = findViewById(R.id.profilePage)
        avatarImage = findViewById(R.id.avatarImage)
        nicknameText = findViewById(R.id.nicknameText)
        steamIdText = findViewById(R.id.steamIdText)
        profileAvatar = findViewById(R.id.profileAvatar)
        // 更新入口挂在外层容器上：遮罩铺满整个头像区域，
        // 监听 ImageView 时点击会被遮罩吞掉，点了没反应。
        val avatarTarget = findViewById<android.view.View>(R.id.avatarUpdateTarget)
        avatarTarget.setOnClickListener {
            Diagnostics.log("点击 · 更新资料")
            refreshProfileOnly()
        }
        profileNickname = findViewById(R.id.profileNickname)
        profileSteamId = findViewById(R.id.profileSteamId)
        profileRegion = findViewById(R.id.profileRegion)
        avatarUpdateOverlay = findViewById(R.id.avatarUpdateOverlay)
        avatarUpdateIcon = findViewById(R.id.avatarUpdateIcon)
        avatarUpdateLabel = findViewById(R.id.avatarUpdateLabel)
        walletRow = findViewById(R.id.walletRow)
        walletBalanceText = findViewById(R.id.walletBalanceText)
        onlineStatePill = findViewById(R.id.onlineStatePill)
        walletToggle = findViewById(R.id.walletToggle)
        // 隐藏状态持久化：截图场景往往是临时决定，不该每次重启又露出来。
        walletVisible = !prefs().getBoolean("walletHidden", false)
        walletToggle.setOnClickListener {
            walletVisible = !walletVisible
            prefs().edit().putBoolean("walletHidden", !walletVisible).apply()
            Diagnostics.log(if (walletVisible) "点击 · 显示钱包金额" else "点击 · 隐藏钱包金额")
            applyWalletBalance()
        }
        // 更新条常驻在头像底部，启动时即显示。
        // 必须在 findViewById 之后设置：此前把这一行放在赋值之前，
        // lateinit 尚未初始化，一启动就崩。
        avatarUpdateOverlay.visibility = View.VISIBLE
        normalOptions = findViewById(R.id.normalOptions)
        foilOptions = findViewById(R.id.foilOptions)
        filterAll = findViewById(R.id.filterAll)
        filterNormal = findViewById(R.id.filterNormal)
        filterFoil = findViewById(R.id.filterFoil)
        selectAllBtn = findViewById(R.id.selectAllBtn)
        statsView = findViewById(R.id.statsView)
        // setupListeners 里会配置下拉刷新的配色，因此必须在这里一并绑定，
        // 不能在 setupListeners 之后才赋值，否则启动即抛 UninitializedPropertyAccessException。
        swipeRefresh = findViewById(R.id.swipeRefresh)
        cardList = findViewById(R.id.cardList)
        bottomSellBar = findViewById(R.id.bottomSellBar)
        selectionSummary = findViewById(R.id.selectionSummary)
        selectionEstimate = findViewById(R.id.selectionEstimate)
        sellBtn = findViewById(R.id.sellBtn)
        navInventory = findViewById(R.id.navInventory)
        navProfile = findViewById(R.id.navProfile)
        autoConfirmSwitch = findViewById(R.id.autoConfirmSwitch)
        identitySecretInput = findViewById(R.id.identitySecretInput)
    }

    private fun setupListeners() {
        loginModeQr.setOnClickListener {
            Diagnostics.log("点击 · 登录方式切到扫码")
            authJob?.cancel()
            qrGroup.visibility = View.VISIBLE
            passwordGroup.visibility = View.GONE
            loginModeQr.setBackgroundResource(R.drawable.bg_segment_active)
            loginModeQr.setTextColor(ContextCompat.getColor(this, R.color.blue))
            loginModePassword.setBackgroundColor(Color.TRANSPARENT)
            loginModePassword.setTextColor(ContextCompat.getColor(this, R.color.text_sub))
            loginStatus.text = ""
            startQrLogin()
        }
        loginModePassword.setOnClickListener {
            Diagnostics.log("点击 · 登录方式切到密码")
            authJob?.cancel()
            qrGroup.visibility = View.GONE
            passwordGroup.visibility = View.VISIBLE
            loginModePassword.setBackgroundResource(R.drawable.bg_segment_active)
            loginModePassword.setTextColor(ContextCompat.getColor(this, R.color.blue))
            loginModeQr.setBackgroundColor(Color.TRANSPARENT)
            loginModeQr.setTextColor(ContextCompat.getColor(this, R.color.text_sub))
            loginStatus.text = ""
            accountInput.setText(prefs().getString("lastAccount", "") ?: "")
        }
        qrRefresh.setOnClickListener {
            Diagnostics.log("点击 · 刷新登录二维码")
            startQrLogin()
        }
        qrCopy.setOnClickListener {
            Diagnostics.log("点击 · 复制登录链接")
            val url = qrSession?.challengeUrl ?: return@setOnClickListener
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Steam 登录链接", url))
            toast("登录链接已复制")
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.valvesoftware.android.steam.community"))
            } catch (_: Exception) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        }
        loginBtn.setOnClickListener {
            Diagnostics.log("点击 · 账号密码登录")
            startCredentialLogin()
        }
        fallbackWebBtn.setOnClickListener {
            Diagnostics.log("点击 · 网页登录（备用）")
            showWebLogin()
        }
        findViewById<android.view.View>(R.id.loginBack).setOnClickListener {
            Diagnostics.log("点击 · 登录页返回")
            cancelAddAccount()
        }
        // 系统返回键：处于「添加账号」的登录页时，退回原账号，
        // 而不是直接退出应用（原行为会让用户以为应用崩了，只能杀后台重登）。
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                Diagnostics.log(
                    "系统返回键 · 添加流程=${addAccountBackup != null}"
                )
                if (addAccountBackup != null) {
                    // 正处于添加账号流程：回到原账号，而不是退出应用
                    cancelAddAccount()
                } else {
                    // 其余情况交还系统：先禁用回调再派发，派发后恢复，
                    // 否则会被自身反复拦截，造成页面来回跳。
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })


        // 下拉刷新：此前提示文字已经承诺「下拉或点击右上角刷新库存」，
        // 但实际只实现了按钮，用户下拉没有反应。
        swipeRefresh.setColorSchemeColors(ContextCompat.getColor(this, R.color.accent))
        swipeRefresh.setProgressBackgroundColorSchemeColor(ContextCompat.getColor(this, R.color.surface_elevated))
        swipeRefresh.setDistanceToTriggerSync(160)
        swipeRefresh.setOnRefreshListener {
            Diagnostics.log("操作 · 下拉刷新库存")
            // 一次下拉同时做两件事：刷新卡片列表与刷新钱包余额。
            // 余额与库存内容无关（可能刚卖掉卡或充了值），但用户的心智模型
            // 就是「下拉一次，这个页面上的东西都是最新的」，所以不拆成两个入口。
            refreshInventory()
            refreshWalletBalance()
            refreshOnlineState()
        }
        filterAll.setOnClickListener {
            Diagnostics.log("点击 · 筛选全部")
            setFilter(0)
        }
        // 统计口径说明：条目数与实物张数可能不同，用户看到两个数字容易以为出错

        filterNormal.setOnClickListener {
            Diagnostics.log("点击 · 筛选普通卡")
            setFilter(1)
        }
        filterFoil.setOnClickListener {
            Diagnostics.log("点击 · 筛选闪卡")
            setFilter(2)
        }
        selectAllBtn.setOnClickListener {
            Diagnostics.log("点击 · 全选/取消全选")
            toggleSelectAll()
        }
        sellBtn.setOnClickListener {
            Diagnostics.log("点击 · 开始上架")
            // 登录已失效时直接拦住：此时每一张都会返回 401，
            // 让用户看着一整批红叉比当场说清楚更糟。
            if (authExpiredNotified) {
                toast("登录已过期，请到「我的」页退出后重新登录")
                loginStatus.text = "登录已过期，请重新登录"
                return@setOnClickListener
            }
            sellItems(allItems.filter { it.selected })
        }

        navInventory.setOnClickListener {
            Diagnostics.log("点击 · 底部导航：库存")
            showInventoryTab()
        }
        navProfile.setOnClickListener {
            Diagnostics.log("点击 · 底部导航：我的")
            showProfileTab()
        }
        findViewById<View>(R.id.aboutRow).setOnClickListener {
            Diagnostics.log("点击 · 进入关于页")
            startActivity(Intent(this, AboutActivity::class.java))
        }
        findViewById<Button>(R.id.confirmHelpBtn).setOnClickListener {
            Diagnostics.log("点击 · 查看免确认帮助")
            showConfirmHelp()
        }
        findViewById<TextView>(R.id.aboutVersionHint).text = "v${BuildConfig.VERSION_NAME}"
        findViewById<View>(R.id.diagnosticsRow).setOnClickListener {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        }
        findViewById<Button>(R.id.switchAccountBtn).setOnClickListener {
            persistCurrentAccount()
            Diagnostics.log("打开切换账号页")
            accountSwitchLauncher.launch(Intent(this, AccountSwitchActivity::class.java))
        }
        findViewById<Button>(R.id.logoutBtn).setOnClickListener {
            Diagnostics.log("点击 · 退出登录")
            confirmLogout()
        }

        autoConfirmSwitch.isChecked = prefs().getBoolean("autoConfirm", false)
        identitySecretInput.setText(prefs().getString("identitySecret", "") ?: "")
        autoConfirmSwitch.setOnCheckedChangeListener { _, checked ->
            prefs().edit().putBoolean("autoConfirm", checked).apply()
            persistCurrentAccount()
            if (checked && identitySecretInput.text.isNullOrBlank()) {
                toast("已开启免手动确认，但还需在下方填入令牌密钥；不填则仍需在 Steam App 手动确认")
            }
        }
        identitySecretInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) saveSecret()
        }
    }

    private fun setupOptions() {
        normalModeIndex = prefs().getInt("normalMode", 0).coerceIn(0, normalLabels.lastIndex)
        foilModeIndex = prefs().getInt("foilMode", 0).coerceIn(0, foilLabels.lastIndex)
        buildSegments(normalOptions, normalLabels, normalModeIndex, false) { index ->
            normalModeIndex = index
            prefs().edit().putInt("normalMode", index).apply()
            persistCurrentAccount()
            refreshSegments()
            onPricingChanged()
        }
        buildSegments(foilOptions, foilLabels, foilModeIndex, true) { index ->
            foilModeIndex = index
            prefs().edit().putInt("foilMode", index).apply()
            persistCurrentAccount()
            refreshSegments()
            onPricingChanged()
        }
    }

    private fun buildSegments(
        parent: LinearLayout,
        labels: List<String>,
        selected: Int,
        gold: Boolean,
        onSelect: (Int) -> Unit
    ) {
        parent.removeAllViews()
        labels.forEachIndexed { index, label ->
            val tv = TextView(this)
            tv.text = label
            tv.gravity = android.view.Gravity.CENTER
            tv.textSize = 11f
            tv.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = if (index == 0) 0 else dp(2)
                marginEnd = if (index == labels.lastIndex) 0 else dp(2)
            }
            tv.setOnClickListener { onSelect(index) }
            parent.addView(tv)
        }
        refreshSegments()
    }

    private fun refreshSegments() {
        styleSegments(normalOptions, normalLabels, normalModeIndex, false)
        styleSegments(foilOptions, foilLabels, foilModeIndex, true)
    }

    private fun styleSegments(parent: LinearLayout, labels: List<String>, selected: Int, gold: Boolean) {
        for (i in labels.indices) {
            val tv = parent.getChildAt(i) as? TextView ?: continue
            val active = i == selected
            tv.setBackgroundResource(
                when {
                    !active -> android.R.color.transparent
                    gold -> R.drawable.bg_segment_active_gold
                    else -> R.drawable.bg_segment_active
                }
            )
            tv.setTextColor(
                ContextCompat.getColor(
                    this,
                    when {
                        active && gold -> R.color.gold
                        active -> R.color.blue
                        else -> R.color.text_sub
                    }
                )
            )
        }
    }

    private fun onPricingChanged() {
        adapter.notifyDataSetChanged()
        updateSelectionSummary()
    }

    private fun modeFor(item: CardItem): Int {
        if (!item.isFoil) return normalModeIndex
        return when (foilModeIndex) {
            0 -> -1
            1 -> 0
            2 -> 1
            else -> 2
        }
    }

    // ---------- 登录 ----------

    private fun showLogin() {
        Diagnostics.log("界面 · 切换到登录页")
        webView.visibility = View.GONE
        loginPanel.visibility = View.VISIBLE
        mainPanel.visibility = View.GONE
        // 每次进入登录页都回到「账号密码」这个默认起点
        resetToPasswordLogin()
    }

    private fun showMain() {
        Diagnostics.log("界面 · 切换到主页面")
        loginPanel.visibility = View.GONE
        webView.visibility = View.GONE
        mainPanel.visibility = View.VISIBLE
        // 昵称位不显示账户名：账户名是登录标识，扫码登录时 Steam 返回的就是它。
        // 真正可用的昵称由 loadProfile() 抓取后填入，这里先留空占位。
        nicknameText.text = currentAccount?.nickname?.takeIf { it.isNotBlank() } ?: "Steam 玩家"
        profileNickname.text = currentAccount?.nickname?.takeIf { it.isNotBlank() } ?: "Steam 玩家"
        setSteamIdLabel()
        setSteamIdLabel()
        showInventoryTab()
    }

    @SuppressLint("SetJavaScriptEnabled")
    /**
     * 把登录面板重置为默认状态：账号密码页在前、选中。
     *
     * 布局已按密码优先排布，这里负责清掉可能残留的扫码会话与二维码，
     * 保证每次进入登录页都是同一个起点。
     */
    private fun resetToPasswordLogin() {
        authJob?.cancel()
        qrSession = null
        qrGroup.visibility = View.GONE
        passwordGroup.visibility = View.VISIBLE
        loginModePassword.setBackgroundResource(R.drawable.bg_segment_active)
        loginModePassword.setTextColor(ContextCompat.getColor(this, R.color.blue))
        loginModeQr.setBackgroundColor(Color.TRANSPARENT)
        loginModeQr.setTextColor(ContextCompat.getColor(this, R.color.text_sub))
        loginStatus.text = ""
    }

    private fun showWebLogin() {
        authJob?.cancel()
        loginPanel.visibility = View.GONE
        webView.visibility = View.VISIBLE
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        // 网页登录是一条独立的失败路径：加载失败、证书错误、渲染进程崩溃
        // 都不会抛出 Java 异常，只能靠 WebViewClient 回调感知，必须逐项记录，
        // 否则用户只会看到「登录没反应」，无从排查。
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                tryGrabCookies()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                val host = request?.url?.host.orEmpty()
                val desc = error?.description?.toString().orEmpty()
                val code = error?.errorCode ?: -1
                Diagnostics.log("网页登录加载失败 · $host · 错误码 $code · $desc")
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                val host = request?.url?.host.orEmpty()
                val path = request?.url?.path.orEmpty()
                val status = errorResponse?.statusCode ?: -1
                // 只记主文档的 HTTP 错误，静态资源失败对登录影响有限，避免刷屏
                if (request?.isForMainFrame == true) {
                    Diagnostics.log("网页登录返回异常状态 · $host$path · HTTP $status")
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                Diagnostics.log(
                    "网页登录渲染进程终止 · 崩溃=${detail?.didCrash() ?: false} · " +
                        "优先级=${detail?.rendererPriorityAtExit() ?: -1}"
                )
                return false
            }
        }
        Diagnostics.log("网页登录开始 · WebView ${webViewVersionName()}")
        webView.loadUrl("https://steamcommunity.com/login/home/")
    }

    /** 读取 WebView 内核版本：老版本内核是网页登录失败的常见根因。 */
    private fun webViewVersionName(): String = try {
        val info = android.webkit.WebView.getCurrentWebViewPackage()
        if (info == null) "unknown"
        else "${info.packageName} ${info.versionName}"
    } catch (e: Exception) {
        "unknown"
    }

    /**
     * 从 WebView 抓取登录 Cookie。
     *
     * 不能抓到一次就收工：扫码完成时 Steam 会连续跳转几次
     * （login/settoken → 站点首页），sessionid 与 steamLoginSecure 先到，
     * steamCountry 等会话 Cookie 往往后到。
     * 早先只在第一次 onPageFinished 抓一次并立即保存，
     * 存下的 Cookie 就缺了 steamCountry，进而导致挂单被 Steam 拒绝。
     * 因此这里每次都重新抓，抓到更新的内容就覆盖保存。
     */
    private fun tryGrabCookies() {
        val cm = CookieManager.getInstance()
        val cookie = cm.getCookie("https://steamcommunity.com") ?: return
        if (!cookie.contains("steamLoginSecure")) return
        val map = cookie.split("; ").associate {
            val i = it.indexOf('=')
            if (i < 0) "" to "" else it.substring(0, i) to it.substring(i + 1)
        }
        val secure = map["steamLoginSecure"] ?: return
        val id = URLDecoder.decode(secure, "UTF-8").substringBefore("||")
        if (id.isBlank()) return
        // steamRefresh_steam 在 login.steampowered.com 域下，与社区 Cookie 不同域，
        // 必须单独取一次，否则拿不到长期续期凭据，Cookie 到期只能重新登录。
        val refreshCookie = runCatching {
            CookieManager.getInstance().getCookie("https://login.steampowered.com")
        }.getOrNull()
        val refreshPair = refreshCookie
            ?.split("; ")
            ?.firstOrNull { it.startsWith("steamRefresh_steam=") }
        val newSessionId = map["sessionid"]?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString().replace("-", "")
        // 把长期续期凭据并入保存的 Cookie 串；已存在则不重复追加。
        val fullCookie = if (refreshPair != null && !cookie.contains("steamRefresh_steam=")) {
            "$cookie; $refreshPair"
        } else {
            cookie
        }
        // 内容没有变得更完整就不重复写盘。
        val changed = id != steamId || newSessionId != sessionId || fullCookie.length > cookies.length
        if (!changed) return
        sessionId = newSessionId
        cookies = fullCookie
        cm.flush()
        saveLogin(SteamAuth.LoginTokens(id, sessionId, fullCookie, "", ""))
    }

    private fun startQrLogin() {
        // 显式标记发起点：扫码与账号密码最终都走同一套轮询，
        // 但排查时需要知道用户是从哪条路进来的。
        loginMethodLabel = "扫码"
        guardCodeSubmitted = false
        approvedInApp = false
        authJob?.cancel()
        qrSession = null
        qrImage.setImageResource(android.R.color.transparent)
        qrHint.text = "正在获取 Steam 登录二维码…"
        loginStatus.text = ""
        authJob = lifecycleScope.launch {
            try {
                val session = withContext(Dispatchers.IO) { SteamAuth.beginQrSession() }
                qrSession = session
                renderQr(session.challengeUrl)
                qrHint.text = "请打开 Steam 手机 App 扫码，或在手机上确认登录"
                loginStatus.text = "等待 Steam 确认…"
                pollAndFinish(session.clientId, session.requestId, "", session.intervalSec)
            } catch (e: Exception) {
                if (isActive) {
                    // 扫码是主登录路径，失败时必须留痕：
                    // 用户往往就是卡在这一步，而此前这里是完全静默的。
                    Diagnostics.logFailure("扫码登录", e)
                    onLoginFailed()
                    qrHint.text = "二维码获取失败，请点刷新重试"
                    loginStatus.text = e.message ?: "网络异常"
                }
            }
        }
    }
    private fun renderQr(url: String) {
        try {
            // 用 HintType.MARGIN 把静区压到 1 个模块宽。
            // 默认的 4 个模块会在 512 像素图上留出约 40px 白边，
            // 再经 ImageView 缩放后看着就是一圈很厚的空白。
            // 保留 1 个模块既能贴合白底卡片，又不影响扫码识别。
            val hints = mapOf(EncodeHintType.MARGIN to 1)
            val matrix = QRCodeWriter().encode(
                url, BarcodeFormat.QR_CODE, 512, 512,
                hints as Map<EncodeHintType, Any>
            )
            val bmp = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
            for (x in 0 until matrix.width) {
                for (y in 0 until matrix.height) {
                    bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
                }
            }
            qrImage.setImageBitmap(bmp)
        } catch (_: Exception) {
            qrHint.text = "二维码绘制失败，请点刷新重试"
        }
    }

    private fun startCredentialLogin() {
        val account = accountInput.text.toString().trim()
        val password = passwordInput.text.toString()
        val code = guardInput.text.toString().trim()
        if (account.isBlank() || password.isBlank()) {
            loginStatus.text = "请输入 Steam 账号和密码"
            return
        }
        pendingAccount = account
        prefs().edit().putString("lastAccount", account).apply()
        loginMethodLabel = "账号密码"
        guardCodeSubmitted = false
        approvedInApp = false
        // 只记「是否已填验证码」，不记账号与密码本身。
        Diagnostics.log(
            "登录 · 开始账号密码认证 · 是否带验证码=${code.isNotBlank()} · " +
                "已有会话=${credSession != null}"
        )
        loginBtn.isEnabled = false
        loginStatus.text = "正在连接 Steam…"
        // 已经在轮询（等 App 批准）时，提交验证码不必另起任务：
        // 那样会打断正在等待的会话。这里直接补交验证码，
        // 让原本的轮询继续跑，两条路径谁先成功谁就用。
        // 只要还有未完成的认证会话，就一律复用它补交验证码，不看协程是否还活着。
        // 原先用 authJob.isActive 判断：一旦轮询协程因为任何原因结束，
        // 这里就会走到下面的「重新登录」分支，把会话整个作废，
        // 用户粘贴令牌后又被推一次批准请求，来回打转。
        val pendingSession = credSession
        if (pendingSession != null && code.isNotBlank() &&
            (pendingSession.guardTypes.contains(2) || pendingSession.guardTypes.contains(3))
        ) {
            loginBtn.isEnabled = false
            loginBtn.text = "正在提交验证码…"
            lifecycleScope.launch {
                try {
                    val codeType = if (pendingSession.guardTypes.contains(3)) 3 else 2
                    guardCodeSubmitted = true
                    Diagnostics.log("登录 · 提交验证码（轮询进行中）· 类型 $codeType")
                    withContext(Dispatchers.IO) {
                        SteamAuth.submitGuardCode(
                            pendingSession.clientId, pendingSession.steamId, code, codeType
                        )
                    }
                    Diagnostics.log("登录 · 验证码已提交，等待会话状态")
                    loginStatus.text = "验证码已提交，正在登录…"
                    // 若原轮询已不在运行，补交验证码后必须重新接管等待，
                    // 否则码提交对了也没人去取会话结果。
                    if (authJob?.isActive != true) {
                        authJob = lifecycleScope.launch {
                            try {
                                pollAndFinish(
                                    pendingSession.clientId, pendingSession.requestId,
                                    account, pendingSession.intervalSec
                                )
                            } catch (e: Exception) {
                                Diagnostics.logFailure("登录 Steam（等待会话）", e)
                                loginStatus.text = e.message ?: "登录失败"
                                loginBtn.isEnabled = true
                                loginBtn.text = "登录 Steam"
                            }
                        }
                    }
                } catch (e: Exception) {
                    Diagnostics.logFailure("登录 Steam（提交验证码）", e)
                    loginStatus.text = e.message ?: "验证码提交失败"
                    loginBtn.isEnabled = true
                    loginBtn.text = "提交验证码并登录"
                }
            }
            return
        }
        authJob?.cancel()
        authJob = lifecycleScope.launch {
            try {
                // 已经在等验证码时，不要再走一次账号密码认证：
                // 那会让 Steam 把这次当成新的登录尝试（可能触发节流），
                // 也会丢掉已有的 clientId / requestId。直接复用会话补交验证码即可。
                val existing = credSession
                if (existing != null && code.isNotBlank() &&
                    (existing.guardTypes.contains(2) || existing.guardTypes.contains(3))
                ) {
                    loginBtn.text = "正在提交验证码…"
                    val codeType = if (existing.guardTypes.contains(3)) 3 else 2
                    Diagnostics.log(
                        "登录 · 提交验证码 · 类型 $codeType · 长度 ${code.length} · " +
                            "是否纯数字 ${code.all { it.isDigit() }}"
                    )
                    withContext(Dispatchers.IO) {
                        SteamAuth.submitGuardCode(existing.clientId, existing.steamId, code, codeType)
                    }
                    Diagnostics.log("登录 · 验证码已通过 Steam 校验，开始等待会话状态")
                    pollAndFinish(existing.clientId, existing.requestId, account, existing.intervalSec)
                    return@launch
                }

                val session = withContext(Dispatchers.IO) {
                    SteamAuth.beginCredentialsSession(account, password)
                }
                credSession = session
                // 三种二次验证来源：
                //   2 = 邮箱验证码、3 = 手机令牌 5 位码、4 = 手机 App 一键确认。
                // 只有前两种需要用户输入，且仅在「还没输入过」时才要输入框；
                // 没有绑定任何验证方式（三者都没有）的账号会直接进入轮询。
                val hasCodeGuard = session.guardTypes.any { it == 2 || it == 3 }
                if (hasCodeGuard && code.isBlank()) {
                    guardInput.visibility = View.VISIBLE
                    guardHint.visibility = View.VISIBLE
                    guardHint.text = if (session.guardTypes.contains(3)) {
                        "请输入 Steam 手机令牌当前显示的 5 位验证码"
                    } else {
                        "请输入 Steam 邮箱收到的最新验证码"
                    }
                    loginStatus.text = "需要二次验证"
                    loginBtn.text = "提交验证码并登录"
                    loginBtn.isEnabled = true
                    // 关键：不能停在这里等用户输码。
                    // 发起账号密码登录时 Steam 会同时推一条「是否批准登录」到手机 App，
                    // 用户在 App 里点批准后会话其实已经可用，不需要验证码。
                    // 此前这里直接 return，等于放弃了这条路径，用户批准后界面毫无反应。
                    Diagnostics.log("登录 · 等待验证码的同时启动后台轮询（兼容 App 批准）")
                    pollAndFinish(
                        session.clientId, session.requestId, account, session.intervalSec
                    )
                    return@launch
                }
                if (code.isNotBlank()) {
                    guardCodeSubmitted = true
                    val codeType = if (session.guardTypes.contains(3)) 3 else 2
                    withContext(Dispatchers.IO) {
                        SteamAuth.submitGuardCode(session.clientId, session.steamId, code, codeType)
                    }
                } else if (session.guardTypes.contains(4)) {
                    loginStatus.text = "请在 Steam 手机 App 中确认本次登录"
                }
                loginBtn.text = "正在登录…"
                pollAndFinish(session.clientId, session.requestId, account, session.intervalSec)
            } catch (e: Exception) {
                // 账号密码登录失败必须留痕：错误码（如 87 节流）是判断
                // 「该等一会儿」还是「密码错了」的唯一依据，只写在界面上会随页面刷新丢失。
                Diagnostics.logFailure("登录 Steam（账号密码）", e)
                Diagnostics.log("登录失败 · 账号密码 · 原因：${e.message ?: "未知"}")
                onLoginFailed()
                val msg = e.message ?: "登录失败，请稍后重试"
                // 验证码相关失败不要清空已输入的账号密码，但要把验证码框清空，
                // 让用户重新输入最新的 5 位码——旧码已经作废，留着只会再错一次。
                if (msg.contains("验证码") || msg.contains("令牌")) {
                    guardInput.setText("")
                    guardInput.visibility = View.VISIBLE
                    guardHint.visibility = View.VISIBLE
                    guardHint.text = "验证码不正确或已过期，请输入当前最新的 5 位数字"
                }
                loginStatus.text = msg
                // 被 Steam 节流时继续点击只会延长封锁，直接锁住按钮让用户等待。
                if (msg.contains("频繁") || msg.contains("限流")) {
                    loginBtn.text = "登录 Steam"
                    loginBtn.isEnabled = false
                    authJob = lifecycleScope.launch {
                        for (sec in 30 downTo 1) {
                            loginBtn.text = "请稍候 ${sec}s"
                            delay(1000)
                        }
                        loginBtn.text = "登录 Steam"
                        loginBtn.isEnabled = true
                        loginStatus.text = "可以再次尝试，或改用扫码登录"
                    }
                } else {
                    loginBtn.text = "登录 Steam"
                    loginBtn.isEnabled = true
                }
            }
        }
    }

    private suspend fun pollAndFinish(
        clientId: Long,
        requestId: ByteArray,
        expectedAccount: String,
        intervalSec: Float,
        allowChallengeRefresh: Boolean = false
    ) {
        var cid = clientId
        var rid = requestId
        val waitMs = (intervalSec.coerceIn(2f, 8f) * 1000).toLong()
        // 按时长等待，不按次数：原先 100 次的写法在间隔 8 秒时约 13 分钟就放弃，
        // 用户去拿手机、批准、再切回来常常超过这个窗口，表现为「批准了却没反应」。
        // 这里给到 30 分钟，足够覆盖正常操作与短暂离开。
        val deadline = System.currentTimeMillis() + 30 * 60 * 1000L
        Diagnostics.log("登录 · 开始等待会话状态（间隔 ${waitMs}ms，最长 30 分钟）")
        var attempt = 0
        // 连续的「非成功也非过期」返回（例如用户拒绝了 App 批准）。
        // 这类返回不代表会话失效，但一直重复说明用户没有继续操作，
        // 累计到一定次数后提示一次，避免用户对着静态界面干等。
        var idleRejects = 0
        while (System.currentTimeMillis() < deadline) {
            attempt++
            val result = try {
                withContext(Dispatchers.IO) { SteamAuth.pollStatus(cid, rid) }
            } catch (e: Exception) {
                // 轮询本身失败（如会话过期 error 27）必须留痕，
                // 否则界面上只看到「没反应」，日志里一条都没有。
                Diagnostics.log("登录 · 轮询第 ${attempt + 1} 次失败：${e.message ?: "未知"}")
                throw e
            }
            if (result.newClientId != 0L) cid = result.newClientId
            // Steam 会在会话空闲时轮换 challenge URL。扫码登录必须保持二维码稳定，
            // 否则用户刚截的图会作废；只有用户主动点刷新时才允许换码。
            if (allowChallengeRefresh && result.newChallengeUrl.isNotBlank()) {
                qrSession = qrSession?.copy(challengeUrl = result.newChallengeUrl)
                withContext(Dispatchers.Main) { renderQr(result.newChallengeUrl) }
            }
            if (result.refreshToken.isBlank() && result.newClientId == 0L) {
                // 本轮没有进展（含用户拒绝批准）。前几次静默，之后提示一次，
                // 告诉用户还可以改用令牌，避免以为界面卡死。
                idleRejects++
                if (idleRejects == 3) {
                    withContext(Dispatchers.Main) {
                        loginStatus.text = "尚未完成验证，可输入手机令牌码或重新批准"
                    }
                }
            } else {
                idleRejects = 0
            }
            if (result.refreshToken.isNotBlank()) {
                // 走到这里说明会话已就绪。若整个过程没有提交过验证码，
                // 那就是用户在手机 App 里点了批准——记录下来便于解释
                // 「为什么没输码也登录成功」。
                approvedInApp = !guardCodeSubmitted
                val name = expectedAccount.ifBlank { result.accountName }
                val tokens = withContext(Dispatchers.IO) {
                    SteamAuth.finalizeToCookies(result.refreshToken, name)
                }
                saveLogin(tokens)
                return
            }
            delay(waitMs)
        }
        // 走到这里说明用户始终没有批准登录（常见于扫码后点了取消、
        // 或在手机上迟迟未确认）。这也属于「进不去应用」的形态，需要留痕。
        Diagnostics.log("登录失败 · 等待确认超时（共轮询 $attempt 次）")
        onLoginFailed()
        throw IllegalStateException("登录等待超时，请刷新二维码或重新登录")
    }

    private fun saveLogin(tokens: SteamAuth.LoginTokens) {
        if (!SteamApi.isValidSteamId64(tokens.steamId)) {
            loginBtn.isEnabled = true
            loginBtn.text = "登录 Steam"
            toast("Steam 返回了无法识别的账号信息，请重新登录")
            return
        }
        // 重新登录成功后清除失效标记，后续再遇到 401 才会重新提示。
        authExpiredNotified = false
        // 用显式记录的发起方式，不靠 credSession 猜。
        // 旧写法在 credSession 被清空后一律判成「扫码」，与实际发起路径不符。
        val loginMethod = loginMethodLabel.ifBlank { "扫码" }
        // 会话已完成，清掉暂存的认证会话，避免下次登录误用旧 clientId。
        credSession = null
        // 记录实际的登录方式与凭据状态（只记存在与否，不记内容）。
        // 「是否含续期凭据」直接决定后续会不会被踢下线，是最需要留痕的一项。
        // 注意要查 tokens.cookies 而不是成员变量 cookies：
        // 成员变量要到下面才赋值，那时查到的还是上一个账号的旧值。
        val hasRefresh = tokens.cookies.contains("steamRefresh_steam=")
        // 补充「是否用了 App 批准」：扫码和账号密码都可能通过手机批准完成，
        // 这一项能解释「为什么没输验证码也登录成功了」。
        val viaApproval = approvedInApp
        Diagnostics.log(
            "登录成功 · 发起方式=$loginMethod" +
                " · 完成途径=${if (viaApproval) "手机批准" else "验证码或免验证"}" +
                " · 含续期凭据=${if (hasRefresh) "是" else "否"}"
        )
        approvedInApp = false
        loginFailExported = false
        addAccountBackup = null
        loginBackBar.visibility = android.view.View.GONE
        steamId = tokens.steamId
        loadPendingAssets(tokens.steamId)
        sessionId = tokens.sessionId
        cookies = tokens.cookies
        // 扫码登录不带 refreshToken（该值由凭据接口下发），此时不要用空串
        // 覆盖掉已有值——续期链路在拿不到 steamRefresh_steam 时会退回用它。
        if (tokens.refreshToken.isNotBlank()) refreshToken = tokens.refreshToken
        if (tokens.accountName.isNotBlank()) accountName = tokens.accountName
        currentAccount = currentAccount?.takeIf { it.steamId == steamId }
        persistCurrentAccount()
        api = SteamApi(cookies).also { it.onAuthExpired = { handleAuthExpired() } }
        loginBtn.isEnabled = true
        loginBtn.text = "登录 Steam"
        showMain()
        loadProfile()
        refreshInventory(silent = true)
        toast("登录成功")
    }

    private fun loadProfile() {
        if (steamId.isBlank()) return
        val requestSteamId = steamId
        val cachedAvatarUrl = currentAccount?.avatarUrl?.takeIf { it.isNotBlank() }
            ?: if (prefs().getString("cachedAvatarSteamId", "") == requestSteamId) {
                prefs().getString("cachedAvatarUrl", "") ?: ""
            } else {
                ""
            }
        if (cachedAvatarUrl.isBlank()) {
            avatarImage.setImageResource(R.drawable.ic_avatar_placeholder)
            profileAvatar.setImageResource(R.drawable.ic_avatar_placeholder)
        } else {
            loadAvatar(cachedAvatarUrl)
        }

        lifecycleScope.launch {
            val cachedNickname = currentAccount?.nickname?.takeIf { it.isNotBlank() && it != "Steam 玩家" }
            // 资料与账单信息并行拉取。
            // 账单信息决定地区与钱包余额，登录后不主动取一次的话，
            // 界面上这两块会一直空着，直到用户自己下拉/点更新才发现——
            // 这不是性能取舍，而是漏了初始化，用户会以为功能坏了。
            val pricingDeferred = async(Dispatchers.IO) {
                runCatching { api?.fetchPricingConfig() }
            }
            val profile = withContext(Dispatchers.IO) {
                try {
                    SteamApi(cookies).also { it.onAuthExpired = { handleAuthExpired() } }
                        .fetchProfile(requestSteamId)
                } catch (_: Exception) {
                    // 无网络或请求失败时保留已缓存的资料，不要退化成占位名称。
                    SteamProfile(requestSteamId, cachedNickname ?: "", "")
                }
            }
            pricingDeferred.await()
            if (requestSteamId == steamId) {
                applyRegionLabel()
                applyWalletBalance()
            }
            if (requestSteamId != steamId) return@launch
            val fetchedNickname = profile.nickname.takeIf { it.isNotBlank() && it != "Steam 玩家" }
            // 昵称位只能显示社区昵称（persona name），绝不用账户名兜底：
            // 账户名是登录用的标识，扫码登录时 Steam 返回的也是它，
            // 拿它填昵称位会让离线状态下显示成登录名而不是昵称。
            val displayName = fetchedNickname
                ?: cachedNickname
                ?: "Steam 玩家"
            nicknameText.text = displayName
            profileNickname.text = displayName
            // 冷启动与登录也更新在线状态：它没有本地缓存，
            // 不在这里取就一直是空白，直到用户手动下拉才出现。
            applyOnlineState(profile)
            setSteamIdLabel()
            setSteamIdLabel()
            val finalAvatarUrl = profile.avatarUrl.ifBlank { cachedAvatarUrl }
            // 只有真正取到了新昵称才覆盖缓存，避免用占位名称抹掉已有资料。
            if (fetchedNickname != null) {
                // 首次扫码登录时 currentAccount 可能还是 null，
                // 直接用 copy 会得到 null，昵称就只落盘、内存里仍是空。
                // 这里从已保存的账号记录重建，保证内存状态同步更新。
                val base = currentAccount
                    ?: accountStore.getCurrentAccount()
                    ?: StoredAccount(
                        steamId = requestSteamId,
                        nickname = "",
                        avatarUrl = "",
                        cookies = cookies,
                        sessionId = sessionId,
                        refreshToken = refreshToken,
                        accountName = accountName,
                        identitySecret = identitySecretInput.text.toString().trim(),
                        autoConfirm = autoConfirmSwitch.isChecked,
                        normalMode = normalModeIndex,
                        foilMode = foilModeIndex
                    )
                currentAccount = base.copy(nickname = fetchedNickname, avatarUrl = finalAvatarUrl)
                accountStore.updateProfile(requestSteamId, fetchedNickname, finalAvatarUrl)
            }

            if (profile.avatarUrl.isNotBlank()) {
                prefs().edit()
                    .putString("cachedAvatarSteamId", steamId)
                    .putString("cachedAvatarUrl", profile.avatarUrl)
                    .apply()
                loadAvatar(profile.avatarUrl)
            } else if (cachedAvatarUrl.isBlank()) {
                avatarImage.setImageResource(R.drawable.ic_avatar_placeholder)
                profileAvatar.setImageResource(R.drawable.ic_avatar_placeholder)
            }
        }
    }

    /**
     * 刷新钱包余额（只做这一件事）。
     *
     * 挂在库存页的下拉刷新上：余额与库存内容无关，
     * 期间可能卖出了卡、有人买了你挂的单、或你充了值，所以每次刷新重取一次。
     * 这里刻意不碰地区与资料——「我的」页有自己的入口负责那些。
     */
    private fun refreshWalletBalance() {
        val currentApi = api ?: return
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { currentApi.refreshWalletBalance() }
            }
            applyWalletBalance()
        }
    }

    /**
     * 刷新在线状态（库存页下拉时触发）。
     *
     * 与钱包一样挂在库存页的下拉刷新上，两者都是「页面上的辅助信息」，
     * 用户下拉一次就都该是最新的。「我的」页的更新入口只负责资料，
     * 不重复请求这一项。
     * 数据来自 Steam 资料页 XML，同一次请求已附带昵称与头像所需的全部字段。
     */
    private fun refreshOnlineState() {
        val currentApi = api ?: return
        if (steamId.isBlank()) return
        val requestSteamId = steamId
        lifecycleScope.launch {
            val profile = withContext(Dispatchers.IO) {
                runCatching {
                    SteamApi(cookies).also { it.onAuthExpired = { handleAuthExpired() } }
                        .fetchProfile(requestSteamId)
                }.getOrNull()
            }
            if (profile == null || requestSteamId != steamId) return@launch
            applyOnlineState(profile)
        }
    }

    /**
     * 处理登录态失效。
     *
     * 触发来源可能是一次余额刷新、一次资料更新，或一次上架请求，
     * 因此这里只做「标记 + 提示」，不主动跳转页面打断用户。
     * 提示只弹一次，避免批量上架时连弹几十次。
     */
    private fun handleAuthExpired() {
        // 先尝试静默续期：refresh 凭据有效期约半年，绝大多数情况下用户不该被打断。
        // 续期是网络操作，不能放在主线程，也不能每次 401 都并发跑一遍。
        if (authRefreshInFlight) return
        if (authExpiredNotified) return
        authRefreshInFlight = true
        lifecycleScope.launch {
            val renewed = withContext(Dispatchers.IO) {
                runCatching { SteamAuth.refreshSession(cookies, refreshToken) }.getOrNull()
            }
            authRefreshInFlight = false
            if (renewed.isNullOrBlank()) {
                if (authExpiredNotified) return@launch
                authExpiredNotified = true
                // 同步更新地区与钱包的显示：原来它们只是「留空」，
                // 用户看到的是功能消失，而不是登录出了问题。
                applyRegionLabel()
                applyWalletBalance()
                toast("登录已过期，请到「我的」页退出后重新登录")
                Diagnostics.log("登录态 · 续期失败，已提示用户重新登录")
                return@launch
            }
            // 续期成功：换掉内存与落盘的 Cookie，重建接口实例，然后自动补一次刷新。
            cookies = renewed
            api = SteamApi(renewed).also { it.onAuthExpired = { handleAuthExpired() } }
            persistCurrentAccount()
            registerSensitiveValues()
            // 续期成功后清除失效标记，让地区与钱包恢复正常显示。
            authExpiredNotified = false
            Diagnostics.log("登录态 · 已静默续期成功")
            applyRegionLabel()
            applyWalletBalance()
            refreshInventory(silent = true)
        }
    }

    /** 把当前地区显示到「我的」页昵称下方；未取到时整行隐藏而不是留一条空行。 */
    /**
     * 展示 Steam 的在线状态（头像旁的小胶囊）。
     *
     * 数据来自 Steam 资料页 XML 的 <onlineState>，是官方给的值，
     * 不做本地推测——此前这里是布局里写死的「在线」，与实际状态无关，
     * 容易让人误以为「显示在线 = 一切正常」。
     * 取不到时整块隐藏，宁可不显示也不编一个状态。
     */
    private fun applyOnlineState(profile: SteamProfile) {
        if (!::onlineStatePill.isInitialized) return
        val text = profile.displayState
        if (text.isBlank()) {
            onlineStatePill.visibility = View.GONE
            Diagnostics.log("在线状态 · 未取到（资料私密或请求失败）")
            return
        }
        Diagnostics.log("在线状态 · $text（onlineState=${profile.onlineState}）")
        onlineStatePill.visibility = View.VISIBLE
        onlineStatePill.text = text
        // 配色与 Steam 官方一致：灰=离线，绿=游戏中，蓝=在线。
        // 官方只区分这三种底色，其余状态（忙碌/离开等）都归为蓝色。
        val color = when (profile.onlineState) {
            "in-game" -> 0xFF7ED957.toInt()
            "online" -> 0xFF6FA8DC.toInt()
            else -> 0xFF8A8F98.toInt()
        }
        onlineStatePill.setTextColor(color)
        // 背景也必须跟着变：原来用的是固定的绿色胶囊（bg_pill_green），
        // 只改文字颜色时，离线状态底下仍是一片绿，看起来就是「没生效」。
        // 这里按状态色生成描边与淡底。
        val bg = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 99f * resources.displayMetrics.density
            setColor((color and 0x00FFFFFF) or 0x1A000000)
            setStroke(
                (1 * resources.displayMetrics.density).toInt(),
                (color and 0x00FFFFFF) or 0x55000000
            )
            setPadding(
                (10 * resources.displayMetrics.density).toInt(),
                (4 * resources.displayMetrics.density).toInt(),
                (10 * resources.displayMetrics.density).toInt(),
                (4 * resources.displayMetrics.density).toInt()
            )
        }
        onlineStatePill.background = bg
    }

    private fun applyRegionLabel() {
        if (!::profileRegion.isInitialized) return
        val info = Currency.current
        val text = when {
            // 登录失效时把原因写在原来的位置，而不是留空。
            // 否则用户只看到「地区没了」，不知道是登录过期，还以为功能坏了。
            authExpiredNotified -> "地区：登录已过期，请重新登录"
            Currency.resolved -> "地区：" + SteamCurrency.regionName(info.countryCode)
            else -> ""
        }
        profileRegion.text = text
        profileRegion.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        if (authExpiredNotified && ::profileRegion.isInitialized) {
            profileRegion.setTextColor(0xFFEF6461.toInt())
        } else {
            profileRegion.setTextColor(
                androidx.core.content.ContextCompat.getColor(this, R.color.text_sub)
            )
        }
    }

    /** 库存页显示钱包余额；没取到时隐藏整行。 */
    private fun applyWalletBalance() {
        if (!::walletRow.isInitialized) return
        val cents = Currency.walletBalanceCents
        // 取不到时也保留这一行并说明状态，而不是整块消失：
        // 整行隐藏会让用户以为功能没有实现，也看不出是数据没拉到还是没做。
        walletRow.visibility = View.VISIBLE
        when {
            authExpiredNotified -> {
                walletBalanceText.text = "登录已过期"
                walletBalanceText.setTextColor(0xFFEF6461.toInt())
            }
            cents < 0 -> {
                walletBalanceText.text = "—"
                walletBalanceText.setTextColor(
                    androidx.core.content.ContextCompat.getColor(this, R.color.text)
                )
            }
            walletVisible -> {
                walletBalanceText.text = Currency.format(cents)
                walletBalanceText.setTextColor(
                    androidx.core.content.ContextCompat.getColor(this, R.color.text)
                )
            }
            else -> {
                // 隐藏态：不显示具体金额，但仍要让人看出「这里有数值」。
                // 用固定长度的圆点占位，宽度接近真实金额，避免切换时布局跳动。
                walletBalanceText.text = "••••"
                walletBalanceText.setTextColor(
                    androidx.core.content.ContextCompat.getColor(this, R.color.text_sub)
                )
            }
        }
        // 图标随状态切换：可见时是睁眼，隐藏时是闭眼（带斜杠）。
        if (::walletToggle.isInitialized) {
            walletToggle.setImageResource(
                if (walletVisible) R.drawable.ic_eye_visible else R.drawable.ic_eye_hidden
            )
        }
    }

    /**
     * 头像上的「点击更新」。
     *
     * 只刷新资料（昵称 / 头像 / 地区），不动库存与价格：
     * 用户要的是「我的资料变了吗」，不是重新拉一遍库存。
     * 刷新后哪个变了就同步哪个到库存页，没变的不重绘。
     */
    private fun refreshProfileOnly() {
        if (steamId.isBlank()) return
        if (profileRefreshing) return
        profileRefreshing = true
        setAvatarUpdating(true)
        val requestSteamId = steamId
        lifecycleScope.launch {
            // 只取资料（昵称 / 头像 / 地区）。
            // 钱包余额归库存页的下拉刷新管，这里刻意不碰：
            // 两个入口各管各的，点了谁的更新就只更新谁负责的那部分。
            val profile = withContext(Dispatchers.IO) {
                runCatching {
                    SteamApi(cookies).also { it.onAuthExpired = { handleAuthExpired() } }
                        .fetchProfile(requestSteamId)
                }.getOrNull()
            }
            // 地区来自账单接口，单独取一次；该方法同时会更新余额字段，
            // 但「我的」页不读余额，所以不会在界面上串到库存页去。
            withContext(Dispatchers.IO) {
                runCatching { api?.fetchBillingInfoOnly() }
            }
            profileRefreshing = false
            setAvatarUpdating(false)
            if (requestSteamId != steamId) return@launch

            if (profile == null) {
                Diagnostics.log("更新资料 · 失败")
                toast("更新失败，请检查网络")
                return@launch
            }
            val newNick = profile.nickname.takeIf { it.isNotBlank() && it != "Steam 玩家" }
            val oldNick = currentAccount?.nickname.orEmpty()
            val oldAvatar = currentAccount?.avatarUrl.orEmpty()
            val newAvatar = profile.avatarUrl.ifBlank { oldAvatar }

            var changed = false
            // 昵称只有真的变了才改写，避免把显示用的占位名写进缓存。
            if (newNick != null && newNick != oldNick) {
                nicknameText.text = newNick
                profileNickname.text = newNick
                changed = true
            }
            if (newAvatar.isNotBlank() && newAvatar != oldAvatar) {
                loadAvatar(newAvatar)
                prefs().edit()
                    .putString("cachedAvatarSteamId", requestSteamId)
                    .putString("cachedAvatarUrl", newAvatar)
                    .apply()
                changed = true
            }
            if (changed) {
                // 内容有变才落盘：没变就写一遍只会白白扩大存储且无意义。
                val base = currentAccount ?: accountStore.getCurrentAccount()
                if (base != null) {
                    currentAccount = base.copy(
                        nickname = newNick ?: base.nickname,
                        avatarUrl = newAvatar
                    )
                    accountStore.updateProfile(
                        requestSteamId,
                        newNick ?: base.nickname,
                        newAvatar
                    )
                }
                Diagnostics.log("更新资料 · 已变更（昵称或头像）")
            } else {
                Diagnostics.log("更新资料 · 无变化")
            }
            applyRegionLabel()
            toast("更新完成")
        }
    }

    /** 更新过程中头像遮罩的文案与状态。 */
    private fun setAvatarUpdating(updating: Boolean) {
        if (!::avatarUpdateOverlay.isInitialized) return
        // 更新条常驻在头像底部（与图四一致），只切换文案与图标旋转。
        avatarUpdateOverlay.visibility = View.VISIBLE
        avatarUpdateLabel.text = if (updating) "更新中…" else "点击更新"
        avatarUpdateIcon.animate()
            .rotation(if (updating) 360f else 0f)
            .setDuration(if (updating) 800L else 0L)
            .start()
    }

    private fun loadAvatar(url: String) {
        avatarImage.load(url) {
            crossfade(true)
            placeholder(R.drawable.ic_avatar_placeholder)
            error(R.drawable.ic_avatar_placeholder)
        }
        profileAvatar.load(url) {
            crossfade(true)
            placeholder(R.drawable.ic_avatar_placeholder)
            error(R.drawable.ic_avatar_placeholder)
        }
    }

    private fun confirmLogout() {
        credSession = null
        val remaining = accountStore.listAccounts().filterNot { it.steamId == steamId }
        // 用应用内统一样式，否则会退回系统默认的亮色/方角对话框，
        // 与深色卡片风格明显割裂。
        AlertDialog.Builder(this, R.style.DarkDialog)
            .setTitle("退出当前账号？")
            .setMessage(
                if (remaining.isEmpty()) {
                    "将清除本机保存的当前账号登录状态。"
                } else {
                    "将移除当前账号，并切换到另一个已保存账号。"
                }
            )
            .setNegativeButton("取消", null)
            // 主要动作用红色：退出会清除本机登录状态，与「取消」在视觉上要能区分，
            // 否则两个按钮同色，容易点错。
            .setPositiveButton("退出") { _, _ ->
                if (steamId.isNotBlank()) accountStore.removeAccount(steamId)
                if (remaining.isNotEmpty()) {
                    applyAccount(remaining.first())
                    toast("已切换到其他账号")
                } else {
                    resetSessionForLogin()
                }
            }
            .show()
            .also { dlg ->
                dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                    ?.setTextColor(0xFFEF6461.toInt())
            }
    }

    // ---------- 库存 ----------

    private fun refreshInventory(silent: Boolean = false) {
        val currentApi = api ?: return
        if (refreshing) return
        val requestId = ++inventoryRequestId
        val requestSteamId = steamId
        refreshing = true
        if (!silent) statsView.text = "正在拉取库存…"
        lifecycleScope.launch {
            try {
                val cards = withContext(Dispatchers.IO) {
                    currentApi.fetchInventory(requestSteamId) { message ->
                        lifecycleScope.launch(Dispatchers.Main) {
                            if (requestId == inventoryRequestId && requestSteamId == steamId) {
                                statsView.text = message
                            }
                        }
                    }
                }
                if (requestId != inventoryRequestId || requestSteamId != steamId) return@launch
                // 以「仍在库存」判定是否待确认：
                // 上架成功后物品要等 Steam 确认才真正移出库存，
                // 因此集合里有、库存里也还有，就是「已上架但未确认」。
                // 反过来，集合里有但库存里已没有，说明已确认成交或挂单被撤，从集合剔除。
                val inventoryIds = cards.mapTo(HashSet()) { it.assetId }
                val stale = pendingAssetIds.filterNot { it in inventoryIds }
                if (stale.isNotEmpty()) {
                    pendingAssetIds.removeAll(stale.toSet())
                    savePendingAssets()
                }
                cards.forEach { card ->
                    card.sellState = if (card.assetId in pendingAssetIds) SellState.PENDING else SellState.NONE
                }
                allItems.clear()
                allItems.addAll(cards)
                applyFilter()
                // 落盘缓存，供下次冷启动秒开
                InventoryCache.save(this@MainActivity, requestSteamId, cards)
                val foilCount = cards.count { it.isFoil }
                val totalUnits0 = cards.sumOf { it.amount.coerceAtLeast(1) }
                val foilUnits0 = cards.filter { it.isFoil }.sumOf { it.amount.coerceAtLeast(1) }
                statsView.text = "共 $totalUnits0 张 · 普通 ${totalUnits0 - foilUnits0} 张 · 闪卡 $foilUnits0 张"

                val unique = cards.map { it.hashName }.distinct()
                val priceMap = HashMap<String, PriceInfo?>()
                // 记录每个查询失败的名称与原因，供日志与「重新获取价格」使用
                val failedPrices = LinkedHashMap<String, String>()
                var pricedUnits = 0
                for ((index, name) in unique.withIndex()) {
                    if (requestId != inventoryRequestId || requestSteamId != steamId) return@launch
                    val info = withContext(Dispatchers.IO) { currentApi.fetchPrice(name) }
                    priceMap[name] = info
                    if (info == null) {
                        failedPrices[name] = currentApi.lastPriceError.ifBlank { "未知原因" }
                    }
                    // 按实物张数累计进度：同名卡叠放的 amount 一并计入，
                    // 这样分母与统计行的总张数一致，不会再出现两个对不上的数字。
                    pricedUnits += cards.filter { it.hashName == name }
                        .sumOf { it.amount.coerceAtLeast(1) }
                    if (index % 5 == 0) {
                        withContext(Dispatchers.Main) {
                            if (requestId == inventoryRequestId && requestSteamId == steamId) {
                                // 这里是按卡牌种类查价，同名卡只查一次；
                                // 与下方「已选 n 张」的实体张数不是同一个口径，
                                // 因此标清「种」，避免看成对不上的数字。
                                statsView.text = "正在查询价格 ${pricedUnits}/${totalUnits0} 张…"
                            }
                        }
                    }
                    delay(350)
                }
                if (requestId != inventoryRequestId || requestSteamId != steamId) return@launch
                cards.forEach { card ->
                    val price = priceMap[card.hashName]
                    card.lowestCents = price?.lowest ?: -1
                    card.medianCents = price?.median ?: -1
                    card.volume24h = price?.volume ?: -1
                    // 原因按名称回填，便于卡片上直接显示为什么拿不到价
                    card.priceError = if (price == null) {
                        failedPrices[card.hashName].orEmpty()
                    } else {
                        ""
                    }
                    // 取价失败就无法定价，留着勾选只会让用户误以为「这张也会被挂出去」，
                    // 并且会把总价卡在「查询中」。这里直接取消勾选，用户补价后再手动勾上。
                    if (price == null) card.selected = false
                }
                // 汇总写一条日志：价格查询失败往往是网络抖动或限流，
                // 用户看到「跳过了几张」时，需要能查到当时到底失败在哪一步。
                if (failedPrices.isNotEmpty()) {
                    val detail = failedPrices.entries
                        .take(8)
                        .joinToString("；") { (name, reason) -> "$name → $reason" }
                    val suffix = if (failedPrices.size > 8) "；…共 ${failedPrices.size} 项" else ""
                    Diagnostics.log("价格查询失败 ${failedPrices.size}/${unique.size} · $detail$suffix")
                } else {
                    Diagnostics.log("价格查询完成 · ${unique.size} 项全部成功")
                }
                withContext(Dispatchers.Main) {
                    if (requestId == inventoryRequestId && requestSteamId == steamId) {
                        adapter.notifyDataSetChanged()
                        updateSelectionSummary()
                        // 统计按实物张数（同名卡叠放的 amount 累加），
                // 与下方「已选 n 张」口径一致，不再出现两个对不上的数字。
                val totalUnits = cards.sumOf { it.amount.coerceAtLeast(1) }
                val foilUnits = cards.filter { it.isFoil }.sumOf { it.amount.coerceAtLeast(1) }
                statsView.text = "共 $totalUnits 张 · 普通 ${totalUnits - foilUnits} 张 · 闪卡 $foilUnits 张"
                // 条目数少于张数说明存在同名卡叠放，显示问号供用户查看原因

                    }
                }
            } catch (e: Exception) {
                Diagnostics.logFailure("拉取库存", e)
                withContext(Dispatchers.Main) {
                    if (requestId == inventoryRequestId && requestSteamId == steamId) {
                        // 明确告诉用户「下面这份不是最新库存」。
                        // 此前只覆盖一行错误文字，列表里仍是旧数据，
                        // 已经卖掉的卡照样显示、照样能勾选，极易误操作。
                        // 把网络异常翻译成能指导操作的句子。
                        // 直接甩 Java 异常类名（如 UnknownHostException）等于没说，
                        // 用户既不知道原因，也不知道该开加速器还是重登。
                        val reason = when (e) {
                            is java.net.UnknownHostException,
                            is java.net.ConnectException,
                            is java.net.SocketTimeoutException,
                            is java.io.InterruptedIOException ->
                                "连不上 Steam，请检查网络或加速器"
                            is javax.net.ssl.SSLException ->
                                "连接被中断，请检查加速器节点是否稳定"
                            else -> e.message ?: "库存拉取失败"
                        }
                        Diagnostics.log(
                            "拉取库存 · 失败类型 ${e.javaClass.simpleName}"
                        )
                        statsView.text = "库存拉取失败（$reason）· 下方为上次数据"
                        if (!silent) toast(reason)
                    }
                }
            } finally {
                if (requestId == inventoryRequestId) {
                    refreshing = false
                    // 无论成功失败都要收掉圆环，否则下拉后一直转圈
                    swipeRefresh.isRefreshing = false
                }
            }
        }
    }

    private fun setFilter(mode: Int) {
        filterMode = mode
        applyFilter()
    }

    /**
     * 单张重查价格。
     *
     * 批量查询时失败的原因多为网络抖动或 Steam 限流，属于暂时性问题。
     * 原先一旦失败就永久停在「-1」，除非整页刷新否则无法恢复，
     * 因此这里提供逐张重查，比重刷整页代价小得多。
     */
    private fun retryCardPrice(item: CardItem) {
        val currentApi = api ?: return
        item.priceError = ""
        adapter.notifyDataSetChanged()
        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) { currentApi.fetchPrice(item.hashName) }
            if (info == null) {
                item.lowestCents = -1
                item.medianCents = -1
                item.volume24h = -1
                item.priceError = currentApi.lastPriceError.ifBlank { "未知原因" }
                Diagnostics.log("价格重查失败 · ${item.name} · ${item.priceError}")
            } else {
                item.lowestCents = info.lowest ?: -1
                item.medianCents = info.median ?: -1
                item.volume24h = info.volume
                item.priceError = ""
                Diagnostics.log("价格重查成功 · ${item.name}")
            }
            adapter.notifyDataSetChanged()
            updateSelectionSummary()
        }
    }

    private fun setSteamIdLabel() {
        // SteamID 是账号的唯一标识，能直接对应到具体账号，
        // 界面上不再展示，避免在他人面前被看到或随截图外泄。
        steamIdText.visibility = View.GONE
        profileSteamId.visibility = View.GONE
    }

    private fun applyFilter() {
        // 以持久化的待确认集合为准回填：上架过程中列表可能已被重建，
        // 只有按 assetId 记的集合能跨对象、跨进程存活。
        allItems.forEach { item ->
            if (item.assetId in pendingAssetIds) {
                item.sellState = SellState.PENDING
            } else if (item.sellState == SellState.PENDING) {
                // 已不在待确认集合里，说明该资产的状态已经变化
                item.sellState = SellState.NONE
            }
        }
        val visible = allItems.filter {
            when (filterMode) {
                1 -> !it.isFoil
                2 -> it.isFoil
                else -> true
            }
        }
        adapter.items.clear()
        // 排序：已处理过的（待确认、失败）沉到后面，未处理的留在前面。
        // 挂卡期间新掉落的卡因此不会被上架过的卡埋没。
        // 同类之间保持原顺序，不按名称二次打乱。
        adapter.items.addAll(visible.sortedBy { stateWeight(it.sellState) })
        adapter.notifyDataSetChanged()
        styleFilter()
        updateSelectionSummary()
    }

    /** 排序权重：未处理 0，待确认 1，失败 2。数值小的排前面。 */
    private fun stateWeight(state: SellState): Int = when (state) {
        SellState.NONE -> 0
        SellState.PENDING -> 1
        SellState.FAILED -> 2
    }

    private fun styleFilter() {
        styleFilterButton(filterAll, filterMode == 0)
        styleFilterButton(filterNormal, filterMode == 1)
        styleFilterButton(filterFoil, filterMode == 2)
    }

    private fun styleFilterButton(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_segment_active else R.drawable.bg_btn_ghost)
        view.setTextColor(ContextCompat.getColor(this, if (active) R.color.blue else R.color.text_sub))
    }

    private fun toggleSelectAll() {
        val target = adapter.items.any { !it.selected }
        adapter.items.forEach { it.selected = target }
        adapter.notifyDataSetChanged()
        updateSelectionSummary()
    }

    /**
     * 解释「共 N 张」与列表条目数为何可能不同。
     *
     * 库存接口按「条目」返回，同一个条目里可能叠着多张同名卡（amount > 1）。
     * 因此列表条目数会少于实物张数，这不是数据错误。
     */


    private fun updateSelectionSummary() {
        val selected = allItems.filter { it.selected }
        // 以「分」为单位做整数累加：浮点累加多张后会攒出分位误差，显示价与
        // 实际到手对不上。只有最后格式化时才转成带两位小数的字符串。
        var sumCents = 0L
        var priced = 0
        selected.forEach { item ->
            val mode = modeFor(item)
            if (item.customBuyerCents != null) {
                sumCents += effectiveReceiveCents(item, 0) * item.amount
                priced++
            } else if (item.lowestCents >= 0 && mode >= 0) {
                sumCents += receiveCents(item, mode) * item.amount
                priced++
            }
        }
        selectionSummary.text = "已选 ${selected.size} 张"
        // 判定依据改为「是否还有卡在等待价格」，而不是「已选里有几张没价」。
        // 取价失败的卡已自动取消勾选，不应再让底部一直停在「查询中」。
        val stillQuerying = selected.any { it.lowestCents < 0 && it.priceError.isBlank() }
        selectionEstimate.text = if (stillQuerying) {
            "价格查询中…"
        } else {
            "预计到手 " + Currency.format(sumCents)
        }
    }

    // ---------- 详情 ----------

    private fun showCardDetail(item: CardItem) {
        val currentApi = api ?: return
        val dialog = BottomSheetDialog(this, R.style.DarkBottomSheet)
        val view = layoutInflater.inflate(R.layout.sheet_card_detail, null)
        dialog.setContentView(view)
        val icon = view.findViewById<ImageView>(R.id.dIcon)
        val name = view.findViewById<TextView>(R.id.dName)
        val game = view.findViewById<TextView>(R.id.dGame)
        val info = view.findViewById<TextView>(R.id.dInfo)
        val chart = view.findViewById<ChartView>(R.id.dChart)
        val chartError = view.findViewById<TextView>(R.id.dChartError)
        val week = view.findViewById<Button>(R.id.dWeek)
        val month = view.findViewById<Button>(R.id.dMonth)
        val year = view.findViewById<Button>(R.id.dYear)
        val all = view.findViewById<Button>(R.id.dAll)
        val customPrice = view.findViewById<EditText>(R.id.dCustomPrice)
        val customReceive = view.findViewById<TextView>(R.id.dCustomReceive)
        val resetPrice = view.findViewById<Button>(R.id.dResetPrice)

        icon.load(item.iconUrl) { crossfade(true) }
        name.text = item.name
        game.text = item.gameName + if (item.isFoil) "  ·  闪卡" else ""
        fun baseInfo(): String = buildString {
            if (item.lowestCents >= 0) {
                append("最低 " + Currency.format(item.lowestCents) + " · 中位 " + Currency.format(item.medianCents))
                if (item.volume24h >= 0) append(" · 24h ${item.volume24h} 件")
            }
        }
        info.text = baseInfo() + "\n走势加载中…"

        val currentMode = modeFor(item)
        fun refreshCustomReceive() {
            customReceive.text = when {
                item.customBuyerCents != null -> {
                    val receive = effectiveReceiveCents(item, 0)
                    "买家付 " + Currency.format(buyerPaysCents(receive.toInt())) +
                        "   →   实收 " + Currency.format(receive)
                }
                currentMode < 0 -> "当前自动策略：暂不出售"
                item.lowestCents < 0 -> "尚未获取到自动定价"
                else -> {
                    val receive = receiveCents(item, currentMode)
                    "买家付 " + Currency.format(buyerPaysCents(receive.toInt())) +
                        "   →   实收 " + Currency.format(receive)
                }
            }
        }
        customPrice.setText(item.customBuyerCents?.let { "%.2f".format(Locale.US, it / 100.0) } ?: "")
        refreshCustomReceive()
        customPrice.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val yuan = s?.toString()?.toDoubleOrNull()
                item.customBuyerCents = if (yuan != null && yuan > 0) {
                    // 下限用 Steam 的最低总价，否则挂单会被服务端拒绝。
                    (yuan * 100).roundToLong().coerceAtLeast(minBuyerPriceCents().toLong())
                } else {
                    null
                }
                refreshCustomReceive()
                adapter.notifyDataSetChanged()
                updateSelectionSummary()
            }
        })
        resetPrice.setOnClickListener {
            Diagnostics.log("点击 · 恢复默认定价")
            item.customBuyerCents = null
            customPrice.setText("")
            refreshCustomReceive()
            adapter.notifyDataSetChanged()
            updateSelectionSummary()
        }

        dialog.show()

        var history: List<PricePoint> = emptyList()
        // 与 Steam 一致：周/月精确到小时，年/总览只到日期。
        // 采样点是按小时聚合的（一天 24 个），所以周=7*24、月=30*24、年=365*24。
        fun applyRange(count: Int, withHour: Boolean) {
            val data = if (count <= 0 || history.size <= count) history else history.takeLast(count)
            chart.setDateFormatter { raw ->
                val d = parseSteamDate(raw)
                if (withHour) d.withHour else d.dateOnly
            }
            chart.setData(data)
        }
        fun styleRange(active: Button) {
            listOf(week, month, year, all).forEach {
                it.setBackgroundResource(if (it === active) R.drawable.bg_segment_active else android.R.color.transparent)
                it.setTextColor(ContextCompat.getColor(this, if (it === active) R.color.blue else R.color.text_sub))
            }
        }
        week.setOnClickListener {
            Diagnostics.log("点击 · 走势范围：近一周")
            applyRange(24 * 7, true); styleRange(week)
        }
        month.setOnClickListener {
            Diagnostics.log("点击 · 走势范围：近一月")
            applyRange(24 * 30, true); styleRange(month)
        }
        year.setOnClickListener {
            Diagnostics.log("点击 · 走势范围：近一年")
            applyRange(24 * 365, false); styleRange(year)
        }
        all.setOnClickListener {
            Diagnostics.log("点击 · 走势范围：总览")
            applyRange(0, false); styleRange(all)
        }
        view.findViewById<Button>(R.id.dSellOne).setOnClickListener {
            Diagnostics.log("点击 · 单张上架")
            dialog.dismiss()
            sellItems(listOf(item))
        }

        lifecycleScope.launch {
            try {
                history = withContext(Dispatchers.IO) { currentApi.fetchPriceHistory(item.hashName) }
                // 走势的状态放在图表上方，价格信息（info）只保留行情数据，
                // 避免把「走势加载失败」混进价格描述里。
                val chartMsg = when {
                    history.isNotEmpty() -> ""
                    currentApi.lastHistoryError == "HTTP 429" ->
                        "Steam 请求过于频繁，请稍后再试"
                    currentApi.lastHistoryError.isNotBlank() ->
                        "走势加载失败（${currentApi.lastHistoryError}）"
                    else -> "暂无人成交记录"
                }
                Diagnostics.log(
                    "价格走势 · ${if (history.isEmpty()) "失败 " + currentApi.lastHistoryError else "成功 ${history.size} 个采样点"}"
                )
                info.text = baseInfo()
                chartError.text = chartMsg
                chartError.visibility = if (chartMsg.isBlank()) View.GONE else View.VISIBLE
                applyRange(24 * 30, true)
                styleRange(month)
            } catch (e: Exception) {
                Diagnostics.logFailure("价格走势", e)
                info.text = baseInfo()
                chartError.text = "走势加载失败（${e.message}）"
                chartError.visibility = View.VISIBLE
            }
        }
    }

    // ---------- 批量上架 ----------

    private fun sellItems(source: List<CardItem>) {
        val currentApi = api ?: return
        val targets = source.filter { it.amount > 0 }
        if (targets.isEmpty()) {
            toast("没有可上架的卡牌")
            return
        }
        saveSecret()
        val totalUnits = targets.sumOf { it.amount.coerceAtLeast(1) }
        Diagnostics.log("上架批次开始 · 卡种 ${targets.size} · 总张数 $totalUnits")
        val dialog = BottomSheetDialog(this, R.style.DarkBottomSheet)
        val view = layoutInflater.inflate(R.layout.sheet_sell_progress, null)
        dialog.setContentView(view)
        val title = view.findViewById<TextView>(R.id.progressTitle)
        val counts = view.findViewById<TextView>(R.id.progressCounts)
        val progress = view.findViewById<android.widget.ProgressBar>(R.id.progressBar)
        val logView = view.findViewById<TextView>(R.id.progressLog)
        progress.max = totalUnits
        view.findViewById<Button>(R.id.progressClose).setOnClickListener { dialog.dismiss() }
        dialog.show()

        lifecycleScope.launch {
            var doneUnits = 0
            var ok = 0
            var fail = 0
            var skip = 0
            var rateLimited = false
            fun appendLog(text: String) {
                logView.append("$text\n")
            }
            for (item in targets) {
                val mode = modeFor(item)
                if (item.customBuyerCents == null && item.lowestCents < 0) {
                    skip += item.amount.coerceAtLeast(1)
                    withContext(Dispatchers.Main) { appendLog("跳过 ${item.name}：未获取到价格") }
                    continue
                }
                if (item.customBuyerCents == null && mode < 0) {
                    skip += item.amount.coerceAtLeast(1)
                    withContext(Dispatchers.Main) { appendLog("跳过 ${item.name}：闪卡已设为暂不出售") }
                    continue
                }
                val receive = if (item.customBuyerCents != null) {
                    effectiveReceiveCents(item, 0)
                } else {
                    receiveCents(item, mode)
                }
                // 用 for 而不是 repeat：repeat 是 inline 函数，
                // 其 lambda 内不允许 break，而限流中止需要跳出本张卡的多张挂单。
                for (index in 0 until item.amount.coerceAtLeast(1)) {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            // 首张卡最多试 2 次以判断账号是否被限流；
                            // 一旦确认限流，后续每张只发一次——重试也只是白等。
                            currentApi.sellItem(
                                sessionId, item.assetId, receive,
                                maxAttempts = if (rateLimited) 1 else 2
                            )
                        }
                        if (result.optBoolean("success")) {
                            ok++
                            // 挂单成功后 Steam 仍需确认，物品在确认前依旧留在库存里。
                            // 标记为待确认，刷新后据此排到列表末尾并显示黄点。
                            // 同时立刻写入记忆表：上架过程中可能已经触发过刷新，
                            // 那时 allItems 已换新对象，只靠刷新时回捞会丢状态。
                            item.sellState = SellState.PENDING
                            pendingAssetIds.add(item.assetId)
                            savePendingAssets()
                            applyFilter()
                            Diagnostics.log(
                                "上架成功 · ${item.name} · 实收 ${receive} 分"
                            )
                            val tail = result.optString("message").takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
                            withContext(Dispatchers.Main) {
                                appendLog("✓ ${item.name}${if (item.amount > 1) " (${index + 1}/${item.amount})" else ""} · 买家付 ${Currency.format(buyerPaysCents(receive.toInt()))}$tail")
                            }
                        } else {
                            fail++
                            item.sellState = SellState.FAILED
                            val msg = result.optString("message", "上架失败")
                            Diagnostics.log("上架失败 · ${item.name} · $msg")
                            withContext(Dispatchers.Main) {
                                appendLog("✕ ${item.name} · $msg")
                                applyFilter()
                            }
                            // 记录账号已被限流：后续卡只需发一次，重试也必然失败。
                            // 这里不向用户展示，属于内部调度细节。
                            if (result.optBoolean("rateLimited")) {
                                rateLimited = true
                            }
                        }
                    } catch (e: Exception) {
                        fail++
                        item.sellState = SellState.FAILED
                        Diagnostics.logFailure("上架卡牌", e)
                        withContext(Dispatchers.Main) {
                            appendLog("✕ ${item.name} · ${e.message}")
                            applyFilter()
                        }
                    }
                    doneUnits++
                    withContext(Dispatchers.Main) {
                        progress.progress = doneUnits
                        counts.text = "成功 $ok · 失败 $fail · 跳过 $skip · 进度 $doneUnits/$totalUnits"
                    }
                    // 每张之间固定 2 秒间隔。
                    // 这个值来自实际可用的节奏参照：同样批量挂卡的工具也是 2 秒一张。
                    // 注意间隔不是防限流的手段——Steam 对"不像浏览器"的请求
                    // 是直接拒绝（表现为 429），与快慢无关，相关处理在 SteamApi 的请求头里。
                    // 这里保留间隔只是让请求不要连成一条线。
                    // 真被限流时不再加速硬发，整批已经处于必定失败的状态，
                    // 由上层中止并提示，而不是靠缩短间隔把错误更快地刷出来。
                    if (rateLimited) break
                    delay(2000L)
                }
            }
            withContext(Dispatchers.Main) {
                title.text = if (rateLimited) "上架结束（账号被限流）" else "上架完成"
                counts.text = "成功 $ok · 失败 $fail · 跳过 $skip"
            }

            if (autoConfirmSwitch.isChecked) {
                val secret = identitySecretInput.text.toString().trim()
                if (secret.isBlank()) {
                    withContext(Dispatchers.Main) { appendLog("未填写令牌密钥，请打开 Steam App 手动确认挂单") }
                } else {
                    try {
                        // 确认密钥依赖 Steam 服务器时间，本机时钟偏差会导致确认被拒。
                        val offset = withContext(Dispatchers.IO) {
                            ConfirmationUtil.fetchServerTimeOffset(currentApi.client)
                        }
                        if (offset == null) {
                            withContext(Dispatchers.Main) {
                                appendLog("未能获取 Steam 服务器时间，将使用本机时间尝试确认")
                            }
                        }
                        val effectiveOffset = offset ?: 0L
                        val confirmations = withContext(Dispatchers.IO) {
                            ConfirmationUtil.fetchConfirmations(
                                currentApi.client, cookies, steamId, secret,
                                timeOffsetSeconds = effectiveOffset,
                                marketListingsOnly = true
                            )
                        }
                        if (confirmations.isEmpty()) {
                            Diagnostics.log("自动确认 · 待确认 0 条（尚未生成，或已被确认）")
                            withContext(Dispatchers.Main) { appendLog("没有需要确认的挂单") }
                        } else {
                            val success = withContext(Dispatchers.IO) {
                                ConfirmationUtil.multiConfirm(
                                    currentApi.client, cookies, steamId, secret,
                                    confirmations, timeOffsetSeconds = effectiveOffset
                                )
                            }
                            // 接口返回 false 时不会抛异常，只记录失败字样无法定位原因，
                            // 因此把「待确认条数 + 服务端是否认可」一并写进日志。
                            Diagnostics.log(
                                "自动确认 · 待确认 ${confirmations.size} 条 · " +
                                    if (success) "服务端已接受" else "服务端未接受（可能密钥不匹配或令牌已失效）"
                            )
                            withContext(Dispatchers.Main) {
                                appendLog(if (success) "已自动确认 ${confirmations.size} 条挂单" else "自动确认失败，请到 Steam App 手动确认")
                            }
                        }
                    } catch (e: Exception) {
                        Diagnostics.logFailure("自动确认挂单", e)
                        withContext(Dispatchers.Main) { appendLog("自动确认出错：${e.message}") }
                    }
                }
            } else if (ok > 0) {
                // 只有确实挂上去过才提示确认；全部失败时没有待确认的挂单，
                // 再让用户去 Steam App 点确认只会白跑一趟。
                withContext(Dispatchers.Main) { appendLog("请打开 Steam App → 确认，完成挂单确认") }
            }
            if (ok > 0) refreshInventory(silent = true)
        }
    }

    private fun showConfirmHelp() {
        val sheet = BottomSheetDialog(this, R.style.DarkBottomSheet)
        val view = layoutInflater.inflate(R.layout.sheet_confirm_help, null)
        sheet.setContentView(view)
        view.findViewById<View>(R.id.helpConfirmHelpClose).setOnClickListener { sheet.dismiss() }

        // 教程默认收起：先在「简要说明 + 风险提示」这一屏让用户判断要不要继续
        val tryToggle = view.findViewById<TextView>(R.id.helpConfirmTryToggle)
        val tutorial = view.findViewById<View>(R.id.helpConfirmTutorial)
        tryToggle.setOnClickListener {
            val expanded = tutorial.visibility == View.VISIBLE
            tutorial.visibility = if (expanded) View.GONE else View.VISIBLE
            tryToggle.text = if (expanded) "仍想尝试？" else "收起教程"
        }

        sheet.show()

        // 手势分工，解决「滚到底后继续上划却把面板划走」的问题：
        // 内容没滚到顶部时，面板不接管拖拽，手势全部交给 ScrollView；
        // 只有当内容已经在顶部、用户继续往下拽，才允许面板跟随手指并关闭。
        // 固定面板高度为屏幕的 85%，而不是让 BottomSheet 随内容伸缩。
        // 之前用 wrap_content + 代码动态限高，反复失败：面板会被撑到内容全高，
        // 超出部分（含底部按钮）被裁掉，滚动区域也拿不到。
        // 高度确定后，ScrollView 必定有可滚动空间，能一路滑到「知道了」。
        val dm = resources.displayMetrics
        val sheetHeight = (dm.heightPixels * 0.85f).toInt()
        view.layoutParams = view.layoutParams?.apply { height = sheetHeight }

        val scroll = findScrollView(view)
        sheet.behavior?.isHideable = true
        sheet.behavior?.skipCollapsed = true
        if (scroll != null) {
            // 手势分工：内容没到顶时，拖拽全部交给 ScrollView；
            // 只有内容已在顶部、继续下拉，才允许面板跟随手指关闭。
            sheet.behavior?.isDraggable = false
            scroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
                sheet.behavior?.isDraggable = scrollY <= 0
            }
        }
    }

    /** 在视图树里找到第一个 ScrollView（目前只用于帮助面板的手势接管判断）。 */
    private fun findScrollView(root: View): ScrollView? {
        if (root is ScrollView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findScrollView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun saveSecret() {
        prefs().edit()
            .putString("identitySecret", identitySecretInput.text.toString().trim())
            .putBoolean("autoConfirm", autoConfirmSwitch.isChecked)
            .apply()
        persistCurrentAccount()
    }

    // ---------- 导航 ----------

    private fun showInventoryTab() {
        inventoryPage.visibility = View.VISIBLE
        profilePage.visibility = View.GONE
        bottomSellBar.visibility = View.VISIBLE
        styleNav(true)
    }

    private fun showProfileTab() {
        inventoryPage.visibility = View.GONE
        profilePage.visibility = View.VISIBLE
        bottomSellBar.visibility = View.GONE
        styleNav(false)
    }

    private fun styleNav(inventory: Boolean) {
        val invColor = ContextCompat.getColor(this, if (inventory) R.color.accent else R.color.text_muted)
        val profColor = ContextCompat.getColor(this, if (inventory) R.color.text_muted else R.color.accent)
        val inv = navInventory as LinearLayout
        val prof = navProfile as LinearLayout
        (inv.getChildAt(0) as ImageView).setColorFilter(invColor)
        (inv.getChildAt(1) as TextView).setTextColor(invColor)
        (prof.getChildAt(0) as ImageView).setColorFilter(profColor)
        (prof.getChildAt(1) as TextView).setTextColor(profColor)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
