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
