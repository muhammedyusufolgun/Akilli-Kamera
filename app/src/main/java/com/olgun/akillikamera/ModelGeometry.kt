package com.olgun.akillikamera

import kotlin.math.*

/** Letterbox geometry keeps objects at their original aspect ratio in a square detector tensor. */
data class ModelGeometry(val size:Int,val scaledWidth:Int,val scaledHeight:Int,val left:Int,val top:Int){
    fun original(box:Finding):Finding?{
        val l=((box.l*size-left)/scaledWidth).coerceIn(0f,1f)
        val r=((box.r*size-left)/scaledWidth).coerceIn(0f,1f)
        val t=((box.t*size-top)/scaledHeight).coerceIn(0f,1f)
        val b=((box.b*size-top)/scaledHeight).coerceIn(0f,1f)
        return box.copy(l=l,t=t,r=r,b=b).takeIf{r>l && b>t}
    }
    companion object{
        fun of(width:Int,height:Int,size:Int):ModelGeometry{
            require(width>0&&height>0&&size>0)
            val scale=size.toFloat()/max(width,height)
            val w=(width*scale).roundToInt().coerceIn(1,size)
            val h=(height*scale).roundToInt().coerceIn(1,size)
            return ModelGeometry(size,w,h,(size-w)/2,(size-h)/2)
        }
    }
}

/** Overlapping image regions: center and all four corners, not just the center. */
data class ScanRegion(val left:Float,val top:Float,val right:Float,val bottom:Float){
    fun project(box:Finding)=box.copy(
        l=(left+box.l*(right-left)).coerceIn(0f,1f),r=(left+box.r*(right-left)).coerceIn(0f,1f),
        t=(top+box.t*(bottom-top)).coerceIn(0f,1f),b=(top+box.b*(bottom-top)).coerceIn(0f,1f))
    companion object{
        val regions=listOf(ScanRegion(.15f,.15f,.85f,.85f),ScanRegion(0f,0f,.64f,.64f),
            ScanRegion(.36f,0f,1f,.64f),ScanRegion(0f,.36f,.64f,1f),ScanRegion(.36f,.36f,1f,1f))
    }
}

fun List<Finding>.confirmedNames()=filterNot{it.suggestion}.map{it.name}.distinct()
