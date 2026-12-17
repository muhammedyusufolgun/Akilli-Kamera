package com.olgun.akillikamera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.DataType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.File
import kotlin.math.*

/** The packaged EfficientDet model with built-in bounding-box decoding and NMS.
 * Runs in the independent LiteRT interpreter, including on the x86 emulator.
 */
class LiteObjectDetector(context:Context):AutoCloseable {
    private val asset="efficientdet_nms.tflite"
    private val file=VerifiedAssets.copy(context,asset,File(context.cacheDir,asset))
    // TFLite embeds a ZIP after its FlatBuffer; Android ZipFile rejects a prefixed archive.
    // Exact labels from the distributed model are bundled as a separate plain asset.
    private val labels=context.assets.open("coco_labels.txt").bufferedReader().use{it.readLines()}
    private val engine=Interpreter(file,Interpreter.Options().setNumThreads(4)).also{it.allocateTensors()}
    private val size=engine.getInputTensor(0).shape()[1]
    private val index=(0 until engine.outputTensorCount).associateBy{engine.getOutputTensor(it).name().substringAfterLast(':')}
    private val boxIndex=checkNotNull(index["3"])
    private val categoryIndex=checkNotNull(index["2"])
    private val scoreIndex=checkNotNull(index["1"])
    private val countIndex=checkNotNull(index["0"])
    private val maxResults=engine.getOutputTensor(boxIndex).shape()[1]
    private val input=ByteBuffer.allocateDirect(size*size*3).order(ByteOrder.nativeOrder())
    private val pixels=IntArray(size*size)
    private val tensorBitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
    private val tensorCanvas=Canvas(tensorBitmap)
    private val tensorPaint=Paint(Paint.FILTER_BITMAP_FLAG)
    private val boxes=Array(1){Array(maxResults){FloatArray(4)}}
    private val categories=Array(1){FloatArray(maxResults)}
    private val scores=Array(1){FloatArray(maxResults)}
    private val count=FloatArray(1)
    init{
        check(engine.getInputTensor(0).dataType()==DataType.UINT8)
        check(engine.getOutputTensor(boxIndex).shape().contentEquals(intArrayOf(1,maxResults,4)))
    }
    fun find(frame:Bitmap,threshold:Float):List<Finding>{
        val geometry=ModelGeometry.of(frame.width,frame.height,size)
        tensorCanvas.drawColor(Color.BLACK)
        tensorCanvas.drawBitmap(frame,null,Rect(geometry.left,geometry.top,geometry.left+geometry.scaledWidth,geometry.top+geometry.scaledHeight),tensorPaint)
        tensorBitmap.getPixels(pixels,0,size,0,0,size,size)
        input.rewind()
        for(c in pixels){input.put((c shr 16 and 255).toByte());input.put((c shr 8 and 255).toByte());input.put((c and 255).toByte())}
        input.rewind()
        engine.runForMultipleInputsOutputs(arrayOf<Any>(input),hashMapOf<Int,Any>(boxIndex to boxes,categoryIndex to categories,scoreIndex to scores,countIndex to count))
        return (0 until count[0].roundToInt().coerceIn(0,maxResults)).mapNotNull{i->
            val score=scores[0][i]
            val label=labels.getOrNull(categories[0][i].roundToInt())?.trim().orEmpty()
            if(!score.isFinite() || score<threshold || label.isBlank() || label=="???")return@mapNotNull null
            val b=boxes[0][i]
            if(!b.all{it.isFinite()})return@mapNotNull null
            val f=Finding(TurkishLabels.translate(label),score,b[1].coerceIn(0f,1f),b[0].coerceIn(0f,1f),b[3].coerceIn(0f,1f),b[2].coerceIn(0f,1f))
            geometry.original(f)
        }
    }
    override fun close(){engine.close();tensorBitmap.recycle()}
}
