package com.zt.volte5g

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.text.format.DateUtils
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import android.content.ClipData
import android.widget.TextView
import android.content.ClipboardManager
import androidx.core.view.ViewCompat
import com.google.android.material.chip.Chip
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.zt.volte5g.databinding.ActivityMainBinding
import com.zt.volte5g.databinding.RowChoiceBinding
import com.zt.volte5g.databinding.RowSwitchBinding
import rikka.shizuku.Shizuku

/**
 * 主界面（v1.3）。
 *
 * 设计目标：像系统设置一样“一眼看清状态、一步完成操作”。
 *  - 状态胶囊 + 上次应用的真实回执（写入成功/失败、是否持久化、清理是否正常）
 *  - 设备卡片展示系统构建号与兼容判定，可直接确认是否已适配当前 OTA
 *  - 主操作固定在底部，长列表滚动时也始终可达
 *  - 高级功能折叠，减少首屏噪音
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences
    private lateinit var profile: DeviceProfile

    private lateinit var rowVolte: MaterialSwitch
    private lateinit var rowVonr: MaterialSwitch
    private lateinit var row5g: MaterialSwitch
    private lateinit var rowVowifi: MaterialSwitch
    private lateinit var rowVt: MaterialSwitch
    private lateinit var rowCrossSim: MaterialSwitch
    private lateinit var rowUt: MaterialSwitch

    private val handler = Handler(Looper.getMainLooper())
    private var applyStartedAt = 0L
    private var applying = false
    /** 渲染开关时屏蔽监听器，避免把值回写到别的 SIM 的配置 */
    private var rendering = false
    /** 最近一次读到的 IMS 状态，供诊断信息复用（避免重复查询） */
    private var lastImsStatus: List<ImsStatus> = emptyList()

    private lateinit var update: UpdateController
    private var pendingRelease: Updater.Release? = null
    private var checkingOnResume = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { updateShizukuStatus() }
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread { updateShizukuStatus() }
    }
    private val permResultListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        runOnUiThread { updateShizukuStatus() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = getSharedPreferences(Prefs.NAME, MODE_PRIVATE)
        profile = DeviceSupport.detect(this)

        applySystemBarInsets()
        bindRows()
        requestReadPhoneStateIfNeeded()
        bindDeviceCard()
        bindAdvancedSection()
        bindUpdateCard(savedInstanceState)
        loadSwitches()
        bindListeners()
        updateSimRows()

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permResultListener)

        updateShizukuStatus()
        updateStatusInfo()
        bindImsPanel()
        bindDiagnosticsRow()
        refreshImsStatus()
    }

    /** 透明系统栏下必须自行避让，否则顶栏会被状态栏压住、底部按钮会贴到手势条 */
    private fun applySystemBarInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        updateShizukuStatus()
        updateStatusInfo()
        updateSimRows()
        // 若应用流程仍在等待回执，继续轮询
        if (applying) pollApplyResult()
        // 从“安装未知应用”授权页返回时，自动继续安装
        update.installIfPermitted()
        maybeShowRecovery()
        // 从系统设置开关飞行模式回来时，IMS 状态通常已经变了，顺手刷新一次
        refreshImsStatus()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        update.shutdown()
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permResultListener)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_READ_PHONE_STATE) {
            updateStatusInfo()
            updateSimRows()
        }
    }

    // ---------------------------------------------------------------------
    // 绑定
    // ---------------------------------------------------------------------

    private fun bindRows() {
        val b = binding
        rowVolte = b.rowVolte.sw
        rowVonr = b.rowVonr.sw
        row5g = b.row5g.sw
        rowVowifi = b.rowVowifi.sw
        rowVt = b.rowVt.sw
        rowCrossSim = b.rowCrossSim.sw
        rowUt = b.rowUt.sw

        bindSwitchRow(b.rowVolte, R.string.volte, R.string.volte_desc)
        bindSwitchRow(b.rowVonr, R.string.vonr, R.string.vonr_desc)
        bindSwitchRow(b.row5g, R.string.nr_5g, R.string.nr_5g_desc)
        bindSwitchRow(b.rowVowifi, R.string.vowifi, R.string.vowifi_desc)
        bindSwitchRow(b.rowVt, R.string.vt, R.string.vt_desc)
        bindSwitchRow(b.rowCrossSim, R.string.cross_sim, R.string.cross_sim_desc)
        bindSwitchRow(b.rowUt, R.string.ut, R.string.ut_desc)

        // 整行可点击（点击文字也能切换），与系统设置一致
        bindSwitchRowClick(b.rowVolte)
        bindSwitchRowClick(b.rowVonr)
        bindSwitchRowClick(b.row5g)
        bindSwitchRowClick(b.rowVowifi)
        bindSwitchRowClick(b.rowVt)
        bindSwitchRowClick(b.rowCrossSim)
        bindSwitchRowClick(b.rowUt)

        bindChoiceRow(b.rowNrMode, R.string.nr_mode_label, null)
        bindChoiceRow(b.rowSim, R.string.btn_select_sim, null)
    }

    private fun bindSwitchRow(row: RowSwitchBinding, titleRes: Int, descRes: Int) {
        row.tvTitle.setText(titleRes)
        row.tvDesc.setText(descRes)
    }

    private fun bindSwitchRowClick(row: RowSwitchBinding) {
        row.root.setOnClickListener {
            if (row.sw.isEnabled) row.sw.isChecked = !row.sw.isChecked
        }
    }

    private fun bindChoiceRow(row: RowChoiceBinding, titleRes: Int, descRes: Int?) {
        row.tvTitle.setText(titleRes)
        if (descRes != null) row.tvDesc.setText(descRes) else row.tvDesc.isVisible = false
    }

    private fun bindAdvancedSection() {
        binding.headerAdvanced.setOnClickListener { toggleAdvanced() }
        val expanded = prefs.getBoolean(Prefs.UI_ADVANCED_OPEN, false)
        binding.groupAdvanced.isVisible = expanded
        binding.icAdvanced.rotation = if (expanded) 180f else 0f
    }

    private fun toggleAdvanced() {
        val open = !binding.groupAdvanced.isVisible
        binding.groupAdvanced.isVisible = open
        binding.icAdvanced.animate().rotation(if (open) 180f else 0f).setDuration(160).start()
        prefs.edit().putBoolean(Prefs.UI_ADVANCED_OPEN, open).apply()
    }

    // ---------------------------------------------------------------------
    // 应用内更新
    // ---------------------------------------------------------------------

    private fun bindUpdateCard(savedInstanceState: Bundle?) {
        update = UpdateController(this, object : UpdateController.Listener {
            override fun onUpdateState(state: UpdateController.State) = renderUpdateState(state)
        })

        binding.tvUpdateVersion.text =
            getString(R.string.update_current_fmt, BuildConfig.VERSION_NAME)

        binding.btnCheckUpdate.setOnClickListener { update.check() }
        // 只在这里装一次监听器，所有状态只改 tag/文案。
        // 旧实现在 Downloading/Downloaded/Failed 里替换监听器，
        // 回到 Available 时只清 tag 却没有恢复监听器，按钮会继续执行上一次的动作。
        binding.btnUpdateAction.setOnClickListener {
            when (binding.btnUpdateAction.tag) {
                TAG_ACTION_INSTALL -> update.install()
                TAG_ACTION_CANCEL -> update.cancelDownload()
                TAG_ACTION_DOWNLOAD -> update.download()
                else -> pendingRelease?.let { showUpdateDialog(it) } ?: update.check()
            }
        }
        // 首次进入静默检查：有更新才提示，不打扰
        if (savedInstanceState == null) {
            checkingOnResume = true
            update.check(silent = true)
        }
    }

    private fun showUpdateDialog(release: Updater.Release) {
        pendingRelease = release
        val sizeText = if (release.size > 0) {
            " · " + getString(R.string.update_size_fmt, readableSize(release.size))
        } else ""
        val notes = MarkdownLite.toPlain(release.notes, maxLines = 26)
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.update_dialog_title, release.tag))
            .setMessage(
                if (notes.isBlank()) getString(R.string.update_available_fmt, release.tag)
                else notes + "\n\n" + release.title + sizeText
            )
            .setPositiveButton(R.string.update_dialog_download) { _, _ -> update.download() }
            .setNeutralButton(R.string.update_dialog_open_release) { _, _ ->
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASE_PAGE)))
                }
            }
            .setNegativeButton(R.string.update_dialog_later, null)
            .show()
    }

    private fun renderUpdateState(state: UpdateController.State) {
        val b = binding
        when (state) {
            is UpdateController.State.Idle -> {
                b.tvUpdateStatus.setText(R.string.update_idle)
                b.progressDownload.isVisible = false
                b.btnCheckUpdate.isEnabled = true
                b.btnCheckUpdate.setText(R.string.btn_check_update)
                b.btnUpdateAction.isVisible = false
                b.tvUpdateNotes.isVisible = false
            }

            is UpdateController.State.Checking -> {
                b.tvUpdateStatus.setText(R.string.update_checking)
                b.progressDownload.isVisible = false
                b.btnCheckUpdate.isEnabled = false
                b.btnUpdateAction.isVisible = false
                b.tvUpdateNotes.isVisible = false
            }

            is UpdateController.State.UpToDate -> {
                b.tvUpdateStatus.text = getString(R.string.update_up_to_date, state.version)
                b.progressDownload.isVisible = false
                b.btnCheckUpdate.isEnabled = true
                b.btnCheckUpdate.setText(R.string.btn_check_update)
                b.btnUpdateAction.isVisible = false
                b.tvUpdateNotes.isVisible = false
            }

            is UpdateController.State.Available -> {
                pendingRelease = state.release
                b.tvUpdateStatus.text = getString(R.string.update_available_fmt, state.release.tag)
                b.progressDownload.isVisible = false
                b.btnCheckUpdate.isEnabled = true
                b.btnUpdateAction.isVisible = true
                b.btnUpdateAction.tag = TAG_ACTION_DOWNLOAD
                b.btnUpdateAction.setText(R.string.btn_download_update)
                val notes = MarkdownLite.toPlain(state.release.notes, maxLines = 8)
                b.tvUpdateNotes.isVisible = notes.isNotBlank()
                b.tvUpdateNotes.text = notes
                // 静默检查发现新版本时，主动弹一次
                if (checkingOnResume) {
                    checkingOnResume = false
                    showUpdateDialog(state.release)
                }
            }

            is UpdateController.State.Downloading -> {
                b.tvUpdateStatus.text =
                    getString(R.string.update_downloading_fmt, state.release.tag, state.percent)
                b.progressDownload.isVisible = true
                b.progressDownload.isIndeterminate = false
                b.progressDownload.setProgressCompat(state.percent, true)
                b.btnCheckUpdate.isEnabled = false
                b.btnUpdateAction.isVisible = true
                b.btnUpdateAction.tag = TAG_ACTION_CANCEL
                b.btnUpdateAction.setText(R.string.btn_cancel_download)
            }

            is UpdateController.State.Downloaded -> {
                b.tvUpdateStatus.text = getString(R.string.update_downloaded_fmt, state.release.tag)
                b.progressDownload.isVisible = false
                b.btnCheckUpdate.isEnabled = true
                b.btnUpdateAction.isVisible = true
                b.btnUpdateAction.tag = TAG_ACTION_INSTALL
                b.btnUpdateAction.setText(R.string.btn_install_update)
            }

            is UpdateController.State.NeedsPermission -> {
                b.tvUpdateStatus.setText(R.string.update_need_permission)
                Toast.makeText(this, R.string.update_need_permission, Toast.LENGTH_LONG).show()
                Updater.openInstallPermission(this)
            }

            is UpdateController.State.Failed -> {
                b.tvUpdateStatus.text = state.message
                b.progressDownload.isVisible = false
                b.btnCheckUpdate.isEnabled = true
                b.btnCheckUpdate.setText(R.string.btn_check_update)
                // 下载失败时可重试下载；检查失败时收起操作按钮
                val retryDownload = state.release != null && update.latest != null
                b.btnUpdateAction.isVisible = retryDownload
                if (retryDownload) {
                    b.btnUpdateAction.tag = TAG_ACTION_DOWNLOAD
                    b.btnUpdateAction.setText(R.string.btn_download_update)
                }
            }
        }
    }

    private fun readableSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    // ---------------------------------------------------------------------
    // 设备与系统
    // ---------------------------------------------------------------------

    private fun requestReadPhoneStateIfNeeded() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.READ_PHONE_STATE), REQ_READ_PHONE_STATE
            )
        }
    }

    private fun bindDeviceCard() {
        binding.tvDeviceName.text = if (profile.isPixel) {
            getString(R.string.device_name_fmt, profile.name, profile.device)
        } else {
            profile.name
        }
        binding.tvDeviceAndroid.text = getString(
            R.string.android_version_fmt, Build.VERSION.RELEASE, Build.VERSION.SDK_INT
        )

        val sys = SystemCompat.describe(this)
        // 构建号与安全补丁合并成一行：设备卡片更紧凑，信息不丢
        val buildId = sys.buildId.ifBlank { getString(R.string.build_unknown) }
        val patch = sys.securityPatch.ifBlank { getString(R.string.unknown) }
        binding.tvBuildId.text = getString(R.string.build_id_fmt, buildId) + " · " +
            getString(R.string.security_patch_fmt, patch)
        binding.tvDelegate.text = getString(R.string.delegate_fmt, sys.delegateVariant.label)
        binding.tvCompatNote.text = sys.note

        val (compatTextRes, tone) = when (sys.tier) {
            SystemCompat.Tier.VERIFIED -> R.string.badge_compat_verified to Tone.OK
            SystemCompat.Tier.EXPECTED -> R.string.badge_compat_expected to Tone.WARN
            SystemCompat.Tier.LEGACY -> R.string.badge_compat_legacy to Tone.IDLE
        }
        binding.chipCompat.setText(compatTextRes)
        paintChip(binding.chipCompat, tone)

        binding.chipDeviceBadge.setText(
            if (profile.isPixel) R.string.badge_pixel else R.string.badge_not_pixel
        )
        paintChip(binding.chipDeviceBadge, Tone.IDLE)

        binding.chip5gBadge.setText(
            when {
                !profile.telephony -> R.string.badge_no_telephony
                !profile.has5G -> R.string.badge_no_5g
                profile.hasSa -> R.string.badge_5g_nsa_sa
                else -> R.string.badge_5g_nsa
            }
        )
        paintChip(binding.chip5gBadge, if (profile.has5G) Tone.OK else Tone.IDLE)

        val note = when {
            !profile.telephony -> R.string.unsupported_no_telephony
            profile.isPixel && !profile.has5G -> R.string.unsupported_no_5g
            !profile.isPixel -> R.string.untested_device
            else -> null
        }
        binding.tvDeviceNote.isVisible = note != null
        note?.let { binding.tvDeviceNote.setText(it) }

        // 无 5G 能力的机型禁用 5G / VoNR
        row5g.isEnabled = profile.has5G
        rowVonr.isEnabled = profile.hasVoNR
        binding.row5g.root.isEnabled = profile.has5G
        binding.rowVonr.root.isEnabled = profile.hasVoNR
        updateNrModeRowVisibility()
    }

    // ---------------------------------------------------------------------
    // 开关
    // ---------------------------------------------------------------------

    /**
     * 把“当前作用范围”的配置渲染到界面。
     *
     * v1.4 起每张 SIM 各存一份配置；渲染期间用 [rendering] 屏蔽监听器，
     * 否则切换 SIM 时会把上一张卡的值回写到新卡的配置里。
     */
    private fun loadSwitches() {
        rendering = true
        val config = SimConfigStore.load(prefs, SimConfigStore.scopeOf(prefs))
        rowVolte.isChecked = config.volte
        rowVonr.isChecked = config.vonr && profile.hasVoNR
        row5g.isChecked = config.nr5g && profile.has5G
        rowVowifi.isChecked = config.vowifi
        rowVt.isChecked = config.vt
        rowCrossSim.isChecked = config.crossSim
        rowUt.isChecked = config.ut
        rendering = false
        updateNrModeRowVisibility()
    }

    private fun bindListeners() {
        listOf(
            rowVolte to 0,
            rowVonr to 1,
            row5g to 2,
            rowVowifi to 3,
            rowVt to 4,
            rowCrossSim to 5,
            rowUt to 6,
        ).forEach { (sw, index) ->
            sw.setOnCheckedChangeListener { _, checked ->
                if (rendering) return@setOnCheckedChangeListener
                val scope = SimConfigStore.scopeOf(prefs)
                val config = SimConfigStore.load(prefs, scope)
                val updated = when (index) {
                    0 -> config.copy(volte = checked)
                    1 -> config.copy(vonr = checked)
                    2 -> config.copy(nr5g = checked)
                    3 -> config.copy(vowifi = checked)
                    4 -> config.copy(vt = checked)
                    5 -> config.copy(crossSim = checked)
                    else -> config.copy(ut = checked)
                }
                SimConfigStore.save(prefs, scope, updated)
                if (sw === row5g) updateNrModeRowVisibility()
                refreshConfigStatus()
            }
        }

        binding.btnApply.setOnClickListener { applyConfiguration(clear = false) }
        binding.rowSim.root.setOnClickListener { showSimSelection() }
        binding.rowNrMode.root.setOnClickListener { showNrModeSelection() }
        binding.btnOpenShizuku.setOnClickListener { openShizukuApp() }
        binding.btnRefresh.setOnClickListener {
            updateShizukuStatus()
            updateStatusInfo()
            updateSimRows()
            Toast.makeText(this, R.string.btn_refresh_status, Toast.LENGTH_SHORT).show()
        }
        binding.btnClear.setOnClickListener { confirmClear() }
        binding.btnHelp.setOnClickListener { showHelp() }
    }

    /** 使用说明：分「上手准备 / 故障排查」两页，关键路径高亮显示 */
    private fun showHelp() {
        HelpDialog.show(
            activity = this,
            onOpenNetworkSettings = {
                runCatching { startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
            },
            onOpenShizuku = { openShizukuApp() },
        )
    }

    // ---------------------------------------------------------------------
    // IMS 状态面板
    // ---------------------------------------------------------------------

    private fun bindImsPanel() {
        binding.btnImsRefresh.setOnClickListener { refreshImsStatus(manual = true) }
        // 状态胶囊：长按解释它到底在说什么，避免“已应用 = 已注册”的误读
        binding.chipShizuku.setOnLongClickListener {
            explain(R.string.explain_shizuku)
            true
        }
        binding.chipConfig.setOnLongClickListener {
            explain(R.string.explain_config)
            true
        }
        binding.chipPersistent.setOnLongClickListener {
            explain(R.string.explain_persistent)
            true
        }
        binding.chipLastApply.setOnLongClickListener {
            explain(R.string.explain_last_apply)
            true
        }
    }

    private fun explain(textRes: Int) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.explain_title)
            .setMessage(textRes)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    /**
     * 读取每张 SIM 的 IMS 状态。
     *
     * 与「配置已应用」是两件事：前者是系统里真实的 IMS 注册结果，
     * 后者只代表覆写写进去了。读不到权限就显示原因，不显示“未注册”。
     */
    private fun refreshImsStatus(manual: Boolean = false) {
        if (manual) binding.tvImsEmpty.setText(R.string.ims_need_shizuku)
        ImsProbe.queryAsync(this) { statuses -> renderIms(statuses, manual) }
    }

    private fun renderIms(statuses: List<ImsStatus>, manual: Boolean) {
        lastImsStatus = statuses
        val container = binding.imsList
        container.removeAllViews()
        binding.tvImsEmpty.isVisible = statuses.isEmpty()
        if (statuses.isEmpty()) {
            binding.tvImsEmpty.setText(R.string.ims_no_sim)
            return
        }
        val inflater = layoutInflater
        statuses.forEach { status ->
            val row = com.zt.volte5g.databinding.RowImsBinding.inflate(inflater, container, false)
            row.chipImsState.text = status.summary()
            paintChip(row.chipImsState, toneOf(status))

            val carrier = status.carrierName?.takeIf { it.isNotBlank() } ?: "未知运营商"
            row.tvImsSim.text = getString(R.string.ims_slot_fmt, "SIM ${status.slotIndex + 1}", carrier)

            row.chipImsVolte.text = "VoLTE ${Diagnostics.capabilityText(status.volte)}"
            row.chipImsVonr.text = "VoNR ${Diagnostics.capabilityText(status.vonr)}"
            row.chipImsVowifi.text = "VoWiFi ${Diagnostics.capabilityText(status.vowifi)}"
            paintChip(row.chipImsVolte, toneOf(status.volte))
            paintChip(row.chipImsVonr, toneOf(status.vonr))
            paintChip(row.chipImsVowifi, toneOf(status.vowifi))

            // 读不到时的原因要能被看到，否则用户只会看到“无权限”四个字
            status.detail?.let { detail ->
                row.chipImsState.setOnClickListener {
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.ims_card_title)
                        .setMessage(status.summary() + "\n\n" + detail)
                        .setPositiveButton(R.string.ok, null)
                        .show()
                }
            }
            container.addView(row.root)
        }
    }

    private fun toneOf(status: ImsStatus): Tone = when (status.registration) {
        ImsRegistration.REGISTERED -> Tone.OK
        ImsRegistration.REGISTERING -> Tone.WARN
        ImsRegistration.NOT_REGISTERED -> Tone.WARN
        ImsRegistration.UNSUPPORTED -> Tone.IDLE
        ImsRegistration.PERMISSION_DENIED -> Tone.IDLE
        ImsRegistration.TIMEOUT -> Tone.WARN
        ImsRegistration.ERROR -> Tone.ERROR
    }

    private fun toneOf(capability: Capability): Tone = when (capability) {
        Capability.AVAILABLE -> Tone.OK
        Capability.UNAVAILABLE -> Tone.IDLE
        Capability.UNKNOWN -> Tone.IDLE
    }

    // ---------------------------------------------------------------------
    // 诊断信息
    // ---------------------------------------------------------------------

    private fun bindDiagnosticsRow() {
        bindChoiceRow(binding.rowDiagnostics, R.string.diag_title, R.string.diag_desc)
        binding.rowDiagnostics.tvValue.text = ""
        binding.rowDiagnostics.root.setOnClickListener { showDiagnostics() }
    }

    private fun buildDiagnosticReport(): String {
        val sys = SystemCompat.describe(this)
        val header = listOf(
            "app = ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            "device = ${Build.MODEL} / ${Build.DEVICE}",
            "android = ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "build = ${Build.DISPLAY}",
            "patch = ${Build.VERSION.SECURITY_PATCH}",
            "delegate = ${sys.delegateVariant.label}",
            "tier = ${sys.tier}",
        )
        val applied = listOf(
            "last_apply_at = ${prefs.getLong(Prefs.LAST_APPLY_AT, 0L)}",
            "ok = ${prefs.getBoolean(Prefs.LAST_APPLY_OK, false)}",
            "result = ${prefs.getInt(Prefs.LAST_APPLY_SUCCEEDED, 0)}/${prefs.getInt(Prefs.LAST_APPLY_TOTAL, 0)}",
            "persistent = ${prefs.getBoolean(Prefs.LAST_APPLY_PERSISTENT, false)}",
            "error = ${prefs.getString(Prefs.LAST_APPLY_ERROR, null)}",
        )
        val ims = lastImsStatus
        // 实际写入的键值：从系统读回，能证明“到底写进去没有”
        val entries = runCatching {
            val cm = getSystemService(android.telephony.CarrierConfigManager::class.java)
            val subId = activeSimInfosForSlots().map { it.second }.firstOrNull()
            val bundle = if (cm != null && subId != null) cm.getConfigForSubId(subId) else null
            bundle?.keySet()?.sorted()?.map { key ->
                key to runCatching { bundle.getString(key) ?: bundle.get(key)?.toString() }.getOrNull()
            } ?: emptyList()
        }.getOrDefault(emptyList())
        return Diagnostics.build(header, applied, ims, entries)
    }

    private fun showDiagnostics() {
        val report = buildDiagnosticReport()
        val body = TextView(this).apply {
            text = report
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            textSize = 12f
            setPadding(48, 32, 48, 16)
        }
        val scroll = androidx.core.widget.NestedScrollView(this).apply { addView(body) }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.diag_title)
            .setView(scroll)
            .setPositiveButton(R.string.diag_copy) { _, _ ->
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText(getString(R.string.diag_title), report))
                showSnack(getString(R.string.diag_copied))
            }
            .setNeutralButton(R.string.diag_share) { _, _ ->
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, report)
                }
                runCatching { startActivity(Intent.createChooser(share, getString(R.string.diag_title))) }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 状态摘要胶囊：与详细回执同步，避免两处说法不一致 */
    private fun refreshConfigStatus() {
        val at = prefs.getLong(Prefs.LAST_APPLY_AT, 0L)
        val ok = prefs.getBoolean(Prefs.LAST_APPLY_OK, false)
        val succeeded = prefs.getInt(Prefs.LAST_APPLY_SUCCEEDED, 0)
        val total = prefs.getInt(Prefs.LAST_APPLY_TOTAL, 0)
        val scope = SimConfigStore.scopeOf(prefs)
        val subs = activeSimInfosForSlots()
        // “全部 SIM”时逐卡检查各自的配置指纹，避免只用一个 tick 掩盖某张卡没写进去
        val targets = TargetResolver.resolve(scope, subs)
        val appliedByDigest = targets?.let { ids ->
            ids.isNotEmpty() && ids.all { subId ->
                val cfg = subs.firstOrNull { it.second == subId }
                    ?.first?.let { SimConfigStore.load(prefs, it + 1) }
                    ?: SimConfigStore.load(prefs, SimConfigStore.SCOPE_ALL)
                SimConfigStore.appliedDigest(prefs, subId) == cfg.digest()
            }
        }
        val (text, tone) = when {
            at <= 0L -> getString(R.string.last_apply_none) to Tone.IDLE
            appliedByDigest == false -> getString(R.string.config_status_fmt, getString(R.string.not_applied)) to Tone.WARN
            ok -> getString(R.string.last_apply_summary_fmt, succeeded, total) to Tone.OK
            else -> getString(R.string.last_apply_fail_fmt, getString(R.string.unknown)) to Tone.ERROR
        }
        binding.chipLastApply.text = text
        paintChip(binding.chipLastApply, tone)
    }

    /** (物理卡槽序号, subId)；读不到时返回空列表，由 TargetResolver 决定是否需要报错 */
    private fun activeSimInfosForSlots(): List<Pair<Int, Int>> = runCatching {
        getSystemService(SubscriptionManager::class.java)
            ?.activeSubscriptionInfoList
            ?.map { it.simSlotIndex to it.subscriptionId }
            ?: emptyList()
    }.getOrDefault(emptyList())

    /** 底部主操作按钮上方的即时反馈；actionLabel 为空时不显示动作按钮 */
    private fun showSnack(text: String, action: (() -> Unit)? = null) {
        val snackbar = com.google.android.material.snackbar.Snackbar.make(
            binding.root, text, com.google.android.material.snackbar.Snackbar.LENGTH_LONG
        ).setAnchorView(binding.btnApply)
        if (action != null) {
            snackbar.setAction(R.string.goto_network_settings) { action() }
        }
        snackbar.show()
    }

    private fun updateNrModeRowVisibility() {
        binding.rowNrMode.root.isVisible = profile.has5G && row5g.isChecked
    }

    private fun updateNrModeRowLabel() {
        val scope = SimConfigStore.scopeOf(prefs)
        binding.rowNrMode.tvValue.text = when (SimConfigStore.load(prefs, scope).nrMode) {
            Prefs.NR_MODE_SA -> getString(R.string.nr_mode_sa)
            Prefs.NR_MODE_NSA -> getString(R.string.nr_mode_nsa)
            else -> getString(R.string.nr_mode_both)
        }
    }

    // ---------------------------------------------------------------------
    // SIM 选择（系统设置同款双行单选列表：运营商名 + 卡槽标识，只列实际插卡的卡槽）
    // ---------------------------------------------------------------------

    private fun updateSimRows() {
        binding.rowSim.tvValue.text = currentSimLabel()
        // 说明当前作用范围是“该卡独立配置”还是“与全部 SIM 共用”
        val scope = SimConfigStore.scopeOf(prefs)
        binding.rowSim.tvDesc.text = when {
            scope == SimConfigStore.SCOPE_ALL -> getString(R.string.sim_target_fmt, currentSimLabel())
            SimConfigStore.hasSlotConfig(prefs, scope) -> getString(R.string.sim_slot_config_note, scope)
            else -> getString(R.string.sim_slot_shared)
        }
        updateNrModeRowLabel()
    }

    private fun currentSimLabel(): String = when (prefs.getInt(Prefs.KEY_SELECTED_SUB, -1)) {
        1 -> slotLabel(1, carrierNameForSlot(0))
        2 -> slotLabel(2, carrierNameForSlot(1))
        else -> getString(R.string.all_sims)
    }

    private fun slotLabel(slotNumber: Int, carrier: String?): String =
        if (carrier.isNullOrBlank()) {
            getString(R.string.sim_slot_plain_fmt, slotNumber)
        } else {
            getString(R.string.sim_slot_fmt, slotNumber, carrier)
        }

    /** 读取各卡槽（槽序号 0 起）的运营商名；无权限或无 SIM 时返回 null */
    private fun activeSimInfos(): List<Pair<Int, String?>>? = runCatching {
        val sm = getSystemService(SubscriptionManager::class.java) ?: return null
        sm.activeSubscriptionInfoList?.map { info ->
            info.simSlotIndex to
                (info.displayName ?: info.carrierName)?.toString()?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    private fun carrierNameForSlot(slotIndex: Int): String? =
        activeSimInfos()?.firstOrNull { it.first == slotIndex }?.second

    private fun buildSimOptions(): List<ChoiceItem> {
        val infos = activeSimInfos()
        val options = mutableListOf<ChoiceItem>()
        val slot1 = infos?.firstOrNull { it.first == 0 }
        val slot2 = infos?.firstOrNull { it.first == 1 }
        if (infos == null || slot1 != null) {
            options += ChoiceItem(
                title = slot1?.second ?: getString(R.string.sim_slot_plain_fmt, 1),
                subtitle = if (slot1?.second != null) getString(R.string.sim_slot_plain_fmt, 1) else null,
                value = 1,
            )
        }
        if (infos == null || slot2 != null) {
            options += ChoiceItem(
                title = slot2?.second ?: getString(R.string.sim_slot_plain_fmt, 2),
                subtitle = if (slot2?.second != null) getString(R.string.sim_slot_plain_fmt, 2) else null,
                value = 2,
            )
        }
        options += ChoiceItem(
            title = getString(R.string.all_sims),
            subtitle = getString(R.string.all_sims_desc),
            value = -1,
        )
        return options
    }

    private fun showSimSelection() {
        val items = buildSimOptions()
        val current = prefs.getInt(Prefs.KEY_SELECTED_SUB, -1)
        val checked = items.indexOfFirst { it.value == current }.coerceAtLeast(0)
        val adapter = ChoiceAdapter(this, items, checked)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.select_sim)
            .setSingleChoiceItems(adapter, checked) { dialog, which ->
                prefs.edit().putInt(Prefs.KEY_SELECTED_SUB, items[which].value).apply()
                // 换成另一张卡的作用范围后，必须把该卡自己的配置读回来
                loadSwitches()
                updateSimRows()
                refreshConfigStatus()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showNrModeSelection() {
        val scope = SimConfigStore.scopeOf(prefs)
        val current = SimConfigStore.load(prefs, scope).nrMode
        val items = listOf(
            ChoiceItem(
                getString(R.string.nr_mode_both),
                getString(R.string.nr_mode_both_desc),
                Prefs.NR_MODE_BOTH,
            ),
            ChoiceItem(
                getString(R.string.nr_mode_sa),
                getString(R.string.nr_mode_sa_desc),
                Prefs.NR_MODE_SA,
            ),
            ChoiceItem(
                getString(R.string.nr_mode_nsa),
                getString(R.string.nr_mode_nsa_desc),
                Prefs.NR_MODE_NSA,
            ),
        )
        val checked = items.indexOfFirst { it.value == current }.coerceAtLeast(0)
        val adapter = ChoiceAdapter(this, items, checked)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.nr_mode_dialog_title)
            .setSingleChoiceItems(adapter, checked) { dialog, which ->
                val scopeNow = SimConfigStore.scopeOf(prefs)
                val config = SimConfigStore.load(prefs, scopeNow)
                SimConfigStore.save(prefs, scopeNow, config.copy(nrMode = items[which].value))
                updateNrModeRowLabel()
                refreshConfigStatus()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---------------------------------------------------------------------
    // Shizuku 状态
    // ---------------------------------------------------------------------

    private fun shizukuAlive(): Boolean =
        runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    private fun shizukuGranted(): Boolean =
        runCatching { Shizuku.checkSelfPermission() }
            .getOrDefault(PackageManager.PERMISSION_DENIED) == PackageManager.PERMISSION_GRANTED

    private fun updateShizukuStatus() {
        val (textRes, tone, ready) = when {
            !shizukuAlive() -> Triple(R.string.shizuku_not_running, Tone.ERROR, false)
            !shizukuGranted() -> Triple(R.string.shizuku_no_permission, Tone.WARN, false)
            else -> Triple(R.string.shizuku_ready, Tone.OK, true)
        }
        binding.chipShizuku.text = getString(R.string.shizuku_status_fmt, getString(textRes))
        paintChip(binding.chipShizuku, tone)
        binding.btnApply.isEnabled = ready && profile.telephony && !applying

        if (shizukuAlive() && !shizukuGranted()) requestShizukuPermission()
    }

    private fun requestShizukuPermission() {
        if (runCatching { Shizuku.isPreV11() }.getOrDefault(true)) {
            Toast.makeText(this, R.string.update_shizuku, Toast.LENGTH_LONG).show()
            return
        }
        runCatching { Shizuku.requestPermission(REQ_SHIZUKU) }
    }

    /**
     * 环境感知：系统更新或 Shizuku 掉线后，主动说明原因并给一键入口，
     * 而不是让用户对着“开关还在但没生效”自己猜。同一提示 6 小时内只弹一次。
     */
    private fun maybeShowRecovery() {
        val appliedSystem = prefs.getString(Prefs.LAST_APPLIED_SYSTEM, "").orEmpty()
        val signal = RecoveryDecider.decide(
            shizukuAlive = shizukuAlive(),
            shizukuGranted = shizukuGranted(),
            appliedSystem = appliedSystem,
            currentSystem = Build.DISPLAY ?: "",
            configStale = runCatching { ShizukuProvider.needOverride(this) }.getOrDefault(false),
            appliedPatch = prefs.getString(Prefs.LAST_APPLIED_PATCH, "").orEmpty(),
            currentPatch = Build.VERSION.SECURITY_PATCH.orEmpty(),
        )
        val lastPrompted = prefs.getLong(Prefs.RECOVERY_PROMPTED_AT, 0L)
        if (!RecoveryDecider.shouldPrompt(signal, lastPrompted, System.currentTimeMillis())) return

        val messageRes = when (signal) {
            RecoverySignal.SHIZUKU_NOT_RUNNING -> R.string.recovery_shizuku_not_running
            RecoverySignal.SHIZUKU_NOT_GRANTED -> R.string.recovery_shizuku_not_granted
            RecoverySignal.SYSTEM_UPDATED -> R.string.recovery_system_updated
            RecoverySignal.REAPPLY_NEEDED -> R.string.recovery_reapply
            RecoverySignal.NONE -> return
        }
        prefs.edit().putLong(Prefs.RECOVERY_PROMPTED_AT, System.currentTimeMillis()).apply()

        val reuseShizuku = signal == RecoverySignal.SHIZUKU_NOT_RUNNING ||
            signal == RecoverySignal.SHIZUKU_NOT_GRANTED
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.recovery_title)
            .setMessage(messageRes)
            .setPositiveButton(
                if (reuseShizuku) R.string.recovery_open_shizuku else R.string.recovery_apply_now
            ) { _, _ ->
                if (reuseShizuku) openShizukuApp() else applyConfiguration(clear = false)
            }
            .setNegativeButton(R.string.later, null)
            .show()
    }

    private fun openShizukuApp() {
        val intent = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        if (intent != null) {
            startActivity(intent)
        } else {
            Toast.makeText(this, R.string.shizuku_not_installed, Toast.LENGTH_LONG).show()
        }
    }

    private fun updateStatusInfo() {
        val persistent = runCatching { ShizukuProvider.canPersistent(this) }.getOrDefault(false)
        binding.chipPersistent.text = getString(
            R.string.persistent_mode_fmt,
            getString(if (persistent) R.string.yes else R.string.no)
        )
        paintChip(binding.chipPersistent, if (persistent) Tone.OK else Tone.WARN)

        val applied = !runCatching { ShizukuProvider.needOverride(this) }.getOrDefault(true)
        binding.chipConfig.text = getString(
            R.string.config_status_fmt,
            getString(if (applied) R.string.applied else R.string.not_applied)
        )
        paintChip(binding.chipConfig, if (applied) Tone.OK else Tone.IDLE)

        updateLastApply()
        refreshConfigStatus()
    }

    /** 展示上一次应用的真实回执，而不是“点了就说成功” */
    private fun updateLastApply() {
        val at = prefs.getLong(Prefs.LAST_APPLY_AT, 0L)
        if (at <= 0L) {
            binding.tvLastApply.setText(R.string.last_apply_none)
            return
        }
        val whenText = DateUtils.getRelativeTimeSpanString(
            at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
        ).toString()
        val ok = prefs.getBoolean(Prefs.LAST_APPLY_OK, false)
        val cleared = prefs.getBoolean(Prefs.LAST_APPLY_CLEAR, false)
        val succeeded = prefs.getInt(Prefs.LAST_APPLY_SUCCEEDED, 0)
        val total = prefs.getInt(Prefs.LAST_APPLY_TOTAL, 0)
        val error = prefs.getString(Prefs.LAST_APPLY_ERROR, null)
        val cleanupOk = prefs.getBoolean(Prefs.LAST_CLEANUP_OK, true)

        val text = when {
            cleared -> getString(R.string.last_apply_cleared_fmt, whenText)
            ok -> getString(R.string.last_apply_ok_fmt, whenText, succeeded, total)
            else -> getString(R.string.last_apply_fail_fmt, error ?: getString(R.string.unknown))
        }
        binding.tvLastApply.text = if (ok && !cleanupOk) {
            text + "\n" + getString(R.string.cleanup_warn)
        } else {
            text
        }
    }

    // ---------------------------------------------------------------------
    // 应用 / 恢复
    // ---------------------------------------------------------------------

    private fun confirmClear() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.btn_clear)
            .setMessage(R.string.btn_clear_desc)
            .setPositiveButton(R.string.btn_clear) { _, _ -> applyConfiguration(clear = true) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun applyConfiguration(clear: Boolean) {
        if (!profile.telephony) {
            Toast.makeText(this, R.string.unsupported_no_telephony, Toast.LENGTH_LONG).show()
            return
        }
        if (!shizukuAlive()) {
            Toast.makeText(this, R.string.shizuku_not_running_msg, Toast.LENGTH_LONG).show()
            return
        }
        if (!shizukuGranted()) {
            requestShizukuPermission()
            Toast.makeText(this, R.string.shizuku_no_permission_msg, Toast.LENGTH_LONG).show()
            return
        }

        // 先清掉上一次回执，避免轮询读到旧结果
        prefs.edit()
            .putLong(Prefs.LAST_APPLY_AT, 0L)
            .putString(Prefs.LAST_APPLY_ERROR, null)
            .apply()

        if (clear) ShizukuProvider.clearNow(this) else ShizukuProvider.applyNow(this)

        applying = true
        applyStartedAt = System.currentTimeMillis()
        setApplyingUi(true)
        pollApplyResult()
    }

    private fun setApplyingUi(running: Boolean) {
        applying = running
        binding.progressApply.isVisible = running
        binding.tvApplyHint.isVisible = running
        binding.btnApply.isEnabled = !running && shizukuAlive() && shizukuGranted() && profile.telephony
        binding.btnApply.text = getString(if (running) R.string.applying else R.string.btn_apply)
        binding.btnClear.isEnabled = !running
    }

    /**
     * Instrumentation 会让进程短暂切到后台，结果由 PrivilegedProcess 写入 SharedPreferences。
     * 这里轮询等待真实回执（最多 12 秒），超时按“已提交但无回执”处理，不再谎报成功。
     */
    private fun pollApplyResult() {
        handler.removeCallbacksAndMessages(null)
        val startedAt = applyStartedAt
        handler.postDelayed(object : Runnable {
            override fun run() {
                val at = prefs.getLong(Prefs.LAST_APPLY_AT, 0L)
                val hasResult = at >= startedAt && startedAt > 0L
                val elapsed = System.currentTimeMillis() - startedAt
                if (hasResult) {
                    finishApply()
                } else if (elapsed < APPLY_TIMEOUT_MS) {
                    handler.postDelayed(this, 400)
                } else {
                    finishApply()
                }
            }
        }, 400)
    }

    private fun finishApply() {
        handler.removeCallbacksAndMessages(null)
        applying = false
        setApplyingUi(false)
        updateShizukuStatus()
        updateStatusInfo()
        updateSimRows()

        val at = prefs.getLong(Prefs.LAST_APPLY_AT, 0L)
        val hasResult = at >= applyStartedAt && applyStartedAt > 0L
        if (!hasResult) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.apply_unknown_title)
                .setMessage(R.string.apply_unknown_msg)
                .setPositiveButton(R.string.ok, null)
                .show()
            return
        }

        val ok = prefs.getBoolean(Prefs.LAST_APPLY_OK, false)
        val cleared = prefs.getBoolean(Prefs.LAST_APPLY_CLEAR, false)
        val succeeded = prefs.getInt(Prefs.LAST_APPLY_SUCCEEDED, 0)
        val total = prefs.getInt(Prefs.LAST_APPLY_TOTAL, 0)
        val error = prefs.getString(Prefs.LAST_APPLY_ERROR, null)
        val persistent = prefs.getBoolean(Prefs.LAST_APPLY_PERSISTENT, false)
        val cleanupOk = prefs.getBoolean(Prefs.LAST_CLEANUP_OK, true)

        // 成功/恢复默认：用 Snackbar 即时反馈，保留“打开网络设置”入口，不再多弹一个必须确认的弹窗。
        // 部分成功、失败、无回执仍用 Dialog —— 它们需要用户停下来看清楚原因。
        if (cleared && ok) {
            showSnack(getString(R.string.apply_cleared_short))
            return
        }

        if (ok) {
            // 记下成功应用时的系统构建号：日后 OTA 后可据此提示“覆写已丢失，请重新应用”
            prefs.edit()
                .putString(Prefs.LAST_APPLIED_SYSTEM, Build.DISPLAY ?: "")
                .putString(Prefs.LAST_APPLIED_PATCH, Build.VERSION.SECURITY_PATCH.orEmpty())
                .apply()
            val detail = getString(
                R.string.apply_result_detail,
                succeeded, total,
                getString(if (persistent) R.string.apply_persistent_yes else R.string.apply_persistent_no),
                if (cleanupOk) getString(R.string.ok) else getString(R.string.cleanup_warn)
            )
            showSnack(getString(R.string.apply_success_title) + " · " + detail) {
                runCatching { startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
            }
        } else if (succeeded > 0) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.apply_partial_title)
                .setMessage(
                    getString(
                        R.string.apply_partial_msg,
                        succeeded, total, error ?: getString(R.string.unknown)
                    )
                )
                .setPositiveButton(R.string.goto_network_settings) { _, _ ->
                    runCatching { startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
                }
                .setNegativeButton(R.string.later, null)
                .show()
        } else {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.apply_failed_title)
                .setMessage(getString(R.string.apply_failed_msg, error ?: getString(R.string.unknown)))
                .setPositiveButton(R.string.ok, null)
                .show()
        }
    }

    // ---------------------------------------------------------------------
    // 状态胶囊着色
    // ---------------------------------------------------------------------

    private enum class Tone { OK, WARN, ERROR, IDLE }

    private fun paintChip(chip: com.google.android.material.chip.Chip, tone: Tone) {
        val (fg, bg) = when (tone) {
            Tone.OK -> R.color.status_ok to R.color.status_ok_bg
            Tone.WARN -> R.color.status_warn to R.color.status_warn_bg
            Tone.ERROR -> R.color.status_error to R.color.status_error_bg
            Tone.IDLE -> R.color.status_idle to R.color.status_idle_bg
        }
        val fgColor = ColorStateList.valueOf(ContextCompat.getColor(this, fg))
        chip.setTextColor(fgColor)
        chip.chipBackgroundColor = ColorStateList.valueOf(ContextCompat.getColor(this, bg))
        // 状态点同步着色：圆点只是辅助，文字仍是主要信息
        chip.chipIconTint = fgColor
    }

    companion object {
        private const val REQ_SHIZUKU = 1001
        private const val REQ_READ_PHONE_STATE = 2001
        private const val APPLY_TIMEOUT_MS = 12_000L
        private const val TAG_ACTION_INSTALL = "action_install"
        private const val TAG_ACTION_CANCEL = "action_cancel"
        private const val TAG_ACTION_DOWNLOAD = "action_download"
        private const val RELEASE_PAGE = "https://github.com/K1tor/PixelVolte5G/releases/latest"
    }
}
