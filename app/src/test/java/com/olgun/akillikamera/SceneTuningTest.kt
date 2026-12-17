package com.olgun.akillikamera

import org.junit.Assert.*
import org.junit.Test

class SceneTuningTest {
    private fun gray(x:Int)=(0xff000000.toInt() or (x shl 16) or (x shl 8) or x)
    private val base=PerformanceProfile.BALANCED.defaults
    private val normal=SceneMetrics(135,50,210,0,0,2)
    private val dim=SceneMetrics(54,25,95,20,0,2)
    @Test fun manualModeNeverChangesThresholds(){
        val manual=ScenePolicy.decide(base,dim,PerformanceProfile.BALANCED,false)
        assertEquals(SceneLighting.MANUAL,manual.lighting)
        assertEquals(base,manual.tuning);assertFalse(manual.needsCorrection)
    }
    @Test fun lowLightThrottledAndFlatImageNotAmplified(){
        val ordinary=ScenePolicy.decide(base,normal,PerformanceProfile.BALANCED)
        assertEquals(base,ordinary.tuning);assertFalse(ordinary.needsCorrection)
        val dark=ScenePolicy.decide(base,dim,PerformanceProfile.BALANCED)
        assertEquals(SceneLighting.DIM,dark.lighting);assertEquals(20,dark.tuning.confidencePercent)
        assertEquals(40,dark.tuning.contrast);assertEquals(base.minArea,dark.tuning.minArea)
        assertTrue(dark.needsCorrection)
        val flat=ScenePolicy.decide(base,SceneMetrics(15,15,15,100,0,0),PerformanceProfile.BALANCED)
        assertEquals(SceneLighting.FLAT,flat.lighting);assertEquals(base,flat.tuning);assertFalse(flat.needsCorrection)
        val eco=ScenePolicy.decide(PerformanceProfile.ECONOMY.defaults,dim,PerformanceProfile.ECONOMY)
        assertFalse(eco.needsCorrection);assertEquals(37,eco.tuning.confidencePercent)
    }
    @Test fun smallPiecesOnLowLightPlainBackground(){
        val pixels=IntArray(100*100){gray(45)}
        // Four pieces make up <10% of the frame: p10/p90 alone would see a flat scene.
        for(i in 0 until 4)for(y in 0 until 8)for(x in 0 until 8)pixels[(12+i*20+y)*100+25+x]=gray(88)
        val metrics=SceneAnalyzer.measure(pixels,100,100)
        assertTrue(metrics.span<12);assertTrue(metrics.detailSpan>=40)
        val decision=ScenePolicy.decide(base,metrics,PerformanceProfile.BALANCED)
        assertEquals(SceneLighting.DIM,decision.lighting)
        assertEquals(40,decision.tuning.contrast)
        assertEquals(0,SmallCounter.count(pixels,100,100,"Boncuk",base.contrast,base.minArea).size)
        assertEquals(4,SmallCounter.count(pixels,100,100,"Boncuk",decision.tuning.contrast,decision.tuning.minArea).size)
    }
    @Test fun unevenBackgroundKeepsThresholdNoiseFloor(){
        val decision=ScenePolicy.decide(base,SceneMetrics(55,25,100,20,0,35),PerformanceProfile.BALANCED)
        assertEquals(SceneLighting.DIM,decision.lighting)
        assertTrue(decision.tuning.contrast>=base.contrast)
        assertTrue(decision.tuning.contrast<=base.contrast+18)
    }
    @Test fun thresholdsDoNotJumpAndCorrectionHasCooldown(){
        val controller=AdaptiveTuningController()
        val config=DetectionConfig(PerformanceProfile.BALANCED,base,"Boncuk",true)
        assertEquals(base,controller.apply(config,normal,1,true).tuning)
        val first=controller.apply(config,dim,1,true)
        assertEquals(23,first.tuning.confidencePercent);assertEquals(46,first.tuning.contrast)
        assertTrue(controller.allowCorrection(first,true,1000))
        assertFalse(controller.allowCorrection(first,true,1500))
        assertTrue(controller.allowCorrection(first,true,2200))
        val again=controller.apply(config,dim,2,true)
        assertEquals(20,again.tuning.confidencePercent);assertEquals(40,again.tuning.contrast)
        assertTrue(controller.allowCorrection(again,true,2250))
        assertEquals(base,controller.apply(config.copy(adaptive=false),dim,3,true).tuning)
    }
}
