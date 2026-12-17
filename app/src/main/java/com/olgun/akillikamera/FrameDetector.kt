package com.olgun.akillikamera

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import kotlin.math.*

/** Independent local inference paths. The UI bitmap is never owned by the model. */
class FrameDetector private constructor(private val context:Context) : AutoCloseable {
    private var lite:LiteObjectDetector?=null
    private var detector:ObjectDetector?=null
    private var liteUnavailable=false
    private var mediaUnavailable=false
    private fun liteFind(frame:Bitmap,threshold:Float):List<Finding> {
        if(liteUnavailable)return emptyList()
        return try {
            (lite?:LiteObjectDetector(context).also{lite=it}).find(frame,threshold)
        } catch(e:Exception){liteUnavailable=true;Log.w("AkilliKamera","LiteRT nesne motoru",e);emptyList()}
          catch(e:LinkageError){liteUnavailable=true;Log.w("AkilliKamera","LiteRT kütüphanesi",e);emptyList()}
    }
    private fun mediaFind(frame:Bitmap,threshold:Float):List<Finding> {
        if(mediaUnavailable)return emptyList()
        try {
            val engine=detector?:ObjectDetector.createFromOptions(context,ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("efficientdet_lite0.tflite").build())
                .setRunningMode(RunningMode.IMAGE).setScoreThreshold(.15f).setMaxResults(100).build()).also{detector=it}
            val copy=checkNotNull(frame.copy(Bitmap.Config.ARGB_8888,false))
            try {
                val input=BitmapImageBuilder(copy).build()
                try {
                    return engine.detect(input).detections().mapNotNull{ detection->
                        val category=detection.categories().firstOrNull()?:return@mapNotNull null
                        val name=category.categoryName()
                        if(category.score()<threshold || name.isBlank() || name=="???")return@mapNotNull null
                        val box=detection.boundingBox()
                        Finding(TurkishLabels.translate(name),category.score(),(box.left/frame.width).coerceIn(0f,1f),(box.top/frame.height).coerceIn(0f,1f),
                            (box.right/frame.width).coerceIn(0f,1f),(box.bottom/frame.height).coerceIn(0f,1f)).takeIf{it.r>it.l && it.b>it.t}
                    }
                }finally{input.close()}
            }finally{if(!copy.isRecycled)copy.recycle()}
        }catch(e:Exception){mediaUnavailable=true;Log.w("AkilliKamera","MediaPipe nesne motoru",e);return emptyList()}
         catch(e:LinkageError){mediaUnavailable=true;Log.w("AkilliKamera","MediaPipe kütüphanesi",e);return emptyList()}
    }
    val available get()=!(liteUnavailable && mediaUnavailable)
    fun find(frame:Bitmap,threshold:Float,secondary:Boolean=true):List<Finding> {
        require(!frame.isRecycled)
        val primary=liteFind(frame,threshold)
        if(primary.any{it.name!="İnsan"} || (!secondary && !liteUnavailable))return primary
        val other=mediaFind(frame,threshold)
        return mergeDetections(primary+other)
    }
    fun findEnhanced(frame:Bitmap,threshold:Float,enhanced:Boolean=true):List<Finding> {
        val full=find(frame,threshold,enhanced)
        if(!enhanced)return full
        // An empty scene or a visible person must not prevent a smaller centered
        // object from being detected. Re-run on a magnified center region.
        if(full.any{it.name!="İnsan"})return full
        val left=(frame.width*.15f).roundToInt();val top=(frame.height*.15f).roundToInt()
        val width=(frame.width*.7f).roundToInt().coerceAtMost(frame.width-left)
        val height=(frame.height*.7f).roundToInt().coerceAtMost(frame.height-top)
        if(width<32 || height<32)return full
        val crop=Bitmap.createBitmap(frame,left,top,width,height)
        try{
            val l=left.toFloat()/frame.width;val t=top.toFloat()/frame.height
            val w=width.toFloat()/frame.width;val h=height.toFloat()/frame.height
            val zoomed=find(crop,threshold).filter{it.name!="İnsan"}.map{it.copy(l=l+it.l*w,t=t+it.t*h,r=l+it.r*w,b=t+it.b*h)}
            return mergeDetections(full+zoomed)
        }finally{if(crop!==frame)crop.recycle()}
    }
    override fun close(){lite?.close();detector?.close()}
    companion object {fun create(context:Context)=FrameDetector(context.applicationContext)}
}
