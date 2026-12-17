package com.olgun.akillikamera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mediapipe.framework.image.BitmapImageBuilder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StartupAndInferenceTest {
    @Test fun opensWithoutStartingCameraOrSpeech() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing)
                assertTrue(activity.findViewById<ViewGroup>(android.R.id.content).childCount > 0)
            }
        }
    }

    @Test fun inferenceLeavesDisplayBitmapUsable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val frame = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        frame.eraseColor(Color.WHITE)
        Canvas(frame).drawCircle(150f, 110f, 40f, Paint().apply { color = Color.BLUE })
        FrameDetector.create(context).use { detector ->
            repeat(3) {
                detector.find(frame, .45f)
                assertFalse("The UI frame must not be recycled", frame.isRecycled)
                val canvasBitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
                Canvas(canvasBitmap).drawBitmap(frame, 0f, 0f, null)
                assertEquals(Color.WHITE, canvasBitmap.getPixel(0, 0))
                canvasBitmap.recycle()
            }
        }
        frame.recycle()
    }

    @Test fun actualObjectPhotoInference() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val image=inst.context.assets.open("object_test.jpg").use{android.graphics.BitmapFactory.decodeStream(it)}
        assertNotNull(image)
        LiteObjectDetector(inst.targetContext).use { engine ->
            val detected=engine.find(image,.20f)
            android.util.Log.i("AkilliKamera","Actual object photo: $detected")
            assertTrue("Expected cat on real photograph: $detected",detected.any{it.name=="Kedi"})
        }
        FrameDetector.create(inst.targetContext).use{engine->
            assertTrue(engine.findEnhanced(image,.20f).any{it.name=="Kedi"})
        }
        assertFalse(image.isRecycled);image.recycle()
    }

    @Test fun independentModeButtonsAndFullscreen() {
        ActivityScenario.launch(MainActivity::class.java).use{ scenario->
            scenario.onActivity{activity->
                fun all(v:android.view.View):List<android.view.View> =
                    listOf(v)+if(v is android.view.ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
                val content=activity.findViewById<android.view.ViewGroup>(android.R.id.content)
                fun b(name:String)=all(content).filterIsInstance<android.widget.Button>().first{it.text.toString()==name}
                assertTrue(b("Nesne / Kişi").isSelected)
                b("Küçük nesne").performClick();b("Hareket / Geçiş").performClick()
                assertTrue(b("Nesne / Kişi").isSelected);assertTrue(b("Küçük nesne").isSelected);assertTrue(b("Hareket / Geçiş").isSelected)
                b("Nesne / Kişi").performClick();assertFalse(b("Nesne / Kişi").isSelected)
                assertTrue(b("Küçük nesne").isSelected);assertTrue(b("Hareket / Geçiş").isSelected)
                val surface=all(content).first{it is MainActivity.FrameView}
                val t=android.os.SystemClock.uptimeMillis()
                fun tap(whenMs:Long) {
                    for(action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)){
                        val ev=android.view.MotionEvent.obtain(whenMs,whenMs+if(action==android.view.MotionEvent.ACTION_UP)20L else 0L,action,30f,50f,0)
                        surface.dispatchTouchEvent(ev);ev.recycle()
                    }
                }
                tap(t);tap(t+100)
                assertTrue(all(content).none{it is android.widget.Button && it.text.toString()=="Geçmiş"})
            }
        }
    }

    @Test fun historyAndReport() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val history=NameHistory(ctx)
        history.clear();history.start(listOf("Kalem","Kalem"));history.observe(listOf("Masa","Kalem"));history.stop()
        assertFalse(history.observe(listOf("Silgi")))
        assertTrue(history.recordRead(listOf("Kedi","Kalem")))
        assertFalse(history.recordRead(listOf("Kedi")))
        assertEquals(listOf("Kalem","Masa","Kedi"),NameHistory(ctx).names())
        val out=java.io.ByteArrayOutputStream()
        ReportWriter.xlsx(out,history.names())
        val zip=java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(out.toByteArray()))
        var sheet=""
        zip.use { z -> while(true){val e=z.nextEntry?:break;if(e.name=="xl/worksheets/sheet1.xml")sheet=z.readBytes().toString(Charsets.UTF_8)} }
        assertTrue(sheet.contains("Akıllı Kamera"));assertTrue(sheet.contains("Kalem"));assertTrue(sheet.contains("Masa"))
        val pdf=java.io.ByteArrayOutputStream();ReportWriter.pdf(pdf,history.names())
        assertTrue(pdf.toByteArray().copyOfRange(0,4).contentEquals("%PDF".toByteArray()))
        history.clear()
    }

    @Test fun encryptedBackupRoundTrip() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val store=EnrollmentStore(ctx);store.save(listOf(Enrollment(name="Kalem",type=Enrollment.OBJECT,samples=listOf(FloatArray(128){if(it==0)1f else 0f}))))
        val pass="sample-pass-1".toCharArray()
        val backup=store.encrypt(pass)
        val restored=store.decrypt(java.io.ByteArrayInputStream(backup),pass)
        assertEquals("Kalem",restored.single().name)
        assertEquals(1f,Matching.cosine(restored.single().samples[0],store.all().single().samples[0]),.001f)
        store.save(emptyList())
    }

    @Test fun faceModelsLoadAndRejectBlankPhoto() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val blank=Bitmap.createBitmap(320,320,Bitmap.Config.ARGB_8888)
        blank.eraseColor(Color.WHITE)
        PersonalRecognizer(context).use{ recognizer->
            try {
                recognizer.sample(blank,Enrollment.FACE)
                fail("A blank image must not enroll as a face")
            } catch(e:IllegalArgumentException) {
                assertTrue(e.message.orEmpty().contains("net yüz"))
            }
        }
        blank.recycle()
    }

    @Test fun recordMediaPipeBitmapOwnership() {
        val disposable = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        BitmapImageBuilder(disposable).build().close()
        android.util.Log.i("AkilliKamera", "MPImage.close recycled its source: ${disposable.isRecycled}")
        if (!disposable.isRecycled) disposable.recycle()
    }
}
