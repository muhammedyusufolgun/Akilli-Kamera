package com.olgun.akillikamera

import android.content.SharedPreferences
import kotlin.math.roundToInt

/** Stores an independent slider preset per profile; migrates only an explicitly
 * customized v1.6 setting to the previously selected profile. */
class ProfileTuningStore(private val prefs:SharedPreferences){
    private fun prefix(p:PerformanceProfile)="tuning_${p.name}_"
    private fun name(value:String)=value.trim().take(40).ifBlank{"Nesne"}
    init {
        if(!prefs.contains("tuning_schema")){
            val active=PerformanceProfile.from(prefs.getString("performance",null))
            val old=DetectionTuning((prefs.getFloat("confidence",.25f)*100).roundToInt(),prefs.getInt("contrast",50),prefs.getInt("min_area",12)).validated()
            val editor=prefs.edit()
            // All former profiles used the same baseline. If the old sliders
            // weren't customized, use the new profile-specific defaults.
            if(old!=PerformanceProfile.BALANCED.defaults)write(editor,active,old)
            editor.putInt("tuning_schema",1).remove("confidence").remove("contrast").remove("min_area").apply()
        }
    }
    private fun write(editor:SharedPreferences.Editor,p:PerformanceProfile,tuning:DetectionTuning){
        val t=tuning.validated();val key=prefix(p)
        editor.putInt(key+"confidence",t.confidencePercent).putInt(key+"contrast",t.contrast).putInt(key+"min_area",t.minArea)
    }
    fun read(p:PerformanceProfile):DetectionTuning{
        val key=prefix(p);val d=p.defaults
        return DetectionTuning(prefs.getInt(key+"confidence",d.confidencePercent),prefs.getInt(key+"contrast",d.contrast),prefs.getInt(key+"min_area",d.minArea)).validated()
    }
    fun all()=PerformanceProfile.entries.associateWith(::read)
    fun current():DetectionConfig {
        val p=PerformanceProfile.from(prefs.getString("performance",null))
        return DetectionConfig(p,read(p),name(prefs.getString("small_label","Nesne")?:"Nesne"),prefs.getBoolean("adaptive_scene",true))
    }
    fun save(active:PerformanceProfile,label:String,values:Map<PerformanceProfile,DetectionTuning>,adaptive:Boolean=prefs.getBoolean("adaptive_scene",true)):DetectionConfig{
        val editor=prefs.edit().putString("performance",active.name).putString("small_label",name(label)).putBoolean("adaptive_scene",adaptive)
        values.forEach{(p,t)->write(editor,p,t)}
        editor.apply()
        return current()
    }
}
