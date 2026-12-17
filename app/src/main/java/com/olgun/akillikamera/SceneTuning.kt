package com.olgun.akillikamera

import kotlin.math.*

/** Compact scene measurements, independent of Android or any camera light sensor.
 * Edge variation is measured in RGB (the small-part counter also uses RGB). */
data class SceneMetrics(val median:Int,val p10:Int,val p90:Int,val darkPercent:Int,val brightPercent:Int,val edgeVariation:Int,val detailSpan:Int=p90-p10){
    val span get()=p90-p10
}
enum class SceneLighting(val title:String){
    NORMAL("Normal"),DIM("Loş"),BRIGHT("Aşırı parlak"),LOW_CONTRAST("Düşük kontrast"),UNEVEN("Değişken zemin"),FLAT("Tekdüze"),MANUAL("Elle")
}
data class SceneDecision(val lighting:SceneLighting,val tuning:DetectionTuning,val gain:Float=1f,val offset:Float=0f){
    val needsCorrection get()=gain>1.02f
}

object SceneAnalyzer {
    private fun percentile(values:IntArray,p:Int):Int {
        val sorted=values.sortedArray()
        return sorted[((sorted.size-1)*p/100).coerceIn(0,sorted.lastIndex)]
    }
    private fun red(c:Int)=c shr 16 and 255
    private fun green(c:Int)=c shr 8 and 255
    private fun blue(c:Int)=c and 255
    fun measure(pixels:IntArray,w:Int,h:Int):SceneMetrics{
        require(w>0 && h>0 && pixels.size==w*h)
        val luminance=IntArray(pixels.size){i->val c=pixels[i];(54*red(c)+183*green(c)+19*blue(c))/256}
        val border=ArrayList<Int>(2*w+2*h)
        for(x in 0 until w){border.add(pixels[x]);if(h>1)border.add(pixels[(h-1)*w+x])}
        for(y in 1 until h-1){border.add(pixels[y*w]);if(w>1)border.add(pixels[y*w+w-1])}
        val r=percentile(border.map(::red).toIntArray(),50)
        val g=percentile(border.map(::green).toIntArray(),50)
        val b=percentile(border.map(::blue).toIntArray(),50)
        val deviations=border.map{c->maxOf(abs(red(c)-r),abs(green(c)-g),abs(blue(c)-b))}.toIntArray()
        val sorted=luminance.sortedArray()
        fun l(p:Int)=sorted[(sorted.lastIndex*p/100).coerceIn(0,sorted.lastIndex)]
        return SceneMetrics(l(50),l(10),l(90),luminance.count{it<35}*100/luminance.size,
            luminance.count{it>245}*100/luminance.size,percentile(deviations,80),l(99)-l(1))
    }
}

/** A deterministic bounded policy. A blank frame must not become a collection
 * of weak guesses. Lowering thresholds on difficult scenes remains optional. */
object ScenePolicy{
    fun decide(base:DetectionTuning,metrics:SceneMetrics,profile:PerformanceProfile,enabled:Boolean=true):SceneDecision{
        if(!enabled)return SceneDecision(SceneLighting.MANUAL,base.validated())
        val condition=when{
            metrics.span<12 && metrics.detailSpan<18 && metrics.edgeVariation<8->SceneLighting.FLAT
            metrics.median<82 && metrics.p90<118->SceneLighting.DIM
            metrics.p10>185 && metrics.brightPercent>=35->SceneLighting.BRIGHT
            metrics.span<48->SceneLighting.LOW_CONTRAST
            metrics.edgeVariation>=28->SceneLighting.UNEVEN
            else->SceneLighting.NORMAL
        }
        val confDelta=when(condition){
            SceneLighting.DIM->if(profile==PerformanceProfile.ECONOMY)-3 else -5
            SceneLighting.LOW_CONTRAST->-3
            SceneLighting.BRIGHT->-2
            SceneLighting.UNEVEN->2
            else->0
        }
        val contrastDelta=when(condition){
            SceneLighting.DIM->-10
            SceneLighting.LOW_CONTRAST->-8
            SceneLighting.BRIGHT->-5
            SceneLighting.UNEVEN->8
            else->0
        }
        // Don't lower the foreground threshold below the estimated background
        // variation where strong shadows/texture would become fake small parts.
        val noiseFloor=if(metrics.edgeVariation>=12)min(base.contrast+18,2*metrics.edgeVariation+6)else 10
        val actual=DetectionTuning(base.confidencePercent+confDelta,
            max(base.contrast+contrastDelta,noiseFloor).coerceIn(max(10,base.contrast-10),min(150,base.contrast+18)),
            base.minArea).validated()
        val gain=when{
            profile==PerformanceProfile.ECONOMY->1f
            condition==SceneLighting.DIM->(135f/max(55,metrics.p90)).coerceIn(1.15f,1.8f)
            condition==SceneLighting.LOW_CONTRAST->1.25f
            else->1f
        }
        val offset=when{
            gain<=1.02f->0f
            condition==SceneLighting.DIM->6f
            else->metrics.median*(1f-gain)
        }
        return SceneDecision(condition,actual,gain,offset)
    }
}

/** Worker-side smoothing; a new source or manual setting resets immediately.
 * A still image is evaluated immediately, while live thresholds move gradually. */
class AdaptiveTuningController{
    private var previous:SceneDecision?=null
    private var previousToken:Int=Int.MIN_VALUE
    private var previousConfig:DetectionConfig?=null
    private var lastCorrectionMs:Long?=null
    fun apply(config:DetectionConfig,metrics:SceneMetrics,token:Int,live:Boolean):SceneDecision{
        val target=ScenePolicy.decide(config.tuning,metrics,config.profile,config.adaptive)
        val old=previous
        val reset=previousToken!=token || previousConfig!=config
        if(reset)lastCorrectionMs=null
        val chosen=if(!live || reset || old==null || !config.adaptive)target else target.copy(tuning=DetectionTuning(
            old.tuning.confidencePercent+(target.tuning.confidencePercent-old.tuning.confidencePercent).coerceIn(-2,2),
            old.tuning.contrast+(target.tuning.contrast-old.tuning.contrast).coerceIn(-4,4),
            target.tuning.minArea).validated())
        previous=chosen;previousToken=token;previousConfig=config
        return chosen
    }
    /** A dark-frame retry costs extra inference. Only one per 1.2 s in live mode;
     * never in Economy, never on flat images, and never when manual mode is selected. */
    fun allowCorrection(decision:SceneDecision,live:Boolean,now:Long):Boolean{
        if(!decision.needsCorrection)return false
        if(!live)return true
        val last=lastCorrectionMs
        if(last!=null && now-last<1200L)return false
        lastCorrectionMs=now
        return true
    }
}
