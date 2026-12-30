package com.haider.vpn.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.haider.vpn.R
import com.haider.vpn.core.BrandInfo
import com.haider.vpn.core.ConfigCodec
import com.haider.vpn.core.PayloadPresets
import com.haider.vpn.core.ProfileStore
import com.haider.vpn.core.VpnLogStore
import com.haider.vpn.core.VpnProfile
import com.haider.vpn.core.VpnState
import com.haider.vpn.core.XrayVpnService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var store: ProfileStore
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var timerJob: Job? = null
    private var selectedEditorNet = "xhttp"
    private var pendingExportLocked = false

    private lateinit var tabHome: ScrollView
    private lateinit var tabEditor: ScrollView
    private lateinit var tabLogs: LinearLayout
    private lateinit var navHome: LinearLayout
    private lateinit var navEditor: LinearLayout
    private lateinit var navLogs: LinearLayout
    private lateinit var tvNavHome: TextView
    private lateinit var tvNavEditor: TextView
    private lateinit var tvNavLogs: TextView

    private lateinit var btnConnectRing: FrameLayout
    private lateinit var tvConnectLabel: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvTimer: TextView
    private lateinit var tvDownSpeed: TextView
    private lateinit var tvDownTotal: TextView
    private lateinit var tvUpSpeed: TextView
    private lateinit var tvUpTotal: TextView
    private lateinit var tvPing: TextView
    private lateinit var tvProfileName: TextView
    private lateinit var tvProfileMode: TextView
    private lateinit var tvProfileMeta: TextView

    private lateinit var tvLockedNotice: TextView
    private lateinit var etName: EditText
    private lateinit var etServer: EditText
    private lateinit var etPort: EditText
    private lateinit var etUuid: EditText
    private lateinit var chipNetXhttp: TextView
    private lateinit var chipNetWs: TextView
    private lateinit var chipNetPayload: TextView
    private lateinit var chipNetTcp: TextView
    private lateinit var etHost: EditText
    private lateinit var etPath: EditText
    private lateinit var etCustomPayload: EditText
    private lateinit var etCustomHeaders: EditText
    private lateinit var etXhttpMode: EditText
    private lateinit var etXmuxConc: EditText
    private lateinit var etDns1: EditText
    private lateinit var etDns2: EditText
    private lateinit var etMtu: EditText

    private lateinit var scrollLogs: ScrollView
    private lateinit var tvLogConsole: TextView

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            launchVpnService()
        } else {
            toast("يرجى الموافقة على إذن الـ VPN للاتصال")
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val importFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) importFromUri(uri)
    }

    private val exportFileLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val active = store.getActive() ?: return@registerForActivityResult
        if (uri != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(ConfigCodec.encodeHvpn(active, pendingExportLocked).toByteArray(Charsets.UTF_8))
                }
                toast("تم حفظ ملف .hvpn بنجاح")
            } catch (_: Exception) {
                toast("تعذر حفظ الملف")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ProfileStore(this)

        bindViews()
        setupListeners()
        requestNotifIfNeeded()
        observeVpnState()
        observeLogs()
        refreshProfileCard()
        loadActiveIntoEditor()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun bindViews() {
        tabHome = findViewById(R.id.tabHome)
        tabEditor = findViewById(R.id.tabEditor)
        tabLogs = findViewById(R.id.tabLogs)
        navHome = findViewById(R.id.navHome)
        navEditor = findViewById(R.id.navEditor)
        navLogs = findViewById(R.id.navLogs)
        tvNavHome = findViewById(R.id.tvNavHome)
        tvNavEditor = findViewById(R.id.tvNavEditor)
        tvNavLogs = findViewById(R.id.tvNavLogs)

        btnConnectRing = findViewById(R.id.btnConnectRing)
        tvConnectLabel = findViewById(R.id.tvConnectLabel)
        tvStatus = findViewById(R.id.tvStatus)
        tvTimer = findViewById(R.id.tvTimer)
        tvDownSpeed = findViewById(R.id.tvDownSpeed)
        tvDownTotal = findViewById(R.id.tvDownTotal)
        tvUpSpeed = findViewById(R.id.tvUpSpeed)
        tvUpTotal = findViewById(R.id.tvUpTotal)
        tvPing = findViewById(R.id.tvPing)
        tvProfileName = findViewById(R.id.tvProfileName)
        tvProfileMode = findViewById(R.id.tvProfileMode)
        tvProfileMeta = findViewById(R.id.tvProfileMeta)

        tvLockedNotice = findViewById(R.id.tvLockedNotice)
        etName = findViewById(R.id.etName)
        etServer = findViewById(R.id.etServer)
        etPort = findViewById(R.id.etPort)
        etUuid = findViewById(R.id.etUuid)
        chipNetXhttp = findViewById(R.id.chipNetXhttp)
        chipNetWs = findViewById(R.id.chipNetWs)
        chipNetPayload = findViewById(R.id.chipNetPayload)
        chipNetTcp = findViewById(R.id.chipNetTcp)
        etHost = findViewById(R.id.etHost)
        etPath = findViewById(R.id.etPath)
        etCustomPayload = findViewById(R.id.etCustomPayload)
        etCustomHeaders = findViewById(R.id.etCustomHeaders)
        etXhttpMode = findViewById(R.id.etXhttpMode)
        etXmuxConc = findViewById(R.id.etXmuxConc)
        etDns1 = findViewById(R.id.etDns1)
        etDns2 = findViewById(R.id.etDns2)
        etMtu = findViewById(R.id.etMtu)

        scrollLogs = findViewById(R.id.scrollLogs)
        tvLogConsole = findViewById(R.id.tvLogConsole)
    }

    private fun setupListeners() {
        navHome.setOnClickListener { switchTab(0) }
        navEditor.setOnClickListener {
            loadActiveIntoEditor()
            switchTab(1)
        }
        navLogs.setOnClickListener { switchTab(2) }

        btnConnectRing.setOnClickListener {
            val st = XrayVpnService.runtime.value.state
            if (st == VpnState.CONNECTED || st == VpnState.CONNECTING) {
                stopVpnService()
            } else {
                if (store.getActive() == null) {
                    toast("استورد ملف .hvpn أو أنشئ ملفاً يدوياً أولاً")
                    switchTab(1)
                    return@setOnClickListener
                }
                prepareAndStartVpn()
            }
        }

        findViewById<TextView>(R.id.btnImportFile).setOnClickListener {
            importFileLauncher.launch(arrayOf("*/*"))
        }
        findViewById<TextView>(R.id.btnPasteLink).setOnClickListener {
            importFromClipboard()
        }
        findViewById<TextView>(R.id.btnExportFile).setOnClickListener {
            showExportDialog()
        }
        findViewById<TextView>(R.id.btnNewManual).setOnClickListener {
            clearEditorForNewProfile()
            switchTab(1)
            toast("أدخل بيانات السيرفر والبايلود ثم اضغط حفظ")
        }

        findViewById<LinearLayout>(R.id.cardProfile).setOnClickListener {
            showProfilesDialog()
        }
        findViewById<TextView>(R.id.btnSwitchProfiles).setOnClickListener {
            showProfilesDialog()
        }
        findViewById<TextView>(R.id.btnQuickEdit).setOnClickListener {
            loadActiveIntoEditor()
            switchTab(1)
        }

        findViewById<LinearLayout>(R.id.boxPing).setOnClickListener {
            if (XrayVpnService.runtime.value.state == VpnState.CONNECTED) {
                tvPing.text = "..."
                startService(Intent(this, XrayVpnService::class.java).apply {
                    action = XrayVpnService.ACTION_PING
                })
            } else {
                toast("اتصل أولاً لفحص البنق")
            }
        }

        findViewById<LinearLayout>(R.id.btnChannelTop).setOnClickListener { openTelegramChannel() }
        findViewById<LinearLayout>(R.id.btnFooterBrand).setOnClickListener { openTelegramChannel() }

        chipNetXhttp.setOnClickListener { setEditorNetwork("xhttp") }
        chipNetWs.setOnClickListener { setEditorNetwork("ws") }
        chipNetPayload.setOnClickListener { setEditorNetwork("tcp_payload") }
        chipNetTcp.setOnClickListener { setEditorNetwork("tcp") }

        findViewById<TextView>(R.id.btnPayloadPresets).setOnClickListener { showPayloadPresetsDialog() }
        findViewById<TextView>(R.id.tokCrlf).setOnClickListener { insertPayloadToken("[crlf]") }
        findViewById<TextView>(R.id.tokHost).setOnClickListener { insertPayloadToken("[host]") }
        findViewById<TextView>(R.id.tokSplit).setOnClickListener { insertPayloadToken("[split]") }
        findViewById<TextView>(R.id.tokHostPort).setOnClickListener { insertPayloadToken("[host_port]") }
        findViewById<TextView>(R.id.tokUa).setOnClickListener { insertPayloadToken("[ua]") }

        findViewById<TextView>(R.id.btnSaveProfile).setOnClickListener { saveEditorProfile(asNew = false) }
        findViewById<TextView>(R.id.btnSaveAsNew).setOnClickListener { saveEditorProfile(asNew = true) }

        findViewById<TextView>(R.id.btnCopyLogs).setOnClickListener {
            val txt = VpnLogStore.dumpText()
            if (txt.isBlank()) {
                toast("السجل فارغ")
            } else {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("HaiderVPN_Logs", txt))
                toast("تم نسخ السجل")
            }
        }
        findViewById<TextView>(R.id.btnClearLogs).setOnClickListener {
            VpnLogStore.clear()
            toast("تم مسح السجل")
        }
    }

    private fun switchTab(idx: Int) {
        tabHome.visibility = if (idx == 0) View.VISIBLE else View.GONE
        tabEditor.visibility = if (idx == 1) View.VISIBLE else View.GONE
        tabLogs.visibility = if (idx == 2) View.VISIBLE else View.GONE

        val activeBg = R.drawable.bg_pill_gold
        val gold = ContextCompat.getColor(this, R.color.accent_gold)
        val dim = ContextCompat.getColor(this, R.color.text_secondary)

        navHome.setBackgroundResource(if (idx == 0) activeBg else 0)
        navEditor.setBackgroundResource(if (idx == 1) activeBg else 0)
        navLogs.setBackgroundResource(if (idx == 2) activeBg else 0)

        tvNavHome.setTextColor(if (idx == 0) gold else dim)
        tvNavEditor.setTextColor(if (idx == 1) gold else dim)
        tvNavLogs.setTextColor(if (idx == 2) gold else dim)
    }

    private fun setEditorNetwork(net: String) {
        selectedEditorNet = net
        val chips = listOf(
            "xhttp" to chipNetXhttp,
            "ws" to chipNetWs,
            "tcp_payload" to chipNetPayload,
            "tcp" to chipNetTcp
        )
        val gold = ContextCompat.getColor(this, R.color.accent_gold)
        val dim = ContextCompat.getColor(this, R.color.text_secondary)
        chips.forEach { (key, tv) ->
            val on = key == net
            tv.setBackgroundResource(if (on) R.drawable.bg_pill_gold else R.drawable.bg_pill)
            tv.setTextColor(if (on) gold else dim)
        }
    }

    private fun insertPayloadToken(token: String) {
        val start = etCustomPayload.selectionStart.coerceAtLeast(0)
        val end = etCustomPayload.selectionEnd.coerceAtLeast(0)
        etCustomPayload.text.replace(minOf(start, end), maxOf(start, end), token)
    }

    private fun showPayloadPresetsDialog() {
        val names = PayloadPresets.list.map { it.title }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("قوالب بايلود جاهزة")
            .setItems(names) { _, which ->
                val chosen = PayloadPresets.list[which]
                etCustomPayload.setText(chosen.payload)
                setEditorNetwork("tcp_payload")
                toast("تم تطبيق: ${chosen.title}")
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun loadActiveIntoEditor() {
        val p = store.getActive()
        if (p == null) {
            clearEditorForNewProfile()
            return
        }
        val locked = p.locked
        tvLockedNotice.visibility = if (locked) View.VISIBLE else View.GONE
        val editable = !locked

        etName.setText(p.name)
        etServer.setText(if (locked) "••••••••" else p.server)
        etPort.setText(if (locked) "••" else p.port.toString())
        etUuid.setText(if (locked) "••••••••-••••-••••-••••-••••••••••••" else p.uuid)
        etHost.setText(if (locked) "••••••••" else p.host)
        etPath.setText(if (locked) "/••••" else p.path)
        etCustomPayload.setText(if (locked) "[مقفول لحماية البايلود]" else p.customPayload)
        etCustomHeaders.setText(if (locked) "" else p.customHeaders)
        etXhttpMode.setText(p.mode)
        etXmuxConc.setText(p.maxConcurrency)
        etDns1.setText(p.dns1)
        etDns2.setText(p.dns2)
        etMtu.setText(p.mtu.toString())
        setEditorNetwork(p.network)

        listOf(
            etServer, etPort, etUuid, etHost, etPath,
            etCustomPayload, etCustomHeaders, etXhttpMode, etXmuxConc
        ).forEach { it.isEnabled = editable }
    }

    private fun clearEditorForNewProfile() {
        tvLockedNotice.visibility = View.GONE
        listOf(
            etServer, etPort, etUuid, etHost, etPath,
            etCustomPayload, etCustomHeaders, etXhttpMode, etXmuxConc
        ).forEach { it.isEnabled = true }

        etName.setText("ملف جديد")
        etServer.setText("109.107.38.250")
        etPort.setText("80")
        etUuid.setText("")
        etHost.setText("en.wikipedia.org")
        etPath.setText("/magichttp")
        etCustomPayload.setText(PayloadPresets.list.first().payload)
        etCustomHeaders.setText("")
        etXhttpMode.setText("packet-up")
        etXmuxConc.setText("1-2")
        etDns1.setText("1.1.1.1")
        etDns2.setText("8.8.8.8")
        etMtu.setText("1280")
        setEditorNetwork("xhttp")
    }

    private fun saveEditorProfile(asNew: Boolean) {
        val active = store.getActive()
        if (!asNew && active?.locked == true) {
            toast("الملف مقفول — اضغط (+ جديد) لإنشاء ملف يدوي")
            return
        }

        val server = etServer.text.toString().trim()
        val uuid = etUuid.text.toString().trim()
        if (server.isEmpty() || server.contains("•")) {
            toast("يرجى كتابة عنوان السيرفر (IP أو دومين)")
            return
        }
        if (uuid.isEmpty() || uuid.contains("•")) {
            toast("يرجى كتابة معرّف UUID الصحيح")
            return
        }

        val port = etPort.text.toString().trim().toIntOrNull()?.coerceIn(1, 65535) ?: 80
        val rawPath = etPath.text.toString().trim().ifBlank { "/magichttp" }
        val normPath = if (rawPath.startsWith("/")) rawPath else "/$rawPath"
        val mtu = etMtu.text.toString().trim().toIntOrNull()?.coerceIn(1000, 1500) ?: 1280

        val built = VpnProfile(
            id = if (asNew || active == null) UUID.randomUUID().toString() else active.id,
            name = etName.text.toString().trim().ifBlank { "Haider_$server" },
            server = server,
            port = port,
            uuid = uuid,
            network = selectedEditorNet,
            host = etHost.text.toString().trim().ifBlank { "en.wikipedia.org" },
            path = normPath,
            mode = etXhttpMode.text.toString().trim().ifBlank { "packet-up" },
            payloadEnabled = selectedEditorNet == "tcp_payload",
            customPayload = etCustomPayload.text.toString().trim().ifBlank { PayloadPresets.list.first().payload },
            customHeaders = etCustomHeaders.text.toString().trim(),
            maxConcurrency = etXmuxConc.text.toString().trim().ifBlank { "1-2" },
            cMaxReuseTimes = active?.cMaxReuseTimes ?: "16-32",
            hMaxRequestTimes = active?.hMaxRequestTimes ?: "32-64",
            hMaxReusableSecs = active?.hMaxReusableSecs ?: "30-60",
            hKeepAlivePeriod = active?.hKeepAlivePeriod ?: 15,
            dns1 = etDns1.text.toString().trim().ifBlank { "1.1.1.1" },
            dns2 = etDns2.text.toString().trim().ifBlank { "8.8.8.8" },
            mtu = mtu,
            locked = false,
            author = BrandInfo.AUTHOR,
            channel = BrandInfo.CHANNEL_URL,
            expiresAt = if (asNew) "" else (active?.expiresAt ?: ""),
            note = if (asNew) "إعداد يدوي" else (active?.note ?: "")
        )

        val saved = if (asNew) store.insertNewAndSelect(built) else store.saveAndSelect(built)
        refreshProfileCard()
        switchTab(0)
        toast("تم حفظ الإعدادات: ${saved.name}")

        if (XrayVpnService.runtime.value.state == VpnState.CONNECTED) {
            launchVpnService()
        }
    }

    private fun requestNotifIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun prepareAndStartVpn() {
        val intent = VpnService.prepare(this)
        if (intent != null) {
            vpnPermissionLauncher.launch(intent)
        } else {
            launchVpnService()
        }
    }

    private fun launchVpnService() {
        val svcIntent = Intent(this, XrayVpnService::class.java).apply {
            action = XrayVpnService.ACTION_START
        }
        ContextCompat.startForegroundService(this, svcIntent)
    }

    private fun stopVpnService() {
        val svcIntent = Intent(this, XrayVpnService::class.java).apply {
            action = XrayVpnService.ACTION_STOP
        }
        startService(svcIntent)
    }

    private fun observeVpnState() {
        uiScope.launch {
            XrayVpnService.runtime.collectLatest { snap ->
                when (snap.state) {
                    VpnState.DISCONNECTED -> {
                        btnConnectRing.setBackgroundResource(R.drawable.bg_btn_connect)
                        tvConnectLabel.text = "اتصال"
                        tvStatus.text = getString(R.string.status_disconnected)
                        tvStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                        tvTimer.text = "00:00:00"
                        tvDownSpeed.text = "0 KB/s"
                        tvUpSpeed.text = "0 KB/s"
                        tvDownTotal.text = "0 B"
                        tvUpTotal.text = "0 B"
                        tvPing.text = "-- ms"
                        timerJob?.cancel()
                        if (snap.errorMsg.isNotBlank()) {
                            toast(snap.errorMsg)
                        }
                    }
                    VpnState.CONNECTING -> {
                        btnConnectRing.setBackgroundResource(R.drawable.bg_btn_connecting)
                        tvConnectLabel.text = "انتظار"
                        tvStatus.text = getString(R.string.status_connecting)
                        tvStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.accent_amber))
                    }
                    VpnState.CONNECTED -> {
                        btnConnectRing.setBackgroundResource(R.drawable.bg_btn_connected)
                        tvConnectLabel.text = "إيقاف"
                        tvStatus.text = getString(R.string.status_connected)
                        tvStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.accent_green))
                        tvDownSpeed.text = "${fmtBytes(snap.rxSpeedBps)}/s"
                        tvUpSpeed.text = "${fmtBytes(snap.txSpeedBps)}/s"
                        tvDownTotal.text = fmtBytes(snap.rxBytes)
                        tvUpTotal.text = fmtBytes(snap.txBytes)
                        tvPing.text = if (snap.pingMs > 0) "${snap.pingMs} ms" else "-- ms"
                        startTimer(snap.connectedSinceMs)
                    }
                }
            }
        }
    }

    private fun observeLogs() {
        uiScope.launch {
            VpnLogStore.logs.collectLatest { lines ->
                tvLogConsole.text = if (lines.isEmpty()) {
                    "بانتظار بدء الاتصال..."
                } else {
                    lines.joinToString("\n")
                }
                scrollLogs.post { scrollLogs.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    private fun startTimer(sinceMs: Long) {
        if (sinceMs <= 0L) return
        if (timerJob?.isActive == true) return
        timerJob = uiScope.launch {
            while (isActive) {
                val sec = ((System.currentTimeMillis() - sinceMs) / 1000L).coerceAtLeast(0L)
                val h = sec / 3600
                val m = (sec % 3600) / 60
                val s = sec % 60
                tvTimer.text = String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
                delay(1000)
            }
        }
    }

    private fun refreshProfileCard() {
        val active = store.getActive()
        if (active == null) {
            tvProfileName.text = getString(R.string.no_profile)
            tvProfileMode.text = "فارغ"
            tvProfileMeta.text = "استورد ملف .hvpn أو الصق رابط أو أضف يدوياً"
        } else {
            tvProfileName.text = active.name
            tvProfileMode.text = when (active.network) {
                "xhttp" -> "XHTTP متعدد المسارات"
                "ws" -> "WebSocket"
                "tcp_payload" -> "TCP + بايلود"
                else -> "TCP"
            }
            val exp = if (active.expiresAt.isNotBlank()) "الصلاحية: ${active.expiresAt.take(10)}" else "مفتوح المدة"
            val hostLabel = if (active.locked) "مقفول" else active.host
            val notePart = if (active.note.isNotBlank()) " • ${active.note}" else ""
            tvProfileMeta.text = "$exp • $hostLabel$notePart"
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return
                if (data.scheme.equals("vless", true) || data.scheme.equals("hvpn", true)) {
                    importFromText(data.toString())
                } else {
                    importFromUri(data)
                }
            }
            Intent.ACTION_SEND -> {
                val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (streamUri != null) {
                    importFromUri(streamUri)
                } else {
                    val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                    if (!sharedText.isNullOrBlank()) importFromText(sharedText)
                }
            }
        }
    }

    private fun importFromUri(uri: Uri) {
        try {
            val content = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            } ?: ""
            importFromText(content)
        } catch (_: Exception) {
            toast("تعذر قراءة الملف")
        }
    }

    private fun importFromClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val txt = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        if (txt.isBlank()) {
            toast("الحافظة فارغة")
            return
        }
        importFromText(txt)
    }

    private fun importFromText(raw: String) {
        val parsed = ConfigCodec.parseInput(raw)
        if (parsed == null) {
            toast("صيغة الملف أو الكود غير مدعومة")
            return
        }
        val saved = store.saveAndSelect(parsed)
        refreshProfileCard()
        loadActiveIntoEditor()
        toast("تم استيراد: ${saved.name}")
    }

    private fun showExportDialog() {
        val active = store.getActive()
        if (active == null) {
            toast("لا يوجد ملف نشط لتصديره")
            return
        }
        val options = arrayOf(
            "مشاركة ملف .hvpn مفتوح للتليجرام",
            "مشاركة ملف .hvpn مقفول للمشتركين",
            "حفظ ملف .hvpn في الجهاز",
            "نسخ كود HVPN1",
            "نسخ رابط vless://"
        )
        AlertDialog.Builder(this)
            .setTitle("تصدير: ${active.name}")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> shareHvpnFile(active, locked = false)
                    1 -> shareHvpnFile(active, locked = true)
                    2 -> {
                        pendingExportLocked = false
                        val safe = active.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "VIP" }
                        exportFileLauncher.launch("HaiderVPN_${safe}.hvpn")
                    }
                    3 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("HaiderVPN", ConfigCodec.encodeHvpn(active)))
                        toast("تم نسخ كود HVPN1")
                    }
                    4 -> {
                        if (active.locked) {
                            toast("الملف مقفول لا يمكن نسخ الرابط الخام")
                        } else {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("VLESS", ConfigCodec.toVlessUri(active)))
                            toast("تم نسخ رابط vless://")
                        }
                    }
                }
            }
            .show()
    }

    private fun shareHvpnFile(profile: VpnProfile, locked: Boolean) {
        try {
            val dir = File(cacheDir, "exports").apply { mkdirs() }
            val safe = profile.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "VIP" }
            val outFile = File(dir, "HaiderVPN_${safe}.hvpn")
            outFile.writeText(ConfigCodec.encodeHvpn(profile, locked), Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", outFile)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, "ملف حيدر في بي ان — ${profile.name}\nقناة ${BrandInfo.AUTHOR}: ${BrandInfo.CHANNEL_URL}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "مشاركة ملف حيدر VPN"))
        } catch (_: Exception) {
            toast("تعذرت المشاركة")
        }
    }

    private fun showProfilesDialog() {
        val list = store.getAll()
        if (list.isEmpty()) {
            toast("ماكو ملفات محفوظة — استورد ملف أو أضف يدوياً")
            return
        }
        val activeId = store.getActive()?.id
        val labels = list.map { p ->
            val mark = if (p.id == activeId) "● " else "○ "
            val lockTag = if (p.locked) " [مقفول]" else ""
            "$mark${p.name} (${p.network.uppercase()})$lockTag"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("الملفات المحفوظة (${list.size})")
            .setItems(labels) { _, idx ->
                val picked = list[idx]
                store.select(picked.id)
                refreshProfileCard()
                loadActiveIntoEditor()
                if (XrayVpnService.runtime.value.state == VpnState.CONNECTED) {
                    launchVpnService()
                }
                toast("تم اختيار: ${picked.name}")
            }
            .setNeutralButton("حذف النشط") { _, _ ->
                if (activeId != null) {
                    if (XrayVpnService.runtime.value.state != VpnState.DISCONNECTED) stopVpnService()
                    store.delete(activeId)
                    refreshProfileCard()
                    loadActiveIntoEditor()
                    toast("تم حذف الملف")
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun openTelegramChannel() {
        val url = BrandInfo.CHANNEL_URL
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            toast(url)
        }
    }

    private fun fmtBytes(bytes: Long): String {
        var v = bytes.coerceAtLeast(0L).toDouble()
        val units = arrayOf("B", "KB", "MB", "GB")
        var idx = 0
        while (v >= 1024.0 && idx < units.lastIndex) {
            v /= 1024.0
            idx++
        }
        return if (idx == 0) "${v.toLong()} B" else String.format(Locale.US, "%.1f %s", v, units[idx])
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }
}
