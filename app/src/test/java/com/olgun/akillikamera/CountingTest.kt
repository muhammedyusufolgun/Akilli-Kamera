package com.olgun.akillikamera

import org.junit.Assert.*
import org.junit.Test

class CountingTest {
    private fun car(x: Float) = Finding("Araba",.9f,x-.02f,.2f,x+.02f,.4f)
    @Test fun crossesOnceAndReturns() {
        val counter = CrossingCounter()
        counter.update(listOf(car(.3f)),0,.5f)
        counter.update(listOf(car(.48f)),100,.5f)
        counter.update(listOf(car(.61f)),200,.5f)
        repeat(5) { counter.update(listOf(car(.62f)),300L+it*100,.5f) }
        assertEquals(Passage(1,0),counter.snapshot()["Araba"])
        counter.update(listOf(car(.49f)),900,.5f)
        counter.update(listOf(car(.4f)),1000,.5f)
        assertEquals(Passage(1,1),counter.snapshot()["Araba"])
    }
    @Test fun lineJitterAndBriefOcclusion(){
        val counter=CrossingCounter()
        counter.update(listOf(car(.30f)),0,.5f)
        repeat(8){counter.update(listOf(car(if(it%2==0).48f else .52f)),100L+it*100,.5f)}
        assertTrue(counter.snapshot().isEmpty())
        counter.update(emptyList(),950,.5f)
        counter.update(listOf(car(.62f)),1100,.5f)
        repeat(5){counter.update(listOf(car(.63f)),1200L+it*150,.5f)}
        assertEquals(Passage(1,0),counter.snapshot()["Araba"])
    }
    @Test fun geometryPreservesWideAndTallImages(){
        val wide=ModelGeometry.of(1280,640,320)
        assertEquals(160,wide.scaledHeight);assertEquals(80,wide.top)
        val f=Finding("Kedi",.8f,.1f,.30f,.3f,.60f)
        val box=wide.original(f)!!
        assertEquals(.10f,box.t,.0001f);assertEquals(.70f,box.b,.0001f)
        val tall=ModelGeometry.of(640,1280,320)
        assertEquals(80,tall.left)
        assertNull(tall.original(Finding("Hata",.8f,0f,0f,.2f,.3f)))
        val right=ScanRegion.regions.last().project(Finding("Kedi",.9f,0f,0f,1f,1f))
        assertEquals(.36f,right.l,.0001f);assertEquals(1f,right.r,.0001f)
    }

    @Test fun mergesDuplicateDetectionsButKeepsSeparateObjects(){
        val left=Finding("Kedi",.9f,.05f,.1f,.4f,.9f)
        val nested=Finding("Kedi",.7f,.10f,.18f,.38f,.85f)
        val right=Finding("Kedi",.8f,.57f,.2f,.88f,.8f)
        assertEquals(2,mergeDetections(listOf(left,nested,right)).size)
        val competing=Finding("Köpek",.7f,.09f,.32f,.41f,.9f)
        val tiny=Finding("Telefon",.8f,.18f,.3f,.23f,.38f)
        assertEquals(listOf("Kedi","Kedi","Telefon"),mergeDetections(listOf(left,right,competing,tiny)).map{it.name})
        assertEquals(listOf("Kedi"),listOf(left,right,Finding("Tahmin",.8f,0f,0f,1f,1f,true)).confirmedNames())
    }
    @Test fun countsSeparatePieces() {
        val p = IntArray(100*100) { -1 }
        for (i in 0 until 27) {
            val x = 3+(i%9)*10; val y = 3+(i/9)*15
            for (dy in 0..4) for (dx in 0..4) p[(y+dy)*100+x+dx] = 0xff232323.toInt()
        }
        assertEquals(27,SmallCounter.count(p,100,100,"Boncuk",50,8).size)
    }
    @Test fun noForeground() {
        assertTrue(SmallCounter.count(IntArray(100){-1},10,10,"Nesne",50,3).isEmpty())
    }
}
