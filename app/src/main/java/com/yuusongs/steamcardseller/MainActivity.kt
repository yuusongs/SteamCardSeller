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
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private lateinit var refreshBtn: ImageView
    private lateinit var normalOptions: LinearLayout
    private lateinit var foilOptions: LinearLayout
    private lateinit var filterAll: TextView
    private lateinit var filterNormal: TextView
    private lateinit var filterFoil: TextView
    private lateinit var selectAllBtn: TextView
    private lateinit var statsView: TextView
    private lateinit var statsHelp: TextView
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
            onItemClick = { showCardDetail(it) },
            onSelectionChanged = { updateSelectionSummary() },
            modeProvider = { modeFor(it) },
            onRetryPrice = { retryCardPrice(it) }
        )
        cardList.layoutManager = LinearLayoutManager(this)
        cardList.adapter = adapter

        PrivacyNotice.show(this) {
            // 用户同意隐私条款后才开始记录诊断日志
            Diagnostics.onPrivacyAccepted(this)
            // 设备环境快照只写一次（含 WebView 内核版本），
            // 老版本 WebView 是网页登录失败的常见根因，排障时需要先看这一行。
            Diagnostics.logDeviceSnapshot(webViewVersionName())
            restoreSession()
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
            showLogin()
            startQrLogin()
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

    override fun onResume() {
        super.onResume()
        // 切后台再回来时不要重新生成二维码：保留当前会话和已显示的码，
        // 否则用户刚截的图会失效。只有会话已经结束才重新拉取。
        if (qrSession != null && authJob?.isActive == true) return
        if (qrSession != null && authJob?.isActive != true) {
            // 会话已结束（超时或被取消），重新开始一次扫码流程。
            startQrLogin()
        }
    }

    private fun applyAccount(account: StoredAccount) {
        try {
            applyAccountInternal(account)
        } catch (_: Exception) {
            // Never let a storage/Keystore failure crash the app; fall back to the login page.
            loadingAccount = false
            resetSessionForLogin()
        }
    }

    private fun applyAccountInternal(account: StoredAccount) {
        loadingAccount = true
        inventoryRequestId++
        refreshing = false
        authJob?.cancel()
        CookieManager.getInstance().removeAllCookies(null)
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
        api = SteamApi(cookies)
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
        allItems.clear()
        adapter.items.clear()
        adapter.notifyDataSetChanged()
        updateSelectionSummary()
        showMain()
        loadingAccount = false
        loadProfile()
        refreshInventory(silent = true)
        // 手续费下限与费率随钱包和发行商而变，拉到真实值后界面价格才与
        // Steam 确认页对得上。拉失败会退回人民币默认值。
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { api?.fetchPricingConfig() }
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

    private fun prepareAddAccount() {
        persistCurrentAccount()
        resetSessionForLogin()
        toast("请登录要添加的新账号")
    }

    private fun resetSessionForLogin() {
        loadingAccount = true
        inventoryRequestId++
        refreshing = false
        authJob?.cancel()
        CookieManager.getInstance().removeAllCookies(null)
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
        allItems.clear()
        adapter.items.clear()
        adapter.notifyDataSetChanged()
        updateSelectionSummary()
        showLogin()
        loadingAccount = false
        startQrLogin()
    }

    private fun bindViews() {
        loginPanel = findViewById(R.id.loginPanel)
        mainPanel = findViewById(R.id.mainPanel)
        webView = findViewById(R.id.webView)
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
        profileNickname = findViewById(R.id.profileNickname)
        profileSteamId = findViewById(R.id.profileSteamId)
        refreshBtn = findViewById(R.id.refreshBtn)
        normalOptions = findViewById(R.id.normalOptions)
        foilOptions = findViewById(R.id.foilOptions)
        filterAll = findViewById(R.id.filterAll)
        filterNormal = findViewById(R.id.filterNormal)
        filterFoil = findViewById(R.id.filterFoil)
        selectAllBtn = findViewById(R.id.selectAllBtn)
        statsView = findViewById(R.id.statsView)
        statsHelp = findViewById(R.id.statsHelp)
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
        qrRefresh.setOnClickListener { startQrLogin() }
        qrCopy.setOnClickListener {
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
        loginBtn.setOnClickListener { startCredentialLogin() }
        fallbackWebBtn.setOnClickListener { showWebLogin() }

        refreshBtn.setOnClickListener { refreshInventory() }

        // 下拉刷新：此前提示文字已经承诺「下拉或点击右上角刷新库存」，
        // 但实际只实现了按钮，用户下拉没有反应。
        swipeRefresh.setColorSchemeColors(ContextCompat.getColor(this, R.color.accent))
        swipeRefresh.setProgressBackgroundColorSchemeColor(ContextCompat.getColor(this, R.color.surface_elevated))
        swipeRefresh.setDistanceToTriggerSync(160)
        swipeRefresh.setOnRefreshListener { refreshInventory() }
        filterAll.setOnClickListener { setFilter(0) }
        // 统计口径说明：条目数与实物张数可能不同，用户看到两个数字容易以为出错
        statsHelp.setOnClickListener { showStatsHelp() }
        filterNormal.setOnClickListener { setFilter(1) }
        filterFoil.setOnClickListener { setFilter(2) }
        selectAllBtn.setOnClickListener { toggleSelectAll() }
        sellBtn.setOnClickListener { sellItems(allItems.filter { it.selected }) }

        navInventory.setOnClickListener { showInventoryTab() }
        navProfile.setOnClickListener { showProfileTab() }
        findViewById<View>(R.id.aboutRow).setOnClickListener { startActivity(Intent(this, AboutActivity::class.java)) }
        findViewById<Button>(R.id.confirmHelpBtn).setOnClickListener { showConfirmHelp() }
        findViewById<TextView>(R.id.aboutVersionHint).text = "v${BuildConfig.VERSION_NAME}"
        findViewById<View>(R.id.diagnosticsRow).setOnClickListener {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        }
        findViewById<Button>(R.id.switchAccountBtn).setOnClickListener {
            persistCurrentAccount()
            accountSwitchLauncher.launch(Intent(this, AccountSwitchActivity::class.java))
        }
        findViewById<Button>(R.id.logoutBtn).setOnClickListener { confirmLogout() }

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
        webView.visibility = View.GONE
        loginPanel.visibility = View.VISIBLE
        mainPanel.visibility = View.GONE
    }

    private fun showMain() {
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

    private fun tryGrabCookies() {
        val cookie = CookieManager.getInstance().getCookie("https://steamcommunity.com") ?: return
        if (!cookie.contains("steamLoginSecure")) return
        val map = cookie.split("; ").associate {
            val i = it.indexOf('=')
            if (i < 0) "" to "" else it.substring(0, i) to it.substring(i + 1)
        }
        val secure = map["steamLoginSecure"] ?: return
        val id = URLDecoder.decode(secure, "UTF-8").substringBefore("||")
        if (id.isBlank()) return
        sessionId = map["sessionid"]?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString().replace("-", "")
        saveLogin(SteamAuth.LoginTokens(id, sessionId, cookie, "", ""))
    }

    private fun startQrLogin() {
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
                    qrHint.text = "二维码获取失败，请点刷新重试"
                    loginStatus.text = e.message ?: "网络异常"
                }
            }
        }
    }
    private fun renderQr(url: String) {
        try {
            val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 512, 512)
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
        loginBtn.isEnabled = false
        loginStatus.text = "正在连接 Steam…"
        authJob?.cancel()
        authJob = lifecycleScope.launch {
            try {
                val session = withContext(Dispatchers.IO) {
                    SteamAuth.beginCredentialsSession(account, password)
                }
                credSession = session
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
                    return@launch
                }
                if (code.isNotBlank()) {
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
                Diagnostics.logFailure("登录 Steam", e)
                loginStatus.text = e.message ?: "登录失败，请稍后重试"
                loginBtn.text = "登录 Steam"
                loginBtn.isEnabled = true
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
        repeat(100) {
            val result = withContext(Dispatchers.IO) { SteamAuth.pollStatus(cid, rid) }
            if (result.newClientId != 0L) cid = result.newClientId
            // Steam 会在会话空闲时轮换 challenge URL。扫码登录必须保持二维码稳定，
            // 否则用户刚截的图会作废；只有用户主动点刷新时才允许换码。
            if (allowChallengeRefresh && result.newChallengeUrl.isNotBlank()) {
                qrSession = qrSession?.copy(challengeUrl = result.newChallengeUrl)
                withContext(Dispatchers.Main) { renderQr(result.newChallengeUrl) }
            }
            if (result.refreshToken.isNotBlank()) {
                val name = expectedAccount.ifBlank { result.accountName }
                val tokens = withContext(Dispatchers.IO) {
                    SteamAuth.finalizeToCookies(result.refreshToken, name)
                }
                saveLogin(tokens)
                return
            }
            delay(waitMs)
        }
        throw IllegalStateException("登录等待超时，请刷新二维码或重新登录")
    }

    private fun saveLogin(tokens: SteamAuth.LoginTokens) {
        if (!SteamApi.isValidSteamId64(tokens.steamId)) {
            loginBtn.isEnabled = true
            loginBtn.text = "登录 Steam"
            toast("Steam 返回了无法识别的账号信息，请重新登录")
            return
        }
        Diagnostics.log("登录成功 · 方式=Steam 认证")
        steamId = tokens.steamId
        loadPendingAssets(tokens.steamId)
        sessionId = tokens.sessionId
        cookies = tokens.cookies
        refreshToken = tokens.refreshToken
        accountName = tokens.accountName
        currentAccount = currentAccount?.takeIf { it.steamId == steamId }
        persistCurrentAccount()
        api = SteamApi(cookies)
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
            val profile = withContext(Dispatchers.IO) {
                try {
                    SteamApi(cookies).fetchProfile(requestSteamId)
                } catch (_: Exception) {
                    // 无网络或请求失败时保留已缓存的资料，不要退化成占位名称。
                    SteamProfile(requestSteamId, cachedNickname ?: "", "")
                }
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
        val remaining = accountStore.listAccounts().filterNot { it.steamId == steamId }
        AlertDialog.Builder(this)
            .setTitle("退出当前账号？")
            .setMessage(
                if (remaining.isEmpty()) {
                    "将清除本机保存的当前账号登录状态。"
                } else {
                    "将移除当前账号，并切换到另一个已保存账号。"
                }
            )
            .setNegativeButton("取消", null)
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
                val foilCount = cards.count { it.isFoil }
                val totalUnits0 = cards.sumOf { it.amount.coerceAtLeast(1) }
                val foilUnits0 = cards.filter { it.isFoil }.sumOf { it.amount.coerceAtLeast(1) }
                statsView.text = "共 $totalUnits0 张 · 普通 ${totalUnits0 - foilUnits0} 张 · 闪卡 $foilUnits0 张"

                val unique = cards.map { it.hashName }.distinct()
                val priceMap = HashMap<String, PriceInfo?>()
                // 记录每个查询失败的名称与原因，供日志与「重新获取价格」使用
                val failedPrices = LinkedHashMap<String, String>()
                for ((index, name) in unique.withIndex()) {
                    if (requestId != inventoryRequestId || requestSteamId != steamId) return@launch
                    val info = withContext(Dispatchers.IO) { currentApi.fetchPrice(name) }
                    priceMap[name] = info
                    if (info == null) {
                        failedPrices[name] = currentApi.lastPriceError.ifBlank { "未知原因" }
                    }
                    if (index % 5 == 0) {
                        withContext(Dispatchers.Main) {
                            if (requestId == inventoryRequestId && requestSteamId == steamId) {
                                // 这里是按卡牌种类查价，同名卡只查一次；
                                // 与下方「已选 n 张」的实体张数不是同一个口径，
                                // 因此标清「种」，避免看成对不上的数字。
                                statsView.text = "正在查询价格 ${index + 1}/${unique.size}…"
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
                statsHelp.visibility = if (cards.size < totalUnits) View.VISIBLE else View.GONE
                    }
                }
            } catch (e: Exception) {
                Diagnostics.logFailure("拉取库存", e)
                withContext(Dispatchers.Main) {
                    if (requestId == inventoryRequestId && requestSteamId == steamId) {
                        statsView.text = e.message ?: "库存拉取失败"
                        if (!silent) toast(e.message ?: "库存拉取失败")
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
    private fun showStatsHelp() {
        val selected = allItems.filter { it.selected }
        val entries = allItems.size
        val units = allItems.sumOf { it.amount.coerceAtLeast(1) }
        val msg = "库存里同一个卡牌可能一次叠着多张，列表把它们合并成一行显示。\n\n" +
            "所以条目数和实物张数会不一样：\n" +
            "· 当前共 $entries 个条目\n" +
            "· 展开后是 $units 张卡\n" +
            "· 已选 ${selected.size} 个条目，" +
            "共 ${selected.sumOf { it.amount.coerceAtLeast(1) }} 张\n\n" +
            "上架时按实际张数逐张挂出，不影响结果。"
        AlertDialog.Builder(this)
            .setTitle("为什么数字对不上")
            .setMessage(msg)
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun updateSelectionSummary() {
        val selected = allItems.filter { it.selected }
        var sum = 0.0
        var priced = 0
        selected.forEach { item ->
            val mode = modeFor(item)
            if (item.customBuyerCents != null) {
                sum += effectiveReceiveCents(item, 0) / 100.0 * item.amount
                priced++
            } else if (item.lowestCents >= 0 && mode >= 0) {
                sum += receiveCents(item, mode) / 100.0 * item.amount
                priced++
            }
        }
        selectionSummary.text = "已选 ${selected.size} 张"
        selectionEstimate.text = if (priced < selected.size) {
            "价格查询中…"
        } else {
            "预计到手 ¥%.2f".format(sum)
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
        val week = view.findViewById<Button>(R.id.dWeek)
        val month = view.findViewById<Button>(R.id.dMonth)
        val all = view.findViewById<Button>(R.id.dAll)
        val customPrice = view.findViewById<EditText>(R.id.dCustomPrice)
        val customReceive = view.findViewById<TextView>(R.id.dCustomReceive)
        val resetPrice = view.findViewById<Button>(R.id.dResetPrice)

        icon.load(item.iconUrl) { crossfade(true) }
        name.text = item.name
        game.text = item.gameName + if (item.isFoil) "  ·  闪卡" else ""
        fun baseInfo(): String = buildString {
            if (item.lowestCents >= 0) {
                append("最低 ¥%.2f · 中位 ¥%.2f".format(item.lowestCents / 100.0, item.medianCents / 100.0))
                if (item.volume24h >= 0) append(" · 24h ${item.volume24h} 件")
            }
        }
        info.text = baseInfo() + "\n走势加载中…"

        val currentMode = modeFor(item)
        fun refreshCustomReceive() {
            customReceive.text = when {
                item.customBuyerCents != null -> {
                    val receive = effectiveReceiveCents(item, 0)
                    "买家付 ¥%.2f   →   实收 ¥%.2f".format(
                        buyerPaysCents(receive.toInt()) / 100.0,
                        receive / 100.0
                    )
                }
                currentMode < 0 -> "当前自动策略：暂不出售"
                item.lowestCents < 0 -> "尚未获取到自动定价"
                else -> {
                    val receive = receiveCents(item, currentMode)
                    "买家付 ¥%.2f   →   实收 ¥%.2f".format(
                        buyerPaysCents(receive.toInt()) / 100.0,
                        receive / 100.0
                    )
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
            item.customBuyerCents = null
            customPrice.setText("")
            refreshCustomReceive()
            adapter.notifyDataSetChanged()
            updateSelectionSummary()
        }

        dialog.show()

        var history: List<PricePoint> = emptyList()
        fun applyRange(count: Int) {
            val data = if (count <= 0 || history.size <= count) history else history.takeLast(count)
            chart.setData(data)
        }
        fun styleRange(active: Button) {
            listOf(week, month, all).forEach {
                it.setBackgroundResource(if (it === active) R.drawable.bg_segment_active else android.R.color.transparent)
                it.setTextColor(ContextCompat.getColor(this, if (it === active) R.color.blue else R.color.text_sub))
            }
        }
        week.setOnClickListener { applyRange(24 * 7); styleRange(week) }
        month.setOnClickListener { applyRange(24 * 30); styleRange(month) }
        all.setOnClickListener { applyRange(0); styleRange(all) }
        view.findViewById<Button>(R.id.dSellOne).setOnClickListener {
            dialog.dismiss()
            sellItems(listOf(item))
        }

        lifecycleScope.launch {
            try {
                history = withContext(Dispatchers.IO) { currentApi.fetchPriceHistory(item.hashName) }
                info.text = baseInfo() + if (history.isEmpty()) "\n暂无走势数据" else "\n共 ${history.size} 个采样点"
                applyRange(24 * 30)
                styleRange(month)
            } catch (e: Exception) {
                info.text = baseInfo() + "\n走势加载失败：${e.message}"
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
                                appendLog("✓ ${item.name}${if (item.amount > 1) " (${index + 1}/${item.amount})" else ""} · 买家付 ¥%.2f$tail".format(buyerPaysCents(receive.toInt()) / 100.0))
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
                    // 正常节奏 4 秒一张，降低触发限流的概率；
                    // 已限流时每张只发一次、结果必然失败，间隔缩到 1 秒，
                    // 让用户尽快看完结果而不是逐张干等。
                    delay(if (rateLimited) 1000L else 4000L)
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
        val scroll = findScrollView(view)
        sheet.behavior?.isHideable = true
        sheet.behavior?.skipCollapsed = true
        if (scroll != null) {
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
