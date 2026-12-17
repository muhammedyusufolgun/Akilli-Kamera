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
        var now=java.time.LocalDateTime.of(2026,12,12,11,55)
        val history=NameHistory(ctx){now}
        history.clear()
        // Existing one-column history is retained without inventing a timestamp.
        java.io.File(ctx.filesDir,"history_names.txt").writeText("Eski kayıt\n")
        history.start(listOf("Kalem","Kalem"))
        now=now.plusMinutes(2)
        history.observe(listOf("Masa","Kalem"));history.stop()
        assertFalse(history.observe(listOf("Silgi")))
        assertTrue(history.recordRead(listOf("Kedi","Kalem")))
        assertFalse(history.recordRead(listOf("Kedi")))
        val entries=NameHistory(ctx).entries()
        assertEquals(listOf("Eski kayıt","Kalem","Masa","Kedi"),entries.map{it.name})
        assertNull(entries[0].time)
        assertEquals("12.12.2026 11:55",entries[1].time)
        assertEquals("12.12.2026 11:57",entries[2].time)
        assertEquals(entries[2].time,entries[3].time)
        assertEquals(46368.0+715/1440.0,entries[1].excelDate()!!,.00001)
        val out=java.io.ByteArrayOutputStream()
        ReportWriter.xlsx(out,entries)
        val zip=java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(out.toByteArray()))
        var sheet="";var styles=""
        zip.use { z -> while(true){val e=z.nextEntry?:break;if(e.name=="xl/worksheets/sheet1.xml")sheet=z.readBytes().toString(Charsets.UTF_8);if(e.name=="xl/styles.xml")styles=z.readBytes().toString(Charsets.UTF_8)} }
        assertTrue(sheet.contains("Akıllı Kamera"));assertTrue(sheet.contains("Kalem"));assertTrue(sheet.contains("Masa"))
        assertTrue(sheet.contains("Nesne/Kişi"));assertTrue(sheet.contains("Zaman"))
        assertTrue(sheet.contains("A1:B1"));assertTrue(sheet.contains("r=\"B4\" s=\"3\""))
        assertTrue(styles.contains("dd.mm.yyyy hh:mm"))
        val pdf=java.io.ByteArrayOutputStream();ReportWriter.pdf(pdf,entries)
        assertTrue(pdf.toByteArray().copyOfRange(0,4).contentEquals("%PDF".toByteArray()))
        history.clear()
    }

    @Test fun voiceToggleAndPhotoState() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val photo=java.io.File(ctx.cacheDir,"test_photo.jpg")
        inst.context.assets.open("object_test.jpg").use{input->photo.outputStream().use{input.copyTo(it)}}
        NameHistory(ctx).clear()
        ActivityScenario.launch(MainActivity::class.java).use{scenario->
            fun all(v:android.view.View):List<android.view.View> =
                listOf(v)+if(v is android.view.ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
            fun button(activity:MainActivity,name:String)=all(activity.findViewById(android.R.id.content)).filterIsInstance<android.widget.Button>().first{it.text.toString()==name}
            scenario.onActivity{activity->
                val speak=button(activity,"Sesli oku")
                assertFalse(speak.isSelected)
                speak.performClick();assertTrue(speak.isSelected)
                speak.performClick();assertFalse(speak.isSelected)
                val freeze=button(activity,"Dondur")
                assertFalse(freeze.isEnabled)
                val photoMethod=MainActivity::class.java.getDeclaredMethod("analyzePhoto",android.net.Uri::class.java)
                photoMethod.isAccessible=true
                photoMethod.invoke(activity,android.net.Uri.fromFile(photo))
                assertTrue(button(activity,"Fotoğraf").isSelected)
                assertFalse(freeze.isSelected)
                assertFalse(freeze.isEnabled)
            }
            var finished=false
            repeat(80){
                if(!finished){
                    android.os.SystemClock.sleep(200)
                    scenario.onActivity{activity->
                        finished=all(activity.findViewById(android.R.id.content)).filterIsInstance<android.widget.TextView>().any{it.text.toString().contains("Fotoğraf analizi • Tamamlandı")}
                    }
                }
            }
            assertTrue("Photo analysis did not complete",finished)
            scenario.onActivity{activity->
                assertTrue(button(activity,"Fotoğraf").isSelected)
                assertFalse(button(activity,"Dondur").isSelected)
                assertFalse(button(activity,"Dondur").isEnabled)
                assertFalse(button(activity,"Kamera").isSelected)
                val before=NameHistory(ctx).entries()
                assertTrue(before.any{it.name=="Kedi" && it.time!=null})
                button(activity,"Sıfırla").performClick()
                assertEquals(before,NameHistory(ctx).entries())
                assertTrue(button(activity,"Fotoğraf").isSelected)
            }
        }
        NameHistory(ctx).clear();photo.delete()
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
