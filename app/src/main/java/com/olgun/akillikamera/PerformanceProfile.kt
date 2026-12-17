package com.olgun.akillikamera

/** Confidence is a detection threshold, not model accuracy. Smaller values find
 * weaker candidates; they may increase false positives. Small-part area is in
 * the analyzed (resized) image. */
data class DetectionTuning(val confidencePercent:Int,val contrast:Int,val minArea:Int){
    val confidence:Float get()=confidencePercent/100f
    fun validated()=DetectionTuning(confidencePercent.coerceIn(15,90),contrast.coerceIn(10,150),minArea.coerceIn(3,500))
}

/** Target rates are upper bounds; actual speed depends on the device and chosen modes. */
enum class PerformanceProfile(
    val title:String,val intervalMs:Long,val width:Int,val height:Int,val maxObjectCandidates:Int,val maxWindows:Int,
    val enhanced:Boolean,val description:String,val defaults:DetectionTuning,val smallMaxDimension:Int
){
    ECONOMY("Ekonomi",650,640,480,2,1,false,"Daha seyrek analiz; belirgin nesneler ve daha az gürültü.",DetectionTuning(40,65,24),640),
    BALANCED("Dengeli",250,960,720,5,3,true,"Günlük kullanım için hız ve hassasiyet dengesi.",DetectionTuning(25,50,12),800),
    HIGH("Yüksek hassasiyet",120,1280,960,8,7,true,"Küçük ve uzaktaki nesneler için daha ayrıntılı tarama; daha fazla pil kullanabilir.",DetectionTuning(20,35,6),1000);
    companion object {fun from(raw:String?)=entries.firstOrNull{it.name==raw}?:BALANCED}
}

data class DetectionConfig(val profile:PerformanceProfile,val tuning:DetectionTuning,val smallLabel:String,val adaptive:Boolean=true)

/** The edit dialog owns an isolated draft; cancel must never modify stored settings.
 * Each selection preserves the previous profile's slider edits. */
class TuningDraft(initial:PerformanceProfile,settings:Map<PerformanceProfile,DetectionTuning>){
    var selected:PerformanceProfile=initial
        private set
    private val values=PerformanceProfile.entries.associateWith{(settings[it]?:it.defaults).validated()}.toMutableMap()
    fun current()=values.getValue(selected)
    fun select(next:PerformanceProfile,visible:DetectionTuning):DetectionTuning{
        values[selected]=visible.validated()
        selected=next
        return current()
    }
    fun reset():DetectionTuning{values[selected]=selected.defaults;return current()}
    fun snapshot(visible:DetectionTuning):Map<PerformanceProfile,DetectionTuning>{
        values[selected]=visible.validated()
        return values.toMap()
    }
}
