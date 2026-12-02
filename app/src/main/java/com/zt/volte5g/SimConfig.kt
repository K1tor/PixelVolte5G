package com.zt.volte5g

/**
 * 单张 SIM（或“全部 SIM”）的覆写配置。
 *
 * 纯数据 + 纯函数，不接触 Android API，便于 JVM 单元测试。
 * v1.4 起每张卡各自保存一份，而不是所有卡共用一组开关。
 */
data class SimConfig(
    val volte: Boolean = true,
    val vonr: Boolean = true,
    val nr5g: Boolean = true,
    val vowifi: Boolean = true,
    val vt: Boolean = true,
    val crossSim: Boolean = true,
    val ut: Boolean = true,
    val nrMode: Int = Prefs.NR_MODE_BOTH,
) {
    /**
     * 配置指纹（含 schema 版本）。
     *
     * 用它判断“配置是否还需要重新写入”。只比较 BuildConfig.VERSION_CODE 的话，
     * 用户改了开关或组网模式而版本号没变，界面会错误显示“已应用”，
     * Shizuku 重连时也不会补写。
     */
    fun digest(): String {
        val flags = StringBuilder(8)
        flags.append(if (volte) '1' else '0')
        flags.append(if (vonr) '1' else '0')
        flags.append(if (nr5g) '1' else '0')
        flags.append(if (vowifi) '1' else '0')
        flags.append(if (vt) '1' else '0')
        flags.append(if (crossSim) '1' else '0')
        flags.append(if (ut) '1' else '0')
        return "$SCHEMA-$flags-$nrMode"
    }

    companion object {
        /** 覆写键集合的 schema 版本；改动写入键时递增即可强制全网重写一次 */
        const val SCHEMA = 2
    }
}

/** 5G 组网模式 → carrier_nr_availabilities_int_array */
object NrAvailabilities {
    fun of(enabled: Boolean, nrMode: Int): IntArray = when {
        !enabled -> IntArray(0)
        nrMode == Prefs.NR_MODE_SA -> intArrayOf(Keys.NR_AVAILABILITY_SA)
        nrMode == Prefs.NR_MODE_NSA -> intArrayOf(Keys.NR_AVAILABILITY_NSA)
        else -> intArrayOf(Keys.NR_AVAILABILITY_NSA, Keys.NR_AVAILABILITY_SA)
    }
}

/**
 * 把界面的“作用范围”解析成真实 subId 列表。
 */
object TargetResolver {
    /**
     * @param scope 1 或 2 表示指定卡槽；其它值（-1）表示全部 SIM
     * @param subscriptions (simSlotIndex, subId) 列表，直接来自 SubscriptionManager
     * @return 指定卡槽但该槽没有插卡时返回 null —— 调用方必须报错。
     *         旧实现在这里回退成“全部 SIM”或按列表下标取卡，
     *         只插一张卡却选了 SIM 2 时会写错到 SIM 1。
     */
    fun resolve(scope: Int, subscriptions: List<Pair<Int, Int>>): IntArray? {
        if (scope != 1 && scope != 2) {
            return subscriptions.map { it.second }.distinct().toIntArray()
        }
        val slotIndex = scope - 1
        val ids = subscriptions.filter { it.first == slotIndex }.map { it.second }.distinct()
        return if (ids.isEmpty()) null else ids.toIntArray()
    }
}
