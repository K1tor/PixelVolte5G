package com.zt.volte5g

import android.content.SharedPreferences

/**
 * 按作用范围读写覆写配置，并记录每张卡“上次真正写入”的配置指纹。
 *
 * 作用范围 -1 沿用 v1.3 的全局键，老用户升级后设置不丢；
 * 1/2 则是各卡槽的独立配置，首次读取时以全局配置作为初值。
 */
object SimConfigStore {
    /** -1 = 全部 SIM */
    const val SCOPE_ALL = -1

    private const val CONFIG_PREFIX = "sim_cfg"
    private const val APPLIED_PREFIX = "applied"

    fun isSlot(scope: Int): Boolean = scope == 1 || scope == 2

    /** 界面当前选择的作用范围（卡槽 1/2 或全部） */
    fun scopeOf(prefs: SharedPreferences): Int {
        val slot = prefs.getInt(Prefs.KEY_SELECTED_SUB, SCOPE_ALL)
        return if (isSlot(slot)) slot else SCOPE_ALL
    }

    fun hasSlotConfig(prefs: SharedPreferences, slot: Int): Boolean =
        isSlot(slot) && prefs.contains("$CONFIG_PREFIX.$slot.volte")

    fun load(prefs: SharedPreferences, scope: Int): SimConfig {
        if (!isSlot(scope)) {
            return SimConfig(
                volte = prefs.getBoolean(Prefs.VOLTE, true),
                vonr = prefs.getBoolean(Prefs.VONR, true),
                nr5g = prefs.getBoolean(Prefs.NR5G, true),
                vowifi = prefs.getBoolean(Prefs.VOWIFI, true),
                vt = prefs.getBoolean(Prefs.VT, true),
                crossSim = prefs.getBoolean(Prefs.CROSS_SIM, true),
                ut = prefs.getBoolean(Prefs.UT, true),
                nrMode = prefs.getInt(Prefs.NR_MODE, Prefs.NR_MODE_BOTH),
            )
        }
        val key = "$CONFIG_PREFIX.$scope"
        if (!prefs.contains("$key.volte")) {
            // 该卡槽还没有独立配置：以全局配置作为初值，避免一上来就全关
            return load(prefs, SCOPE_ALL)
        }
        return SimConfig(
            volte = prefs.getBoolean("$key.volte", true),
            vonr = prefs.getBoolean("$key.vonr", true),
            nr5g = prefs.getBoolean("$key.nr5g", true),
            vowifi = prefs.getBoolean("$key.vowifi", true),
            vt = prefs.getBoolean("$key.vt", true),
            crossSim = prefs.getBoolean("$key.cross_sim", true),
            ut = prefs.getBoolean("$key.ut", true),
            nrMode = prefs.getInt("$key.nr_mode", Prefs.NR_MODE_BOTH),
        )
    }

    fun save(prefs: SharedPreferences, scope: Int, config: SimConfig) {
        val editor = prefs.edit()
        if (!isSlot(scope)) {
            editor.putBoolean(Prefs.VOLTE, config.volte)
            editor.putBoolean(Prefs.VONR, config.vonr)
            editor.putBoolean(Prefs.NR5G, config.nr5g)
            editor.putBoolean(Prefs.VOWIFI, config.vowifi)
            editor.putBoolean(Prefs.VT, config.vt)
            editor.putBoolean(Prefs.CROSS_SIM, config.crossSim)
            editor.putBoolean(Prefs.UT, config.ut)
            editor.putInt(Prefs.NR_MODE, config.nrMode)
        } else {
            val key = "$CONFIG_PREFIX.$scope"
            editor.putBoolean("$key.volte", config.volte)
            editor.putBoolean("$key.vonr", config.vonr)
            editor.putBoolean("$key.nr5g", config.nr5g)
            editor.putBoolean("$key.vowifi", config.vowifi)
            editor.putBoolean("$key.vt", config.vt)
            editor.putBoolean("$key.cross_sim", config.crossSim)
            editor.putBoolean("$key.ut", config.ut)
            editor.putInt("$key.nr_mode", config.nrMode)
        }
        editor.apply()
    }

    /** 当前作用范围对应的期望配置 */
    fun desiredConfig(prefs: SharedPreferences): SimConfig = load(prefs, scopeOf(prefs))

    fun appliedDigest(prefs: SharedPreferences, subId: Int): String? =
        prefs.getString("$APPLIED_PREFIX.$subId.digest", null)

    fun markApplied(prefs: SharedPreferences, subId: Int, digest: String, at: Long) {
        prefs.edit()
            .putString("$APPLIED_PREFIX.$subId.digest", digest)
            .putLong("$APPLIED_PREFIX.$subId.at", at)
            .apply()
    }

    fun clearApplied(prefs: SharedPreferences, subId: Int) {
        prefs.edit()
            .remove("$APPLIED_PREFIX.$subId.digest")
            .remove("$APPLIED_PREFIX.$subId.at")
            .apply()
    }
}
