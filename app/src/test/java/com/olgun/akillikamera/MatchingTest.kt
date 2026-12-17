package com.olgun.akillikamera
import org.junit.Assert.*
import org.junit.Test
class MatchingTest {
    @Test fun exactAndUnknown() {
        val known=Enrollment(name="Örnek",type=Enrollment.FACE,samples=listOf(floatArrayOf(1f,0f,0f)))
        assertEquals("Örnek",Matching.find(floatArrayOf(1f,0f,0f),listOf(known),Enrollment.FACE,.52f,.07f)?.first?.name)
        assertNull(Matching.find(floatArrayOf(0f,0f,1f),listOf(known),Enrollment.FACE,.52f,.07f))
    }
    @Test fun ambiguousNotMatched() {
        val a=Enrollment(name="A",type=Enrollment.OBJECT,samples=listOf(floatArrayOf(1f,0f)))
        val b=Enrollment(name="B",type=Enrollment.OBJECT,samples=listOf(floatArrayOf(1f,0f)))
        assertNull(Matching.find(floatArrayOf(1f,0f),listOf(a,b),Enrollment.OBJECT,.88f,.04f))
    }
}
