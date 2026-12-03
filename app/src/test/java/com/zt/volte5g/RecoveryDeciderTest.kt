package com.zt.volte5g

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryDeciderTest {

    private val now = 1_800_000_000_000L

    @Test
    fun firstRunIsNotTreatedAsRecovery() {
        val signal = RecoveryDecider.decide(
            shizukuAlive = true,
            shizukuGranted = true,
            appliedSystem = "",
            currentSystem = "CP4A.261105.040.A1",
            configStale = true,
        )
        assertEquals(RecoverySignal.NONE, signal)
        assertFalse(RecoveryDecider.shouldPrompt(signal, 0L, now))
    }

    @Test
    fun deadShizukuWinsOverOta() {
        assertEquals(
            RecoverySignal.SHIZUKU_NOT_RUNNING,
            RecoveryDecider.decide(false, false, "OLD", "NEW", true),
        )
        assertEquals(
            RecoverySignal.SHIZUKU_NOT_GRANTED,
            RecoveryDecider.decide(true, false, "OLD", "NEW", true),
        )
    }

    @Test
    fun systemUpdateIsDetected() {
        assertEquals(
            RecoverySignal.SYSTEM_UPDATED,
            RecoveryDecider.decide(true, true, "OLD.1", "NEW.2", false),
        )
    }

    @Test
    fun securityPatchBumpAloneCountsAsSystemUpdate() {
        // 构建号没变、只有安全补丁变了，也要提示重新应用
        assertEquals(
            RecoverySignal.SYSTEM_UPDATED,
            RecoveryDecider.decide(
                shizukuAlive = true,
                shizukuGranted = true,
                appliedSystem = "SAME",
                currentSystem = "SAME",
                configStale = false,
                appliedPatch = "2026-10-05",
                currentPatch = "2026-11-05",
            ),
        )
        // 两边都缺补丁号时不应误报
        assertEquals(
            RecoverySignal.NONE,
            RecoveryDecider.decide(true, true, "SAME", "SAME", false, "", ""),
        )
    }

    @Test
    fun staleConfigNeedsReapply() {
        assertEquals(
            RecoverySignal.REAPPLY_NEEDED,
            RecoveryDecider.decide(true, true, "SAME", "SAME", true),
        )
        assertEquals(
            RecoverySignal.NONE,
            RecoveryDecider.decide(true, true, "SAME", "SAME", false),
        )
    }

    @Test
    fun promptIsThrottledWithinWindow() {
        assertTrue(RecoveryDecider.shouldPrompt(RecoverySignal.SYSTEM_UPDATED, 0L, now))
        assertFalse(RecoveryDecider.shouldPrompt(RecoverySignal.SYSTEM_UPDATED, now - 1000L, now))
        assertTrue(
            RecoveryDecider.shouldPrompt(
                RecoverySignal.SYSTEM_UPDATED, now - 7L * 60L * 60L * 1000L, now
            )
        )
    }
}
