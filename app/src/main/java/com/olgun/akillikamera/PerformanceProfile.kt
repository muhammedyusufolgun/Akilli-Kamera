package com.olgun.akillikamera

/** Target rates are upper bounds; actual speed depends on the device and selected analyses. */
enum class PerformanceProfile(
    val title:String,val intervalMs:Long,val width:Int,val height:Int,val maxObjectCandidates:Int,val maxWindows:Int,
    val enhanced:Boolean,val description:String
){
    ECONOMY("Ekonomi",650,640,480,2,1,false,"Daha seyrek analiz, düşük çözünürlük"),
    BALANCED("Dengeli",250,960,720,4,2,true,"Günlük kullanım; hız ve doğruluk dengesi"),
    HIGH("Yüksek hassasiyet",120,1280,960,8,3,true,"Daha sık ve ayrıntılı analiz; daha fazla pil kullanabilir");
    companion object {fun from(raw:String?)=entries.firstOrNull{it.name==raw}?:BALANCED}
}
