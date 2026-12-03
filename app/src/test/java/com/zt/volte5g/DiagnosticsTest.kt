package com.zt.volte5g

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {

    @Test
    fun sensitiveKeysAreFullyMasked() {
        listOf("ims_imsi", "carrier_iccid", "msisdn", "impu", "phone_number").forEach {
            assertTrue(it, Diagnostics.isSensitiveKey(it))
            assertEquals("****", Diagnostics.redactValue(it, "460001234567890"))
        }
    }

    @Test
    fun ordinaryKeysKeepValueButMaskLongDigits() {
        assertFalse(Diagnostics.isSensitiveKey("carrier_volte_available_bool"))
        assertEquals("true", Diagnostics.redactValue("carrier_volte_available_bool", "true"))
        // 长数字即使出现在普通键里也要打码
        assertEquals("id=*************", Diagnostics.redactValue("note", "id=4600012345678"))
    }

    @Test
    fun emptyValueIsVisibleAsPlaceholder() {
        assertEquals("k = <空>", Diagnostics.formatEntry("k", null))
        assertEquals("k = <空>", Diagnostics.formatEntry("k", "  "))
    }

    @Test
    fun unreadableImsStateIsNotReportedAsNotRegistered() {
        val denied = ImsStatus.fromThrowable(1, 0, "CMCC", SecurityException("nope"))
        val timeout = ImsStatus.fromThrowable(2, 1, null, RuntimeException("Timeout waiting"))
        assertEquals(ImsRegistration.PERMISSION_DENIED, denied.registration)
        assertEquals(ImsRegistration.TIMEOUT, timeout.registration)
        assertFalse(denied.isRegistered)
        // 关键断言：读不到 ≠ 未注册。用精确比较，避免“无权限读取”里含“未注册”字样造成误判
        assertEquals("无权限读取 IMS 状态", denied.summary())
        assertEquals("IMS 状态查询超时", timeout.summary())
        assertNotEquals("IMS 未注册", denied.summary())
        assertNotEquals("IMS 未注册", timeout.summary())
    }

    @Test
    fun reportContainsEverySection() {
        val report = Diagnostics.build(
            header = listOf("device = Pixel 9"),
            applied = listOf("SIM 1 写入成功"),
            ims = listOf(ImsStatus(1, 0, "CMCC", ImsRegistration.REGISTERED, volte = Capability.AVAILABLE)),
            configEntries = listOf("carrier_volte_available_bool" to "true"),
        )
        assertTrue(report.contains("覆写写入结果"))
        assertTrue(report.contains("IMS 注册状态"))
        assertTrue(report.contains("IMS 已注册"))
        assertTrue(report.contains("carrier_volte_available_bool = true"))
    }
}
