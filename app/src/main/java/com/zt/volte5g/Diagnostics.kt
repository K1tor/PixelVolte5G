package com.zt.volte5g

/**
 * 诊断信息生成与脱敏（纯逻辑）。
 *
 * 用户要排查“开关已开但不注册”，需要看到实际写进去的键值。
 * 但直接复制这些信息发到群里会连带泄露 IMSI / 手机号 / ICCID 等，
 * 因此这里统一做脱敏：凡是看起来像身份标识的键，值一律打码。
 */
object Diagnostics {

    /** 需要打码的键名片段（小写匹配） */
    private val SENSITIVE_KEY_PARTS = listOf(
        "imsi", "iccid", "msisdn", "phone_number", "subscriber", "eap_aka",
        "identity", "impi", "impu", "carrier_id", "sim_id", "subscriber_id",
    )

    /** 手机号形态的连续数字（≥11 位）也打码，避免藏在自由文本里 */
    private val LONG_DIGITS = Regex("\\d{11,}")

    fun isSensitiveKey(key: String): Boolean {
        val lower = key.lowercase()
        return SENSITIVE_KEY_PARTS.any { lower.contains(it) }
    }

    /** 单个值脱敏：敏感键整体打码，否则只遮蔽长数字 */
    fun redactValue(key: String, value: String): String =
        if (isSensitiveKey(key)) "****" else LONG_DIGITS.replace(value) { m -> "*".repeat(m.value.length) }

    /** 键值对格式化；空值统一显示为 <空>，避免复制出来看不出有没有写过 */
    fun formatEntry(key: String, value: String?): String {
        val shown = if (value.isNullOrBlank()) "<空>" else redactValue(key, value)
        return "$key = $shown"
    }

    /**
     * 生成诊断文本。
     *
     * @param header 设备/系统等一行一项的基础信息（调用方已拼好）
     * @param applied 每张 SIM 的写入结果摘要
     * @param ims 每张 SIM 的 IMS 状态
     * @param configEntries 实际写入的 CarrierConfig 键值
     */
    fun build(
        header: List<String>,
        applied: List<String>,
        ims: List<ImsStatus>,
        configEntries: List<Pair<String, String?>>,
    ): String {
        val sb = StringBuilder()
        sb.appendLine("== Pixel VoLTE/5G 助手 诊断信息 ==")
        header.forEach { sb.appendLine(it) }

        sb.appendLine()
        sb.appendLine("-- 覆写写入结果 --")
        if (applied.isEmpty()) sb.appendLine("（无记录）") else applied.forEach { sb.appendLine(it) }

        sb.appendLine()
        sb.appendLine("-- IMS 注册状态 --")
        if (ims.isEmpty()) {
            sb.appendLine("（无 SIM 或无权限）")
        } else {
            ims.forEach { status ->
                val carrier = status.carrierName?.takeIf { it.isNotBlank() } ?: "未知运营商"
                val detail = status.detail?.let { " [$it]" } ?: ""
                sb.appendLine(
                    "SIM ${status.slotIndex + 1} · $carrier · ${status.summary()}" +
                        " · VoLTE=${capabilityText(status.volte)}" +
                        " · VoNR=${capabilityText(status.vonr)}" +
                        " · VoWiFi=${capabilityText(status.vowifi)}$detail"
                )
            }
        }

        sb.appendLine()
        sb.appendLine("-- CarrierConfig 覆写键值（已脱敏）--")
        if (configEntries.isEmpty()) {
            sb.appendLine("（无）")
        } else {
            configEntries.sortedBy { it.first }.forEach { (k, v) ->
                sb.appendLine(formatEntry(k, v))
            }
        }
        return sb.toString()
    }

    fun capabilityText(capability: Capability): String = when (capability) {
        Capability.AVAILABLE -> "可用"
        Capability.UNAVAILABLE -> "不可用"
        Capability.UNKNOWN -> "未知"
    }
}
