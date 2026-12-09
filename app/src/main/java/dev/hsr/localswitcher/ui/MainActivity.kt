package dev.hsr.localswitcher.ui

import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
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
import dev.hsr.localswitcher.config.ServerMode
import dev.hsr.localswitcher.config.SwitcherConfigStore
import dev.hsr.localswitcher.config.SwitcherState
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Primary Switcher UI letting non-root users toggle between Official HSR servers and a Local dispatch server,
 * probe local server health, edit optional native patch profiles, and read no-PC LSPatch setup steps.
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

        val HSR_PACKAGES = listOf(
            "com.HoYoverse.hkrpgoversea",
            "com.miHoYo.hkrpg",
            "com.HoYoverse.hkrpgoversea.beta",
            "com.miHoYo.hkrpg.beta"
        )
    }

    private val ioExecutor = Executors.newSingleThreadExecutor()

    private lateinit var state: SwitcherState
    private var activeTab = 0

    // Header
    private lateinit var modeBadge: TextView

    // Tab views & nav
    private lateinit var switcherTabView: View
    private lateinit var patchesTabView: View
    private lateinit var guideTabView: View
    private lateinit var tabButtons: Array<Button>

    // Switcher tab controls
    private lateinit var officialBtn: Button
    private lateinit var localBtn: Button
    private lateinit var activeRouteText: TextView
    private lateinit var targetUrlInput: EditText
    private lateinit var hookJavaCheck: CheckBox
    private lateinit var sslUnpinCheck: CheckBox
    private lateinit var hookWebViewCheck: CheckBox
    private lateinit var serverProbeText: TextView
    private lateinit var envSummaryText: TextView
    private lateinit var launchGameBtn: Button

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
        probeLocalServer()
    }

    override fun onDestroy() {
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
            text = "Official <-> Local Switcher · LSPatch Module"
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
        patchesTabView = buildPatchesTab()
        guideTabView = buildGuideTab()

        contentHost.addView(switcherTabView)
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
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        tabButtons = arrayOf(
            createTabButton("Switcher", 0),
            createTabButton("Native Patch", 1),
            createTabButton("No-PC Guide", 2)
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

        // Target URL & Hook Options Card
        val cfgCard = createCard("Redirection & SSL Settings")
        val urlLabel = TextView(this).apply {
            text = "Local Dispatch Base URL"
            textSize = 12f
            setTextColor(TEXT_SECONDARY)
        }
        cfgCard.addView(urlLabel)

        targetUrlInput = EditText(this).apply {
            hint = SwitcherState.DEFAULT_LOCAL_URL
            textSize = 13f
            setSingleLine(true)
            setTextColor(TEXT_PRIMARY)
            setHintTextColor(TEXT_SECONDARY)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = makeRoundedDrawable(BG_COLOR, BORDER_COLOR, 10)
        }
        cfgCard.addView(
            targetUrlInput,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(10)
            }
        )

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

        val saveBtn = makeActionButton("Save Redirect Config", SURFACE_ALT_COLOR, TEXT_PRIMARY, BORDER_COLOR).apply {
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
            text = "Checking http://127.0.0.1:21000/query_dispatch..."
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
                "   • ใช้แอปจัดการไฟล์ที่รองรับ Shizuku ย้าย/คัดลอก Android/data/com.HoYoverse.hkrpgoversea ออกมาเก็บไว้ข้างนอกก่อน\n\n" +
                "3. ฝังโมดูล Switcher ด้วย LSPatch (ทำครั้งเดียว):\n" +
                "   • เปิดแอป LSPatch บนมือถือ เลือกไฟล์ APK เกมที่รวมไว้แล้ว\n" +
                "   • เลือกโหมด Integrated (ฝังตัวโมดูล Switcher APK นี้เข้าไป) หรือ Local (เชื่อมผ่าน LSPatch Manager)\n" +
                "   • ถอนการติดตั้งเกมเดิม ติดตั้ง APK ที่ Patch แล้ว และย้ายโฟลเดอร์ Android/data กลับเข้าที่เดิม\n\n" +
                "4. สลับเซิร์ฟ Official <-> Local 21000:\n" +
                "   • เล่นเซิร์ฟจริง: กดปุ่ม Official แล้วเปิดเกมตามปกติ\n" +
                "   • เล่นเซิร์ฟ Local: เปิดแอปเซิร์ฟเวอร์ปลายทางบนพอร์ต 21000 -> กดปุ่ม Local :21000 ในแอปนี้แล้วเปิดเกม"
            textSize = 12.5f
            setTextColor(TEXT_PRIMARY)
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        guideCard.addView(guideBody)
        body.addView(guideCard)

        val bridgeCard = createCard("ContentProvider Config URI")
        val bridgeText = TextView(this).apply {
            text = "content://dev.hsr.localswitcher.provider/config\n" +
                "ตัวโมดูลในโปรเซสเกมจะอ่านโหมดล่าสุดจาก URI นี้อัตโนมัติทุกครั้งที่เปิดเกม"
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
                hookJavaNetwork = hookJavaCheck.isChecked,
                sslUnpinning = sslUnpinCheck.isChecked,
                hookWebView = hookWebViewCheck.isChecked
            )
        )
        bindStateToUi()
        val label = if (mode == ServerMode.LOCAL) "Switched to Local (${state.targetBaseUrl})" else "Switched to Official"
        Toast.makeText(this, "$label · Restart game if open.", Toast.LENGTH_SHORT).show()
    }

    private fun saveSwitcherInputs() {
        state = SwitcherConfigStore.save(
            this,
            state.copy(
                targetBaseUrl = targetUrlInput.text?.toString() ?: SwitcherState.DEFAULT_LOCAL_URL,
                hookJavaNetwork = hookJavaCheck.isChecked,
                sslUnpinning = sslUnpinCheck.isChecked,
                hookWebView = hookWebViewCheck.isChecked
            )
        )
        bindStateToUi()
        probeLocalServer()
        Toast.makeText(this, "Saved Switcher config.", Toast.LENGTH_SHORT).show()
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
        modeBadge.text = if (isLocal) "LOCAL :21000" else "OFFICIAL"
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
            activeRouteText.text = "Active Mode: LOCAL\nTraffic matching game dispatch/SDK domains redirects to ${state.targetBaseUrl}."
            activeRouteText.setTextColor(GREEN_COLOR)
        } else {
            officialBtn.background = makeRoundedDrawable(AMBER_COLOR, AMBER_COLOR, 12)
            officialBtn.setTextColor(Color.parseColor("#081018"))
            localBtn.background = makeRoundedDrawable(SURFACE_ALT_COLOR, BORDER_COLOR, 12)
            localBtn.setTextColor(TEXT_PRIMARY)
            activeRouteText.text = "Active Mode: OFFICIAL\nHooks stay idle (passthrough) so the game connects directly to official servers."
            activeRouteText.setTextColor(TEXT_SECONDARY)
        }

        if (!targetUrlInput.hasFocus()) {
            targetUrlInput.setText(state.targetBaseUrl)
        }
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

    private fun refreshEnvironmentInfo() {
        val hsrPkg = HSR_PACKAGES.firstOrNull { isPackageInstalled(it) }
        val lspatchInstalled = isPackageInstalled("org.lsposed.lspatch")
        val lsposedInstalled = isPackageInstalled("org.lsposed.manager")

        launchGameBtn.isEnabled = hsrPkg != null
        launchGameBtn.text = if (hsrPkg != null) "Launch Game" else "Game Not Installed"

        envSummaryText.text = buildString {
            appendLine("• Game Client: ${hsrPkg ?: "Not found on device"}")
            append("• Hook Manager: ${when {
                lspatchInstalled -> "LSPatch detected"
                lsposedInstalled -> "LSPosed detected"
                else -> "Use LSPatch / Integrated APK"
            }}")
        }
    }

    private fun probeLocalServer() {
        val baseUrl = state.targetBaseUrl
        serverProbeText.text = "Probing $baseUrl/query_dispatch..."
        serverProbeText.setTextColor(TEXT_SECONDARY)

        ioExecutor.execute {
            val result = try {
                val url = URL("$baseUrl/query_dispatch")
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
                    serverProbeText.text = "Local Server ONLINE at $baseUrl"
                    serverProbeText.setTextColor(GREEN_COLOR)
                } else {
                    serverProbeText.text = "Local Server OFFLINE at $baseUrl"
                    serverProbeText.setTextColor(AMBER_COLOR)
                }
            }
        }
    }

    private fun launchInstalledGame() {
        val pkg = HSR_PACKAGES.firstOrNull { isPackageInstalled(it) } ?: run {
            Toast.makeText(this, "No Honkai: Star Rail client installed.", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            Toast.makeText(this, "Cannot resolve launch intent for $pkg", Toast.LENGTH_SHORT).show()
            return
        }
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
        patchesTabView.visibility = if (index == 1) View.VISIBLE else View.GONE
        guideTabView.visibility = if (index == 2) View.VISIBLE else View.GONE

        tabButtons.forEachIndexed { i, btn ->
            val selected = i == index
            btn.setTextColor(if (selected) ACCENT_CYAN else TEXT_SECONDARY)
            btn.background = makeRoundedDrawable(
                if (selected) SURFACE_ALT_COLOR else SURFACE_COLOR,
                if (selected) ACCENT_CYAN else Color.TRANSPARENT,
                10
            )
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

    private fun createTabButton(label: String, index: Int): Button =
        Button(this).apply {
            text = label
            textSize = 13f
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

    private fun makeRoundedDrawable(fill: Int, stroke: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), stroke)
        }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()
}
