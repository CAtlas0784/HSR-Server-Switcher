package dev.hsr.localswitcher.ui

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.hsr.localswitcher.config.HookTelemetryStore
import dev.hsr.localswitcher.config.ServerMode
import dev.hsr.localswitcher.config.SwitcherConfigStore
import dev.hsr.localswitcher.config.SwitcherState
import dev.hsr.localswitcher.provider.SwitcherConfigProvider
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Primary Switcher UI letting non-root users toggle between Official HSR servers and a Local dispatch server,
 * configure custom domains/packages/probe paths, monitor live Hook Telemetry & Logs reported by the hooked process,
 * and edit optional native patch profiles.
 */
class MainActivity : Activity() {

    private companion object {
        val BG_COLOR = Color.parseColor("#0F1219")
        val SURFACE_COLOR = Color.parseColor("#181C27")
        val SURFACE_ALT_COLOR = Color.parseColor("#202636")
        val BORDER_COLOR = Color.parseColor("#2B3348")
        val ACCENT_CYAN = Color.parseColor("#54C3F7")
        val ACCENT_PINK = Color.parseColor("#EB6F92")
        val GREEN_COLOR = Color.parseColor("#4FD18B")
        val AMBER_COLOR = Color.parseColor("#F6C177")
        val TEXT_PRIMARY = Color.parseColor("#EEF2F8")
        val TEXT_SECONDARY = Color.parseColor("#97A3B8")
    }

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val telemetryTicker = object : Runnable {
        override fun run() {
            if (activeTab == 1) {
                refreshHookStatusUi()
                mainHandler.postDelayed(this, 2000L)
            }
        }
    }

    private lateinit var state: SwitcherState
    private var activeTab = 0

    // Header
    private lateinit var modeBadge: TextView

    // Tab views & nav
    private lateinit var switcherTabView: View
    private lateinit var statusTabView: View
    private lateinit var patchesTabView: View
    private lateinit var guideTabView: View
    private lateinit var tabButtons: Array<Button>

    // Switcher tab controls
    private lateinit var officialBtn: Button
    private lateinit var localBtn: Button
    private lateinit var activeRouteText: TextView
    private lateinit var targetUrlInput: EditText
    private lateinit var probePathInput: EditText
    private lateinit var domainsCsvInput: EditText
    private lateinit var packagesCsvInput: EditText
    private lateinit var hookJavaCheck: CheckBox
    private lateinit var sslUnpinCheck: CheckBox
    private lateinit var hookWebViewCheck: CheckBox
    private lateinit var serverProbeText: TextView
    private lateinit var envSummaryText: TextView
    private lateinit var launchGameBtn: Button

    // Hook Status tab controls
    private lateinit var hookBadgeText: TextView
    private lateinit var hookMetaText: TextView
    private lateinit var hookLogText: TextView
    private lateinit var hookLogScroll: ScrollView

    // Native patches tab controls
    private lateinit var patchesJsonInput: EditText
    private lateinit var patchStatusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < 35) {
            @Suppress("DEPRECATION")
            window?.statusBarColor = BG_COLOR
            @Suppress("DEPRECATION")
            window?.navigationBarColor = SURFACE_COLOR
        }

        state = SwitcherConfigStore.load(this)
        setContentView(buildRootView())
        bindStateToUi()
        refreshEnvironmentInfo()
        refreshHookStatusUi()
        probeLocalServer()
    }

    override fun onResume() {
        super.onResume()
        refreshHookStatusUi()
        if (activeTab == 1) {
            mainHandler.removeCallbacks(telemetryTicker)
            mainHandler.postDelayed(telemetryTicker, 2000L)
        }
    }

    override fun onPause() {
        mainHandler.removeCallbacks(telemetryTicker)
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun buildRootView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(BG_COLOR)
            fitsSystemWindows = true
        }

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setBackgroundColor(SURFACE_COLOR)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleText = TextView(this).apply {
            text = "HSR Server Switcher"
            textSize = 18f
            setTextColor(TEXT_PRIMARY)
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        }
        val subtitleText = TextView(this).apply {
            text = "Official <-> Local Switcher · Live Telemetry"
            textSize = 12f
            setTextColor(TEXT_SECONDARY)
        }
        titleCol.addView(titleText)
        titleCol.addView(subtitleText)

        modeBadge = TextView(this).apply {
            textSize = 11f
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        header.addView(titleCol)
        header.addView(modeBadge)
        root.addView(header)

        // Content host
        val contentHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        switcherTabView = buildSwitcherTab()
        statusTabView = buildHookStatusTab()
        patchesTabView = buildPatchesTab()
        guideTabView = buildGuideTab()

        contentHost.addView(switcherTabView)
        contentHost.addView(statusTabView)
        contentHost.addView(patchesTabView)
        contentHost.addView(guideTabView)
        root.addView(contentHost)

        // Bottom tab bar
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setBackgroundColor(SURFACE_COLOR)
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        tabButtons = arrayOf(
            createTabButton("Switcher", 0),
            createTabButton("Hook Status", 1),
            createTabButton("Native", 2),
            createTabButton("Guide", 3)
        )
        tabButtons.forEach { tabBar.addView(it) }
        root.addView(tabBar)

        switchTab(0)
        return root
    }

    private fun buildSwitcherTab(): View {
        val scroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }

        // Mode Card
        val modeCard = createCard("Server Mode Switch")
        val modeToggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        officialBtn = makeActionButton("Official", SURFACE_ALT_COLOR, TEXT_PRIMARY, BORDER_COLOR).apply {
            setOnClickListener { updateMode(ServerMode.OFFICIAL) }
        }
        localBtn = makeActionButton("Local :21000", ACCENT_CYAN, Color.parseColor("#081018")).apply {
            setOnClickListener { updateMode(ServerMode.LOCAL) }
        }
        modeToggleRow.addView(
            officialBtn,
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(8) }
        )
        modeToggleRow.addView(localBtn, LinearLayout.LayoutParams(0, dp(48), 1f))
        modeCard.addView(modeToggleRow)

        activeRouteText = TextView(this).apply {
            textSize = 13f
            setTextColor(TEXT_SECONDARY)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        modeCard.addView(activeRouteText)
        body.addView(modeCard)

        // Configurable Redirection Rules Card (zero hardcoded lock-in)
        val cfgCard = createCard("Redirection & Target Rules")
        cfgCard.addView(makeFieldLabel("Local Dispatch Base URL"))
        targetUrlInput = makeStyledEditText(SwitcherState.DEFAULT_LOCAL_URL, singleLine = true)
        cfgCard.addView(targetUrlInput, fieldLayoutParams())

        cfgCard.addView(makeFieldLabel("Health Probe Path"))
        probePathInput = makeStyledEditText(SwitcherState.DEFAULT_PROBE_PATH, singleLine = true)
        cfgCard.addView(probePathInput, fieldLayoutParams())

        cfgCard.addView(makeFieldLabel("Redirect Domains (comma-separated)"))
        domainsCsvInput = makeStyledEditText(SwitcherState.DEFAULT_DOMAINS_CSV, singleLine = false)
        cfgCard.addView(domainsCsvInput, fieldLayoutParams())

        cfgCard.addView(makeFieldLabel("Target Game Packages (comma-separated)"))
        packagesCsvInput = makeStyledEditText(SwitcherState.DEFAULT_PACKAGES_CSV, singleLine = false)
        cfgCard.addView(packagesCsvInput, fieldLayoutParams())

        hookJavaCheck = CheckBox(this).apply {
            text = "Redirect Java HTTP / OkHttp requests"
            setTextColor(TEXT_PRIMARY)
            textSize = 13f
        }
        sslUnpinCheck = CheckBox(this).apply {
            text = "Bypass Java SSL Pinning / TrustManager (Local mode)"
            setTextColor(TEXT_PRIMARY)
            textSize = 13f
        }
        hookWebViewCheck = CheckBox(this).apply {
            text = "Redirect embedded WebView SDK / login URLs"
            setTextColor(TEXT_PRIMARY)
            textSize = 13f
        }
        cfgCard.addView(hookJavaCheck)
        cfgCard.addView(sslUnpinCheck)
        cfgCard.addView(hookWebViewCheck)

        val saveBtn = makeActionButton("Save Config & Rules", SURFACE_ALT_COLOR, TEXT_PRIMARY, BORDER_COLOR).apply {
            setOnClickListener { saveSwitcherInputs() }
        }
        cfgCard.addView(
            saveBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply {
                topMargin = dp(10)
            }
        )
        body.addView(cfgCard)

        // Live Server Health & Client Launch Card
        val statusCard = createCard("Local Dispatch & Client Status")
        serverProbeText = TextView(this).apply {
            text = "Checking..."
            textSize = 12.5f
            setTextColor(TEXT_SECONDARY)
        }
        statusCard.addView(
            serverProbeText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        envSummaryText = TextView(this).apply {
            textSize = 12f
            setTextColor(TEXT_SECONDARY)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        statusCard.addView(
            envSummaryText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val checkBtn = makeActionButton("Check Server", SURFACE_ALT_COLOR, TEXT_PRIMARY, BORDER_COLOR).apply {
            setOnClickListener { probeLocalServer() }
        }
        launchGameBtn = makeActionButton("Launch Game", GREEN_COLOR, Color.parseColor("#081018")).apply {
            setOnClickListener { launchInstalledGame() }
        }
        actionRow.addView(
            checkBtn,
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(8) }
        )
        actionRow.addView(launchGameBtn, LinearLayout.LayoutParams(0, dp(44), 1f))
        statusCard.addView(actionRow)
        body.addView(statusCard)

        scroll.addView(body)
        return scroll
    }

    private fun buildHookStatusTab(): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        val summaryCard = createCard("Hook Runtime Telemetry")
        hookBadgeText = TextView(this).apply {
            text = "NO REPORT YET"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
            setTextColor(AMBER_COLOR)
        }
        summaryCard.addView(
            hookBadgeText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        )

        hookMetaText = TextView(this).apply {
            textSize = 12f
            setTextColor(TEXT_PRIMARY)
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        summaryCard.addView(hookMetaText)
        layout.addView(summaryCard)

        val logHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val logTitle = TextView(this).apply {
            text = "Live Hook Log"
            textSize = 14f
            setTextColor(ACCENT_CYAN)
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val refreshBtn = makeSmallButton("Refresh").apply {
            setOnClickListener { refreshHookStatusUi() }
        }
        val clearBtn = makeSmallButton("Clear").apply {
            setOnClickListener {
                HookTelemetryStore.clear(this@MainActivity)
                refreshHookStatusUi()
            }
        }
        logHeaderRow.addView(logTitle)
        logHeaderRow.addView(
            refreshBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { rightMargin = dp(6) }
        )
        logHeaderRow.addView(clearBtn)
        layout.addView(logHeaderRow)

        hookLogScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            background = makeRoundedDrawable(Color.parseColor("#0A0C12"), BORDER_COLOR, 10)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        hookLogText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#D4DCEB"))
            setTextIsSelectable(true)
        }
        hookLogScroll.addView(hookLogText)
        layout.addView(hookLogScroll)

        return layout
    }

    private fun buildPatchesTab(): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        val info = TextView(this).apply {
            text = "Optional Native Patch Profile (JSON):\n" +
                "Because Android HSR is an IL2CPP native game, URL dispatch or RSA checks inside libil2cpp.so " +
                "need verified version-specific RVA hex patches when switching to Local mode. Java HTTP & SSL hooks run automatically."
            textSize = 12f
            setTextColor(TEXT_SECONDARY)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        layout.addView(
            info,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        patchStatusText = TextView(this).apply {
            textSize = 12.5f
            setTextColor(AMBER_COLOR)
        }
        layout.addView(
            patchStatusText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        patchesJsonInput = EditText(this).apply {
            hint = "[]"
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(TEXT_PRIMARY)
            setHintTextColor(TEXT_SECONDARY)
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = makeRoundedDrawable(Color.parseColor("#0A0C12"), BORDER_COLOR, 10)
        }
        layout.addView(patchesJsonInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val resetBtn = makeActionButton("Clear []", SURFACE_ALT_COLOR, TEXT_PRIMARY, BORDER_COLOR).apply {
            setOnClickListener {
                patchesJsonInput.setText("[]")
                saveNativeProfile()
            }
        }
        val saveProfileBtn = makeActionButton("Validate & Save", ACCENT_CYAN, Color.parseColor("#081018")).apply {
            setOnClickListener { saveNativeProfile() }
        }
        row.addView(resetBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(8) })
        row.addView(saveProfileBtn, LinearLayout.LayoutParams(0, dp(44), 1f))
        layout.addView(row)

        return layout
    }

    private fun buildGuideTab(): View {
        val scroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }

        val guideCard = createCard("วิธีใช้งานบนมือถือไม่ Root (ไม่ต้องมีคอม)")
        val guideBody = TextView(this).apply {
            text = "1. รวมไฟล์เกมเป็น APK เดียว (ถ้าลงจาก Play Store แบบ Split APK):\n" +
                "   • ใช้แอป AntiSplit M รวมไฟล์ .apkm / แอปเกมที่ติดตั้งอยู่ให้เป็นไฟล์ base.apk เดียว\n\n" +
                "2. สำรองข้อมูลเกม (~20+ GB) ก่อนถอนตัวเดิม:\n" +
                "   • เปิด Wireless Debugging เพื่อเชื่อม Shizuku จากในมือถือเอง\n" +
                "   • ใช้แอปจัดการไฟล์ที่รองรับ Shizuku ย้าย/คัดลอก Android/data/<package> ออกมาเก็บไว้ข้างนอกก่อน\n\n" +
                "3. ฝังโมดูล Switcher ด้วย LSPatch (ทำครั้งเดียว):\n" +
                "   • เปิดแอป LSPatch บนมือถือ เลือกไฟล์ APK เกมที่รวมไว้แล้ว\n" +
                "   • เลือกโหมด Integrated (ฝังตัวโมดูล Switcher APK นี้เข้าไป) หรือ Local (เชื่อมผ่าน LSPatch Manager)\n" +
                "   • ถอนการติดตั้งเกมเดิม ติดตั้ง APK ที่ Patch แล้ว และย้ายโฟลเดอร์ Android/data กลับเข้าที่เดิม\n\n" +
                "4. สลับเซิร์ฟและเช็ก Hook Status:\n" +
                "   • เลือก Official หรือ Local :21000 แล้วกดปุ่ม Launch Game จากแอปนี้ (ช่วยส่งสิทธิ์เชื่อม Config บน Android 11+)\n" +
                "   • เปิดแท็บ Hook Status เพื่อดูว่าเกมโหลดโมดูลติดไหม อ่านได้โหมดอะไร และดักจับ Request ไปกี่ครั้งแล้ว"
            textSize = 12.5f
            setTextColor(TEXT_PRIMARY)
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        guideCard.addView(guideBody)
        body.addView(guideCard)

        val bridgeCard = createCard("ContentProvider Config & Telemetry URI")
        val bridgeText = TextView(this).apply {
            text = "content://dev.hsr.localswitcher.provider/config\n" +
                "Methods: get_config | report_status | clear_telemetry"
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(TEXT_SECONDARY)
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        bridgeCard.addView(bridgeText)
        body.addView(bridgeCard)

        scroll.addView(body)
        return scroll
    }

    private fun updateMode(mode: ServerMode) {
        state = SwitcherConfigStore.save(
            this,
            state.copy(
                mode = mode,
                targetBaseUrl = targetUrlInput.text?.toString() ?: state.targetBaseUrl,
                probePath = probePathInput.text?.toString() ?: state.probePath,
                targetDomainsCsv = domainsCsvInput.text?.toString() ?: state.targetDomainsCsv,
                targetPackagesCsv = packagesCsvInput.text?.toString() ?: state.targetPackagesCsv,
                hookJavaNetwork = hookJavaCheck.isChecked,
                sslUnpinning = sslUnpinCheck.isChecked,
                hookWebView = hookWebViewCheck.isChecked
            )
        )
        bindStateToUi()
        refreshEnvironmentInfo()
        val label = if (mode == ServerMode.LOCAL) "Switched to Local (${state.targetBaseUrl})" else "Switched to Official"
        Toast.makeText(this, "$label · Restart game if open.", Toast.LENGTH_SHORT).show()
    }

    private fun saveSwitcherInputs() {
        state = SwitcherConfigStore.save(
            this,
            state.copy(
                targetBaseUrl = targetUrlInput.text?.toString() ?: SwitcherState.DEFAULT_LOCAL_URL,
                probePath = probePathInput.text?.toString() ?: SwitcherState.DEFAULT_PROBE_PATH,
                targetDomainsCsv = domainsCsvInput.text?.toString() ?: SwitcherState.DEFAULT_DOMAINS_CSV,
                targetPackagesCsv = packagesCsvInput.text?.toString() ?: SwitcherState.DEFAULT_PACKAGES_CSV,
                hookJavaNetwork = hookJavaCheck.isChecked,
                sslUnpinning = sslUnpinCheck.isChecked,
                hookWebView = hookWebViewCheck.isChecked
            )
        )
        bindStateToUi()
        refreshEnvironmentInfo()
        probeLocalServer()
        Toast.makeText(this, "Saved Switcher config & rules.", Toast.LENGTH_SHORT).show()
    }

    private fun saveNativeProfile() {
        val raw = patchesJsonInput.text?.toString().orEmpty().trim().ifEmpty { "[]" }
        val result = SwitcherConfigStore.parseAndValidateNativePatches(raw)
        if (result.isFailure) {
            val msg = result.exceptionOrNull()?.message ?: "Invalid JSON format"
            patchStatusText.text = "Invalid: $msg"
            patchStatusText.setTextColor(ACCENT_PINK)
            Toast.makeText(this, "Invalid patch profile JSON", Toast.LENGTH_SHORT).show()
            return
        }

        state = SwitcherConfigStore.save(this, state.copy(nativePatchesJson = raw))
        bindStateToUi()
        Toast.makeText(this, "Saved ${result.getOrDefault(emptyList()).size} native patch entries.", Toast.LENGTH_SHORT).show()
    }

    private fun bindStateToUi() {
        val isLocal = state.mode == ServerMode.LOCAL
        modeBadge.text = if (isLocal) "LOCAL" else "OFFICIAL"
        modeBadge.setTextColor(if (isLocal) GREEN_COLOR else AMBER_COLOR)
        modeBadge.background = makeRoundedDrawable(
            SURFACE_ALT_COLOR,
            if (isLocal) GREEN_COLOR else AMBER_COLOR,
            99
        )

        if (isLocal) {
            localBtn.background = makeRoundedDrawable(ACCENT_CYAN, ACCENT_CYAN, 12)
            localBtn.setTextColor(Color.parseColor("#081018"))
            officialBtn.background = makeRoundedDrawable(SURFACE_ALT_COLOR, BORDER_COLOR, 12)
            officialBtn.setTextColor(TEXT_PRIMARY)
            activeRouteText.text = "Active Mode: LOCAL\nTraffic matching ${state.targetDomains.size} domain rule(s) redirects to ${state.targetBaseUrl}."
            activeRouteText.setTextColor(GREEN_COLOR)
        } else {
            officialBtn.background = makeRoundedDrawable(AMBER_COLOR, AMBER_COLOR, 12)
            officialBtn.setTextColor(Color.parseColor("#081018"))
            localBtn.background = makeRoundedDrawable(SURFACE_ALT_COLOR, BORDER_COLOR, 12)
            localBtn.setTextColor(TEXT_PRIMARY)
            activeRouteText.text = "Active Mode: OFFICIAL\nHooks stay idle (passthrough) so the game connects directly to official servers."
            activeRouteText.setTextColor(TEXT_SECONDARY)
        }

        if (!targetUrlInput.hasFocus()) targetUrlInput.setText(state.targetBaseUrl)
        if (!probePathInput.hasFocus()) probePathInput.setText(state.probePath)
        if (!domainsCsvInput.hasFocus()) domainsCsvInput.setText(state.targetDomainsCsv)
        if (!packagesCsvInput.hasFocus()) packagesCsvInput.setText(state.targetPackagesCsv)

        hookJavaCheck.isChecked = state.hookJavaNetwork
        sslUnpinCheck.isChecked = state.sslUnpinning
        hookWebViewCheck.isChecked = state.hookWebView

        if (!patchesJsonInput.hasFocus()) {
            patchesJsonInput.setText(state.nativePatchesJson)
        }

        val parsed = SwitcherConfigStore.parseAndValidateNativePatches(state.nativePatchesJson).getOrNull()
        if (parsed == null) {
            patchStatusText.text = "Patch profile JSON needs review"
            patchStatusText.setTextColor(ACCENT_PINK)
        } else if (parsed.isEmpty()) {
            patchStatusText.text = "0 native patches configured (Java hooks active in Local mode)"
            patchStatusText.setTextColor(AMBER_COLOR)
        } else {
            patchStatusText.text = "${parsed.size} native patch entry(ies) ready in Local mode"
            patchStatusText.setTextColor(GREEN_COLOR)
        }
    }

    private fun refreshHookStatusUi() {
        val telemetry = HookTelemetryStore.load(this)
        if (telemetry.lastEventTimeMs <= 0L || telemetry.packageName.isEmpty()) {
            hookBadgeText.text = "NO HOOK REPORT YET"
            hookBadgeText.setTextColor(AMBER_COLOR)
            hookMetaText.text =
                "Waiting for a hooked game process to report via SwitcherConfigProvider.call(report_status).\n" +
                "Tip: Patch the game with LSPatch, switch mode, then tap Launch Game."
            hookLogText.text = "(no events recorded yet)"
            return
        }

        val isLocal = telemetry.appliedMode.equals(ServerMode.LOCAL.wireValue, ignoreCase = true)
        hookBadgeText.text = if (isLocal) "HOOK ACTIVE · LOCAL" else "HOOK ACTIVE · OFFICIAL (PASSTHROUGH)"
        hookBadgeText.setTextColor(if (isLocal) GREEN_COLOR else ACCENT_CYAN)

        val timeFormatted = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(telemetry.lastEventTimeMs))
        hookMetaText.text = buildString {
            appendLine("• Hooked Package: ${telemetry.packageName} (PID ${telemetry.pid})")
            appendLine("• Mode Applied: ${telemetry.appliedMode.uppercase()} (${telemetry.targetBaseUrl})")
            appendLine("• Intercepted Requests: ${telemetry.redirectCount} · SSL Bypasses: ${telemetry.sslBypassCount}")
            appendLine("• Native Modules: ${telemetry.nativeLoadedModules.ifEmpty { "none observed yet" }}")
            appendLine("• Native Patches: applied=${telemetry.nativePatchesApplied}, failed=${telemetry.nativePatchesFailed}")
            appendLine("• Last Redirect: ${telemetry.lastRedirectUrl.ifEmpty { "-" }}")
            append("• Last Update: $timeFormatted")
        }

        hookLogText.text = if (telemetry.recentLogs.isEmpty()) {
            "(no log lines)"
        } else {
            telemetry.recentLogs.joinToString("\n")
        }
        hookLogScroll.post { hookLogScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun refreshEnvironmentInfo() {
        val installedGame = state.targetPackages.firstOrNull { isPackageInstalled(it) }
        val lspatchInstalled = isPackageInstalled("org.lsposed.lspatch")
        val lsposedInstalled = isPackageInstalled("org.lsposed.manager")

        launchGameBtn.isEnabled = installedGame != null
        launchGameBtn.text = if (installedGame != null) "Launch Game" else "Game Not Installed"

        envSummaryText.text = buildString {
            appendLine("• Game Client: ${installedGame ?: "Not found on device"}")
            append("• Hook Manager: ${when {
                lspatchInstalled -> "LSPatch detected"
                lsposedInstalled -> "LSPosed detected"
                else -> "Use LSPatch / Integrated APK"
            }}")
        }
    }

    private fun probeLocalServer() {
        val baseUrl = state.targetBaseUrl
        val probeUrl = "$baseUrl${state.probePath}"
        serverProbeText.text = "Probing $probeUrl..."
        serverProbeText.setTextColor(TEXT_SECONDARY)

        ioExecutor.execute {
            val result = try {
                val url = URL(probeUrl)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2000
                    readTimeout = 2000
                    requestMethod = "GET"
                }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..499
            } catch (_: Exception) {
                false
            }

            runOnUiThread {
                if (result) {
                    serverProbeText.text = "Local Server ONLINE at $probeUrl"
                    serverProbeText.setTextColor(GREEN_COLOR)
                } else {
                    serverProbeText.text = "Local Server OFFLINE at $probeUrl"
                    serverProbeText.setTextColor(AMBER_COLOR)
                }
            }
        }
    }

    private fun launchInstalledGame() {
        val pkg = state.targetPackages.firstOrNull { isPackageInstalled(it) } ?: run {
            Toast.makeText(this, "No matching game client installed.", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            Toast.makeText(this, "Cannot resolve launch intent for $pkg", Toast.LENGTH_SHORT).show()
            return
        }
        // Grant temporary URI visibility so Android 11+ allows the target app to query/call SwitcherConfigProvider.
        intent.clipData = ClipData.newRawUri("config", SwitcherConfigProvider.CONFIG_URI)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(intent)
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(pkg, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun switchTab(index: Int) {
        activeTab = index
        switcherTabView.visibility = if (index == 0) View.VISIBLE else View.GONE
        statusTabView.visibility = if (index == 1) View.VISIBLE else View.GONE
        patchesTabView.visibility = if (index == 2) View.VISIBLE else View.GONE
        guideTabView.visibility = if (index == 3) View.VISIBLE else View.GONE

        tabButtons.forEachIndexed { i, btn ->
            val selected = i == index
            btn.setTextColor(if (selected) ACCENT_CYAN else TEXT_SECONDARY)
            btn.background = makeRoundedDrawable(
                if (selected) SURFACE_ALT_COLOR else SURFACE_COLOR,
                if (selected) ACCENT_CYAN else Color.TRANSPARENT,
                10
            )
        }

        mainHandler.removeCallbacks(telemetryTicker)
        if (index == 1) {
            refreshHookStatusUi()
            mainHandler.postDelayed(telemetryTicker, 2000L)
        }
    }

    private fun createCard(title: String): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = makeRoundedDrawable(SURFACE_COLOR, BORDER_COLOR, 14)
        }
        val titleView = TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(ACCENT_CYAN)
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        }
        card.addView(
            titleView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )
        return card
    }

    private fun makeFieldLabel(text: String): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(TEXT_SECONDARY)
        }

    private fun makeStyledEditText(hintText: String, singleLine: Boolean): EditText =
        EditText(this).apply {
            hint = hintText
            textSize = 12.5f
            setSingleLine(singleLine)
            setTextColor(TEXT_PRIMARY)
            setHintTextColor(TEXT_SECONDARY)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = makeRoundedDrawable(BG_COLOR, BORDER_COLOR, 10)
        }

    private fun fieldLayoutParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(4)
            bottomMargin = dp(10)
        }

    private fun createTabButton(label: String, index: Int): Button =
        Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            setOnClickListener { switchTab(index) }
        }

    private fun makeActionButton(text: String, bg: Int, fg: Int, stroke: Int = bg): Button =
        Button(this).apply {
            this.text = text
            textSize = 13.5f
            isAllCaps = false
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
            setTextColor(fg)
            background = makeRoundedDrawable(bg, stroke, 12)
        }

    private fun makeSmallButton(text: String): Button =
        Button(this).apply {
            this.text = text
            textSize = 12f
            isAllCaps = false
            setTextColor(TEXT_PRIMARY)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            minimumWidth = 0
            minimumHeight = 0
            background = makeRoundedDrawable(SURFACE_ALT_COLOR, BORDER_COLOR, 8)
        }

    private fun makeRoundedDrawable(fill: Int, stroke: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), stroke)
        }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()
}
