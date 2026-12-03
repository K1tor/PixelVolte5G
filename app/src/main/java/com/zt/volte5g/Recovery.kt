package com.zt.volte5g

/**
 * 恢复引导的判定逻辑（纯函数，便于 JVM 单测）。
 *
 * 目标：系统更新（OTA）或 Shizuku 授权失效后，不要再让用户自己猜
 * “为什么开关还在、配置却不生效了”，而是主动说明原因并给一键入口。
 */
enum class RecoverySignal {
    /** 一切正常，不需要打扰 */
    NONE,
    /** Shizuku 没在运行：需要启动服务 */
    SHIZUKU_NOT_RUNNING,
    /** Shizuku 在运行但没授权：需要重新授权 */
    SHIZUKU_NOT_GRANTED,
    /** 系统已更新过：非持久化覆写会丢失，需要重新应用 */
    SYSTEM_UPDATED,
    /** 有已写入的配置但当前版本/权限不足以补写 */
    REAPPLY_NEEDED,
}

object RecoveryDecider {

    /**
     * @param shizukuAlive Shizuku binder 是否存活
     * @param shizukuGranted 是否已获得授权
     * @param appliedSystem 上次成功应用时的系统构建号（空 = 从未成功应用）
     * @param currentSystem 当前系统构建号
     * @param configStale 当前配置是否需要重新写入（由 needOverride 判断）
     */
    fun decide(
        shizukuAlive: Boolean,
        shizukuGranted: Boolean,
        appliedSystem: String,
        currentSystem: String,
        configStale: Boolean,
        appliedPatch: String = "",
        currentPatch: String = "",
    ): RecoverySignal {
        // 从未成功应用过：这是首次使用，不该弹“恢复”提示
        val everApplied = appliedSystem.isNotBlank()
        return when {
            !everApplied -> RecoverySignal.NONE
            !shizukuAlive -> RecoverySignal.SHIZUKU_NOT_RUNNING
            !shizukuGranted -> RecoverySignal.SHIZUKU_NOT_GRANTED
            // 系统构建号或安全补丁变了，都视为经历过 OTA：非持久化覆写会丢
            appliedSystem != currentSystem -> RecoverySignal.SYSTEM_UPDATED
            appliedPatch.isNotBlank() && currentPatch.isNotBlank() &&
                appliedPatch != currentPatch -> RecoverySignal.SYSTEM_UPDATED
            configStale -> RecoverySignal.REAPPLY_NEEDED
            else -> RecoverySignal.NONE
        }
    }

    /** 同一信号在 [windowMs] 内只提示一次，避免每次回到前台都弹窗 */
    fun shouldPrompt(
        signal: RecoverySignal,
        lastPromptedAt: Long,
        now: Long,
        windowMs: Long = 6L * 60L * 60L * 1000L,
    ): Boolean {
        if (signal == RecoverySignal.NONE) return false
        if (lastPromptedAt <= 0L) return true
        return now - lastPromptedAt >= windowMs
    }
}
