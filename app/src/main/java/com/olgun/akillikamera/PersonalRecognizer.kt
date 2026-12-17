package com.olgun.akillikamera

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imageembedder.ImageEmbedder
import com.google.mediapipe.tasks.vision.imageclassifier.ImageClassifier
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
import org.opencv.objdetect.FaceRecognizerSF
import java.io.File
import kotlin.math.*

/** All inference is local; only explicitly enrolled reference vectors are compared. */
class PersonalRecognizer(private val context:Context):AutoCloseable {
    private var faceDetector:FaceDetectorYN?=null
    private var faceRecognizer:FaceRecognizerSF?=null
    private var embedder:ImageEmbedder?=null
    private var classifier:ImageClassifier?=null
    private fun assetFile(asset:String):String {
        val file=File(context.filesDir,asset)
        if(!file.exists() || file.length()<10000) {
            val tmp=File(context.filesDir,asset+".tmp")
            context.assets.open(asset).use{input->tmp.outputStream().use{input.copyTo(it)}}
            check(tmp.renameTo(file))
        }
        return file.absolutePath
    }
    private fun faceSetup(){
        if(faceDetector!=null && faceRecognizer!=null)return
        check(OpenCVLoader.initLocal()){"Yüz tanıma kütüphanesi yüklenemedi"}
        faceDetector=FaceDetectorYN.create(assetFile("yunet.onnx"),"",Size(320.0,320.0),.85f,.3f,150)
        faceRecognizer=FaceRecognizerSF.create(assetFile("sface.onnx"),"")
    }
    data class Face(val box:Finding,val vector:FloatArray)
    private fun faces(frame:Bitmap):List<Face> {
        faceSetup()
        val resize=min(1f,640f/max(frame.width,frame.height))
        val bmp=Bitmap.createScaledBitmap(frame,max(1,(frame.width*resize).roundToInt()),max(1,(frame.height*resize).roundToInt()),true)
        val rgba=Mat();val bgr=Mat();val detections=Mat()
        try {
            Utils.bitmapToMat(bmp,rgba);Imgproc.cvtColor(rgba,bgr,Imgproc.COLOR_RGBA2BGR)
            val detector=checkNotNull(faceDetector);val recognizer=checkNotNull(faceRecognizer)
            detector.setInputSize(Size(bgr.cols().toDouble(),bgr.rows().toDouble()));detector.detect(bgr,detections)
            val result=mutableListOf<Face>()
            for(i in 0 until min(8,detections.rows())) {
                val row=detections.row(i);val aligned=Mat();val feature=Mat()
                try {
                    val v=FloatArray(15);row.get(0,0,v)
                    if(v[2]<35 || v[3]<35)continue
                    recognizer.alignCrop(bgr,row,aligned);recognizer.feature(aligned,feature)
                    val vector=FloatArray((feature.total()*feature.channels()).toInt());feature.get(0,0,vector)
                    val w=bgr.cols().toFloat();val h=bgr.rows().toFloat()
                    result.add(Face(Finding("İnsan",v[14],(v[0]/w).coerceIn(0f,1f),(v[1]/h).coerceIn(0f,1f),((v[0]+v[2])/w).coerceIn(0f,1f),((v[1]+v[3])/h).coerceIn(0f,1f)),vector))
                }finally{row.release();aligned.release();feature.release()}
            }
            return result
        }finally{detections.release();rgba.release();bgr.release();if(bmp!==frame)bmp.recycle()}
    }
    private fun crop(frame:Bitmap,box:Finding):Bitmap {
        val l=(box.l*frame.width).toInt().coerceIn(0,frame.width-1)
        val t=(box.t*frame.height).toInt().coerceIn(0,frame.height-1)
        val r=(box.r*frame.width).toInt().coerceIn(l+1,frame.width)
        val b=(box.b*frame.height).toInt().coerceIn(t+1,frame.height)
        val part=Bitmap.createBitmap(frame,l,t,r-l,b-t)
        val copy=checkNotNull(part.copy(Bitmap.Config.ARGB_8888,false))
        if(part!==frame)part.recycle()
        return copy
    }
    private val center=Finding("",null,.12f,.12f,.88f,.88f)
    private fun vector(frame:Bitmap,box:Finding):FloatArray {
        val engine=embedder?:ImageEmbedder.createFromOptions(context,
            ImageEmbedder.ImageEmbedderOptions.builder().setBaseOptions(BaseOptions.builder().setModelAssetPath("mobilenet_v3_small.tflite").build())
                .setRunningMode(RunningMode.IMAGE).setL2Normalize(true).setQuantize(false).build()).also{embedder=it}
        val bmp=crop(frame,box)
        try {
            val image=BitmapImageBuilder(bmp).build()
            try { return engine.embed(image).embeddingResult().embeddings().first().floatEmbedding().copyOf() }
            finally{image.close()}
        }finally{if(!bmp.isRecycled)bmp.recycle()}
    }
    fun sample(frame:Bitmap,type:String,detected:List<Finding> = emptyList()):FloatArray {
        if(type==Enrollment.FACE) {
            val all=faces(frame)
            require(all.size==1){"Tam olarak bir net yüz görünmeli. Yakından ve iyi ışıkta tekrar deneyin."}
            return all.first().vector
        }
        // Registration instructions require one close-up object, centered.
        val focus=detected.filter{ it.name!="İnsan" && it.l<.5f && it.r>.5f && it.t<.5f && it.b>.5f }.maxByOrNull{it.confidence?:0f}?:center
        return vector(frame,focus)
    }
    /** A classification fallback suggests a prominent single category; it is not a count. */
    fun classify(frame:Bitmap,min:Float):Finding? {
        val engine=classifier?:ImageClassifier.createFromOptions(context,
            ImageClassifier.ImageClassifierOptions.builder().setBaseOptions(BaseOptions.builder().setModelAssetPath("efficientnet_lite0.tflite").build())
                .setRunningMode(RunningMode.IMAGE).setMaxResults(1).setScoreThreshold(max(.35f,min)).build()).also{classifier=it}
        val bmp=crop(frame,center)
        try {
            val image=BitmapImageBuilder(bmp).build()
            try {
                val category=engine.classify(image).classificationResult().classifications().firstOrNull()?.categories()?.firstOrNull()?:return null
                if(category.score()<max(.35f,min))return null
                val name=TurkishLabels.translate(category.categoryName())
                return center.copy(name=name,confidence=category.score())
            }finally{image.close()}
        }finally{if(!bmp.isRecycled)bmp.recycle()}
    }
    fun match(frame:Bitmap,found:List<Finding>,entries:List<Enrollment>):List<Finding> {
        if(entries.isEmpty())return found
        val result=found.toMutableList()
        if(entries.any{it.type==Enrollment.FACE}) try {
            for(face in faces(frame)){
                val known=Matching.find(face.vector,entries,Enrollment.FACE,.52f,.07f)?:continue
                // Replace the encompassing generic person rather than count someone twice.
                val n=result.indices.filter { i->result[i].name=="İnsan" && face.box.x in result[i].l..result[i].r && face.box.y in result[i].t..result[i].b }
                    .minByOrNull{(result[it].r-result[it].l)*(result[it].b-result[it].t)}
                if(n!=null) result[n]=result[n].copy(name=known.first.name,confidence=known.second)
                else result.add(face.box.copy(name=known.first.name,confidence=known.second))
            }
        }
        catch(e:Exception){android.util.Log.w("AkilliKamera","Kişi eşleştirme",e)}
        catch(e:LinkageError){android.util.Log.w("AkilliKamera","Kişi motoru",e)}
        val objects=entries.filter{it.type==Enrollment.OBJECT}
        if(objects.isNotEmpty()) try {
            val candidates=result.indices.filter{ result[it].name!="İnsan" && entries.none{e->e.type==Enrollment.FACE && e.name==result[it].name} }.take(8)
            for(i in candidates) {
                val box=result[i]
                val known=Matching.find(vector(frame,box),objects,Enrollment.OBJECT,.79f,.04f)?:continue
                result[i]=box.copy(name=known.first.name,confidence=known.second)
            }
            // Unknown objects need not belong to COCO. Try centered regions even
            // when another object or an enrolled face is present.
            val windows=listOf(center,Finding("",null,.24f,.24f,.76f,.76f),Finding("",null,0f,0f,1f,1f))
            val best=windows.mapNotNull { window ->
                // Avoid treating an overlapping known face as an enrolled object.
                if(result.any{ r-> (r.name=="İnsan" || entries.any{it.type==Enrollment.FACE && it.name==r.name}) && overlap(r,window)>.45f }) null
                else Matching.find(vector(frame,window),objects,Enrollment.OBJECT,.82f,.05f)?.let{Triple(window,it.first,it.second)}
            }.maxByOrNull{it.third}
            if(best!=null){
                val (window,entry,score)=best
                val existing=result.indexOfFirst{it.name==entry.name && overlap(it,window)>.25f}
                if(existing<0){
                    val overlapping=result.indices.filter{i->
                        val r=result[i]
                        r.name!="İnsan" && entries.none{e->e.type==Enrollment.FACE && e.name==r.name} && overlap(r,window)>.45f
                    }.maxByOrNull{overlap(result[it],window)}
                    if(overlapping!=null)result[overlapping]=result[overlapping].copy(name=entry.name,confidence=score)
                    else if(result.none{overlap(it,window)>.45f})result.add(window.copy(name=entry.name,confidence=score))
                }
            }
        } catch(e:Exception){android.util.Log.w("AkilliKamera","Özel nesne eşleştirme",e)}
          catch(e:LinkageError){android.util.Log.w("AkilliKamera","Özel nesne motoru",e)}
        return result
    }
    override fun close(){embedder?.close(); classifier?.close();embedder=null; classifier=null;faceDetector=null;faceRecognizer=null}
}
