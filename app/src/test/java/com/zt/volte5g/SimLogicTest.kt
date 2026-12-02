package com.zt.volte5g

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SimLogicTest {

    private val twoSims = listOf(0 to 101, 1 to 202)

    @Test
    fun allScopeTargetsEveryActiveSubscription() {
        assertArrayEquals(intArrayOf(101, 202), TargetResolver.resolve(SimConfigStore.SCOPE_ALL, twoSims))
    }

    @Test
    fun missingSlotReturnsNullInsteadOfFallingBackToAllSims() {
        // 只插了一张卡（卡槽 0），却选了 SIM 2：必须失败，不能偷偷写到 SIM 1
        assertNull(TargetResolver.resolve(2, listOf(0 to 101)))
    }

    @Test
    fun slotIsMatchedByPhysicalSlotNotListIndex() {
        assertArrayEquals(intArrayOf(202), TargetResolver.resolve(2, listOf(1 to 202)))
    }

    @Test
    fun duplicateSubIdsAreDeduplicated() {
        assertArrayEquals(intArrayOf(101), TargetResolver.resolve(1, listOf(0 to 101, 0 to 101)))
    }

    @Test
    fun nrAvailabilityFollowsModeAndSwitch() {
        assertArrayEquals(
            intArrayOf(Keys.NR_AVAILABILITY_NSA, Keys.NR_AVAILABILITY_SA),
            NrAvailabilities.of(true, Prefs.NR_MODE_BOTH),
        )
        assertArrayEquals(intArrayOf(Keys.NR_AVAILABILITY_SA), NrAvailabilities.of(true, Prefs.NR_MODE_SA))
        assertArrayEquals(intArrayOf(Keys.NR_AVAILABILITY_NSA), NrAvailabilities.of(true, Prefs.NR_MODE_NSA))
        assertArrayEquals(IntArray(0), NrAvailabilities.of(false, Prefs.NR_MODE_BOTH))
    }

    @Test
    fun digestChangesWithAnySwitchOrMode() {
        val base = SimConfig()
        assertEquals(base.digest(), base.copy().digest())
        assertNotEquals(base.digest(), base.copy(volte = false).digest())
        assertNotEquals(base.digest(), base.copy(vonr = false).digest())
        assertNotEquals(base.digest(), base.copy(nr5g = false).digest())
        assertNotEquals(base.digest(), base.copy(vowifi = false).digest())
        assertNotEquals(base.digest(), base.copy(vt = false).digest())
        assertNotEquals(base.digest(), base.copy(crossSim = false).digest())
        assertNotEquals(base.digest(), base.copy(ut = false).digest())
        assertNotEquals(base.digest(), base.copy(nrMode = Prefs.NR_MODE_SA).digest())
    }
}
