package com.olgun.akillikamera

import org.junit.Assert.*
import org.junit.Test

class PerformanceTuningTest {
    @Test fun defaultProfilesAreDistinctAndRanked(){
        val economy=PerformanceProfile.ECONOMY
        val balanced=PerformanceProfile.BALANCED
        val high=PerformanceProfile.HIGH
        assertEquals(DetectionTuning(40,65,24),economy.defaults)
        assertEquals(DetectionTuning(25,50,12),balanced.defaults)
        assertEquals(DetectionTuning(20,35,6),high.defaults)
        assertTrue(economy.intervalMs>balanced.intervalMs && balanced.intervalMs>high.intervalMs)
        assertTrue(economy.smallMaxDimension<high.smallMaxDimension)
        assertTrue(economy.defaults.confidence>high.defaults.confidence)
    }
    @Test fun switchingProfilesKeepsSeparateAdjustmentsAndReset(){
        val initial=PerformanceProfile.entries.associateWith{it.defaults}
        val draft=TuningDraft(PerformanceProfile.BALANCED,initial)
        val custom=DetectionTuning(31,61,16)
        assertEquals(PerformanceProfile.HIGH.defaults,draft.select(PerformanceProfile.HIGH,custom))
        assertEquals(PerformanceProfile.ECONOMY.defaults,draft.select(PerformanceProfile.ECONOMY,DetectionTuning(22,36,7)))
        assertEquals(custom,draft.select(PerformanceProfile.BALANCED,DetectionTuning(45,70,30)))
        assertEquals(PerformanceProfile.BALANCED.defaults,draft.reset())
        val saved=draft.snapshot(draft.current())
        assertEquals(DetectionTuning(22,36,7),saved[PerformanceProfile.HIGH])
        assertEquals(DetectionTuning(45,70,30),saved[PerformanceProfile.ECONOMY])
        assertEquals(PerformanceProfile.BALANCED.defaults,saved[PerformanceProfile.BALANCED])
        assertEquals(PerformanceProfile.BALANCED.defaults,initial[PerformanceProfile.BALANCED])
    }
    @Test fun tuningClampsInvalidRanges(){
        assertEquals(DetectionTuning(15,150,3),DetectionTuning(0,200,-5).validated())
        assertEquals(DetectionTuning(90,10,500),DetectionTuning(120,0,900).validated())
    }
}
