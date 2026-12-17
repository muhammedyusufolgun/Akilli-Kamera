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
    private var frameIndex=0
    /** Both engines may contribute different objects. Merge only overlapping boxes. */
    fun find(frame:Bitmap,threshold:Float,secondary:Boolean=true):List<Finding> {
        require(!frame.isRecycled)
        val primary=liteFind(frame,threshold)
        val other=if(secondary || liteUnavailable || primary.isEmpty())mediaFind(frame,threshold)else emptyList()
        return mergeDetections(primary+other)
    }
    fun findEnhanced(frame:Bitmap,threshold:Float,enhanced:Boolean=true):List<Finding> =
        scan(frame,threshold,if(enhanced)PerformanceProfile.HIGH else PerformanceProfile.ECONOMY,still=enhanced)

    /**
     * Every mode scans the full frame. Balanced rotates through overlapping regions
     * across live frames; High scans center + two corners at a time. Still images use
     * all five tiles. A detected large object no longer prevents further scanning.
     */
    fun scan(frame:Bitmap,threshold:Float,profile:PerformanceProfile,still:Boolean=false):List<Finding>{
        val index=frameIndex;frameIndex=if(frameIndex==Int.MAX_VALUE)0 else frameIndex+1
        val secondary=profile==PerformanceProfile.HIGH ||
            (profile==PerformanceProfile.BALANCED && (still || index%3==0))
        val full=find(frame,threshold,secondary)
        if(profile==PerformanceProfile.ECONOMY || !available)return full
        val regions=when{
            still->ScanRegion.regions
            profile==PerformanceProfile.HIGH->listOf(ScanRegion.regions[0],ScanRegion.regions[1+(index%4)],ScanRegion.regions[1+((index+1)%4)])
            else->listOf(ScanRegion.regions[index%ScanRegion.regions.size])
        }
        val all=full.toMutableList()
        val clippedBoxes=mutableSetOf<Finding>()
        for(region in regions){
            val left=(region.left*frame.width).roundToInt().coerceIn(0,frame.width-1)
            val top=(region.top*frame.height).roundToInt().coerceIn(0,frame.height-1)
            val right=(region.right*frame.width).roundToInt().coerceIn(left+1,frame.width)
            val bottom=(region.bottom*frame.height).roundToInt().coerceIn(top+1,frame.height)
            if(right-left<32 || bottom-top<32)continue
            val crop=Bitmap.createBitmap(frame,left,top,right-left,bottom-top)
            val actual=ScanRegion(left.toFloat()/frame.width,top.toFloat()/frame.height,right.toFloat()/frame.width,bottom.toFloat()/frame.height)
            try{
                val candidates=find(crop,threshold,secondary=false)
                for(candidate in candidates){
                    val mapped=actual.project(candidate)
                    // A clipped crop box should not create a second copy of a known object.
                    val clipped=(region.left>0 && candidate.l<.025f)||(region.top>0 && candidate.t<.025f)||
                        (region.right<1 && candidate.r>.975f)||(region.bottom<1 && candidate.b>.975f)
                    if(clipped && all.any{it.name==mapped.name && intersectionOverSmaller(it,mapped)>.65f})continue
                    if(clipped)clippedBoxes.add(mapped)
                    all.add(mapped)
                }
            }finally{if(crop!==frame)crop.recycle()}
        }
        val merged=mergeDetections(all)
        // A partial tile detection inside a stronger full object is usually a
        // fragment (for example a cat's head classified as a bird). Count the
        // stronger object rather than recording a second false label.
        return merged.filter{box->
            box !in clippedBoxes || merged.none{other->
                other!==box && (other.confidence?:0f)>=(box.confidence?:0f) &&
                    intersectionOverSmaller(other,box)>.80f &&
                    (other.r-other.l)*(other.b-other.t)>(box.r-box.l)*(box.b-box.t)
            }
        }
    }
    override fun close(){lite?.close();detector?.close()}
    companion object {fun create(context:Context)=FrameDetector(context.applicationContext)}
}
