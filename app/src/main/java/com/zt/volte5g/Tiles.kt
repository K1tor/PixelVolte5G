package com.zt.volte5g

import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import rikka.shizuku.Shizuku

/**
 * 快捷设置磁贴的公共部分。
 *
 * 磁贴运行在 SystemUI 进程中，拿不到 Activity，因此：
 *  - 没有 Shizuku 权限时不弹权限框，直接打开应用让用户授权；
 *  - 任何写入都交给应用进程里已有的 Instrumentation 链路，磁贴只负责触发。
 */
abstract class BaseTile : TileService() {

    protected fun shizukuReady(): Boolean = runCatching {
        Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    protected fun openApp() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    protected fun publish(label: String?, active: Boolean) {
        val tile = qsTile ?: return
        tile.state = when {
            !shizukuReady() -> Tile.STATE_INACTIVE
            active -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        if (label != null) tile.label = label
        tile.updateTile()
    }
}

/** 磁贴一：重新应用当前作用范围的配置 */
class ReapplyTile : BaseTile() {

    override fun onStartListening() {
        super.onStartListening()
        publish(
            getString(R.string.tile_reapply_label),
            shizukuReady(),
        )
    }

    override fun onClick() {
        super.onClick()
        if (!shizukuReady()) {
            openApp()
            return
        }
        val context = applicationContext
        ShizukuProvider.applyNow(context)
        publish(getString(R.string.tile_reapply_busy), true)
    }
}

/**
 * 磁贴二：在 NSA+SA 与仅 SA 之间切换。
 *
 * 只改“当前作用范围”的组网模式并立即重新应用——这正是 Pixel IMS issue #423
 * 里“5G 开关开着但不注册”最常见的处理方式。
 */
class NrModeTile : BaseTile() {

    override fun onStartListening() {
        super.onStartListening()
        publish(currentLabel(), true)
    }

    override fun onClick() {
        super.onClick()
        if (!shizukuReady()) {
            openApp()
            return
        }
        val context = applicationContext
        val prefs = context.getSharedPreferences(Prefs.NAME, MODE_PRIVATE)
        val scope = SimConfigStore.scopeOf(prefs)
        val config = SimConfigStore.load(prefs, scope)
        if (!config.nr5g) {
            // 5G 都没开，切组网模式没有意义：交给界面处理
            openApp()
            return
        }
        val next = if (config.nrMode == Prefs.NR_MODE_SA) {
            Prefs.NR_MODE_BOTH
        } else {
            Prefs.NR_MODE_SA
        }
        SimConfigStore.save(prefs, scope, config.copy(nrMode = next))
        ShizukuProvider.applyNow(context)
        publish(currentLabel(), true)
    }

    private fun currentLabel(): String {
        val prefs = getSharedPreferences(Prefs.NAME, MODE_PRIVATE)
        val config = SimConfigStore.desiredConfig(prefs)
        val mode = if (config.nrMode == Prefs.NR_MODE_SA) {
            getString(R.string.nr_mode_sa)
        } else {
            getString(R.string.nr_mode_both)
        }
        return getString(R.string.tile_nr_label_fmt, mode)
    }
}
