package com.olgun.akillikamera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import kotlin.math.*

/** Sampling is tiny; original camera/preview pixels are never modified. */
object SceneBitmap {
    fun measure(frame:Bitmap):SceneMetrics{
        val scale=min(1f,48f/max(frame.width,frame.height))
        val w=max(1,(frame.width*scale).roundToInt());val h=max(1,(frame.height*scale).roundToInt())
        val sample=Bitmap.createScaledBitmap(frame,w,h,true)
        try{
            val pixels=IntArray(w*h);sample.getPixels(pixels,0,w,0,0,w,h)
            return SceneAnalyzer.measure(pixels,w,h)
        }finally{if(sample!==frame)sample.recycle()}
    }
    fun corrected(frame:Bitmap,decision:SceneDecision):Bitmap{
        require(decision.needsCorrection)
        // An independent detector-only image; limit temporary buffer size.
        val scale=min(1f,960f/max(frame.width,frame.height))
        val w=max(1,(frame.width*scale).roundToInt());val h=max(1,(frame.height*scale).roundToInt())
        val out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val gain=decision.gain;val offset=decision.offset
        val paint=Paint(Paint.FILTER_BITMAP_FLAG).apply{
            colorFilter=ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                gain,0f,0f,0f,offset,0f,gain,0f,0f,offset,0f,0f,gain,0f,offset,0f,0f,0f,1f,0f)))
        }
        Canvas(out).drawBitmap(frame,null,android.graphics.Rect(0,0,w,h),paint)
        return out
    }
}
