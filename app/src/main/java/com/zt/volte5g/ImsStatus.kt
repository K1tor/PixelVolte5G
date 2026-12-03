package com.zt.volte5g

/**
 * 单张 SIM 的 IMS 状态快照（纯数据，便于单测）。
 *
 * 关键原则：**读不到就说读不到**。
 * 旧版本的界面只有“配置已应用”，用户容易把它当成“已注册”。
 * 这里把两者彻底分开：CarrierConfig 写入结果 ≠ IMS 注册结果。
 */
enum class ImsRegistration {
    REGISTERED,
    REGISTERING,
    NOT_REGISTERED,
    /** 设备/运营商不支持（例如没有 IMS 服务或没有 VoLTE 能力） */
    UNSUPPORTED,
    /** 缺少系统级权限（READ_PRIVILEGED_PHONE_STATE 等），无法查询 */
    PERMISSION_DENIED,
    /** 查询超时 */
    TIMEOUT,
    /** 查询本身失败（ImsException 等） */
    ERROR,
}

/** 一项能力（VoLTE/VoNR/VoWiFi）的可用性 */
enum class Capability {
    AVAILABLE,
    UNAVAILABLE,
    UNKNOWN,
}

data class ImsStatus(
    val subId: Int,
    val slotIndex: Int,
    val carrierName: String?,
    val registration: ImsRegistration,
    val volte: Capability = Capability.UNKNOWN,
    val vonr: Capability = Capability.UNKNOWN,
    val vowifi: Capability = Capability.UNKNOWN,
    /** 出现异常时的简短原因（用于诊断，不面向普通展示） */
    val detail: String? = null,
) {
    /** 是否已经能对外说“注册成功”——只有 REGISTERED 才算 */
    val isRegistered: Boolean get() = registration == ImsRegistration.REGISTERED

    /**
     * 给界面用的一句话。
     *
     * 注意 UNSUPPORTED / PERMISSION_DENIED / TIMEOUT / ERROR 都必须各自成句，
     * 不能折叠成“未注册”：那会让用户误以为是运营商问题而去反复重装。
     */
    fun summary(): String = when (registration) {
        ImsRegistration.REGISTERED -> "IMS 已注册"
        ImsRegistration.REGISTERING -> "IMS 注册中"
        ImsRegistration.NOT_REGISTERED -> "IMS 未注册"
        ImsRegistration.UNSUPPORTED -> "设备不支持 IMS"
        ImsRegistration.PERMISSION_DENIED -> "无权限读取 IMS 状态"
        ImsRegistration.TIMEOUT -> "IMS 状态查询超时"
        ImsRegistration.ERROR -> "IMS 状态读取失败"
    }

    companion object {
        /** 统一把异常映射成状态，避免把异常当成“未注册” */
        fun fromThrowable(subId: Int, slotIndex: Int, carrier: String?, error: Throwable): ImsStatus {
            val name = error.javaClass.simpleName
            // 超时既可能来自 TimeoutException，也可能只是普通异常里带了 Timeout 字样
            val looksLikeTimeout = name.contains("Timeout", ignoreCase = true) ||
                error.message?.contains("timeout", ignoreCase = true) == true
            val registration = when {
                error is SecurityException -> ImsRegistration.PERMISSION_DENIED
                looksLikeTimeout -> ImsRegistration.TIMEOUT
                else -> ImsRegistration.ERROR
            }
            val message = error.message?.take(160)
            return ImsStatus(
                subId = subId,
                slotIndex = slotIndex,
                carrierName = carrier,
                registration = registration,
                detail = if (message.isNullOrBlank()) name else "$name: $message",
            )
        }
    }
}
