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

    @Test fun twoRealObjectsInWideImage(){
        val inst=InstrumentationRegistry.getInstrumentation()
        val image=inst.context.assets.open("object_test.jpg").use{android.graphics.BitmapFactory.decodeStream(it)}
        // The same real photograph is placed at two distinct sizes/positions.
        val wide=Bitmap.createBitmap(900,400,Bitmap.Config.ARGB_8888)
        Canvas(wide).apply{
            drawColor(Color.WHITE)
            drawBitmap(image,null,android.graphics.Rect(0,0,400,400),Paint(Paint.FILTER_BITMAP_FLAG))
            drawBitmap(image,null,android.graphics.Rect(605,75,880,350),Paint(Paint.FILTER_BITMAP_FLAG))
        }
        FrameDetector.create(inst.targetContext).use{engine->
            val found=engine.scan(wide,.20f,PerformanceProfile.HIGH,still=true)
            android.util.Log.i("AkilliKamera","Wide photo results: $found")
            assertTrue("Left real cat missing: $found",found.any{it.name=="Kedi" && it.x<.48f})
            assertTrue("Right real cat missing: $found",found.any{it.name=="Kedi" && it.x>.62f})
            assertEquals("Tile fragments must not become extra objects: $found",2,found.size)
            assertTrue(found.all{it.name=="Kedi"})
        }
        assertFalse(wide.isRecycled);image.recycle();wide.recycle()
    }

    @Test fun liveCameraPublishesFrame(){
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        org.junit.Assume.assumeTrue(ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY))
        inst.uiAutomation.grantRuntimePermission(ctx.packageName,android.Manifest.permission.CAMERA)
        ActivityScenario.launch(MainActivity::class.java).use{scenario->
            fun all(v:android.view.View):List<android.view.View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
            scenario.onActivity{activity->
                all(activity.findViewById(android.R.id.content)).filterIsInstance<android.widget.Button>().first{it.text.toString()=="Kamera"}.performClick()
            }
            var ready=false
            var detail=""
            repeat(120){
                if(!ready){
                    android.os.SystemClock.sleep(250)
                    scenario.onActivity{activity->
                        val field=MainActivity::class.java.getDeclaredField("lastFrame");field.isAccessible=true
                        val bitmap=field.get(activity) as? Bitmap
                        ready=bitmap!=null && !bitmap.isRecycled && bitmap.width>0 && bitmap.height>0
                        detail=all(activity.findViewById(android.R.id.content)).filterIsInstance<android.widget.TextView>().joinToString(" | "){it.text.toString()}
                    }
                }
            }
            assertTrue("Camera did not publish a valid image: $detail",ready)
        }
    }

    @Test fun historyMenuHasNoStatistics(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        NameHistory(ctx).clear()
        ActivityScenario.launch(MainActivity::class.java).use{scenario->
            scenario.onActivity{activity->
                val show=MainActivity::class.java.getDeclaredMethod("showHistory");show.isAccessible=true;show.invoke(activity)
                val field=MainActivity::class.java.getDeclaredField("historyDialog");field.isAccessible=true
                val dialog=field.get(activity) as android.app.AlertDialog
                fun all(v:android.view.View):List<android.view.View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
                val labels=all(dialog.window!!.decorView).filterIsInstance<android.widget.TextView>().map{it.text.toString()}
                assertTrue(labels.contains("Filtreyi aktar"));assertTrue(labels.contains("İçeri aktar"))
                assertTrue(labels.none{it.contains("İstatistik")})
                dialog.dismiss()
            }
        }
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

    @Test fun offlineManifestAndProfiles(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val perms=ctx.packageManager.getPackageInfo(ctx.packageName,android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse(perms.contains("android.permission.INTERNET"))
        assertFalse(perms.contains("android.permission.ACCESS_NETWORK_STATE"))
        assertEquals(PerformanceProfile.BALANCED,PerformanceProfile.from(null))
        assertTrue(PerformanceProfile.ECONOMY.intervalMs>PerformanceProfile.HIGH.intervalMs)
    }

    @Test fun historyImportFilterAndFormats(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val history=NameHistory(ctx);history.clear()
        val old=HistoryEntry("Kalem",null)
        val first=HistoryEntry("İnsan","12.12.2026 11:55")
        val last=HistoryEntry("Kedi","13.12.2026 12:30")
        val rows=listOf(old,first,last,first)
        val out=java.io.ByteArrayOutputStream();ReportWriter.xlsx(out,rows)
        val imported=HistoryImport.read(java.io.ByteArrayInputStream(out.toByteArray()))
        assertEquals(rows,imported)
        assertEquals(4,history.importRows(imported));assertEquals(0,history.importRows(imported))
        assertEquals(listOf(last,first,first,old),HistoryFilter().apply(history.entries()))
        assertEquals(listOf(first,first),HistoryFilter(query="insan",from=java.time.LocalDate.of(2026,12,12),to=java.time.LocalDate.of(2026,12,12)).apply(history.entries()))
        assertEquals(listOf("Excel (.xlsx)","PDF (.pdf)"),ReportWriter.formats)
        val pdf=java.io.ByteArrayOutputStream();ReportWriter.pdf(pdf,rows)
        assertTrue(pdf.toByteArray().copyOfRange(0,4).contentEquals("%PDF".toByteArray()))
        history.clear()
    }

    @Test fun profilePresetsPersistAndMigrate(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=ctx.getSharedPreferences("test_tuning_store",android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().putString("performance","HIGH").putFloat("confidence",.33f).putInt("contrast",61).putInt("min_area",17).putString("small_label","Kalem").commit()
        val store=ProfileTuningStore(prefs)
        assertEquals(DetectionConfig(PerformanceProfile.HIGH,DetectionTuning(33,61,17),"Kalem"),store.current())
        assertEquals(PerformanceProfile.ECONOMY.defaults,store.read(PerformanceProfile.ECONOMY))
        assertEquals(PerformanceProfile.BALANCED.defaults,store.read(PerformanceProfile.BALANCED))
        val draft=TuningDraft(PerformanceProfile.HIGH,store.all())
        draft.select(PerformanceProfile.ECONOMY,DetectionTuning(24,40,8))
        store.save(PerformanceProfile.ECONOMY,"Boncuk",draft.snapshot(DetectionTuning(42,70,23)))
        val reopened=ProfileTuningStore(prefs)
        assertEquals(DetectionConfig(PerformanceProfile.ECONOMY,DetectionTuning(42,70,23),"Boncuk"),reopened.current())
        assertEquals(DetectionTuning(24,40,8),reopened.read(PerformanceProfile.HIGH))
        prefs.edit().clear().putString("performance","HIGH").putFloat("confidence",.25f).putInt("contrast",50).putInt("min_area",12).commit()
        assertEquals(PerformanceProfile.HIGH.defaults,ProfileTuningStore(prefs).current().tuning)
        prefs.edit().clear().commit()
    }

    @Test fun settingsSlidersFollowSelectedProfile(){
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val prefs=ctx.getSharedPreferences("MainActivity",android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        fun all(v:android.view.View):List<android.view.View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
        lateinit var dialog:android.app.AlertDialog
        lateinit var spinner:android.widget.Spinner
        lateinit var sliders:List<android.widget.SeekBar>
        try{
            ActivityScenario.launch(MainActivity::class.java).use{scenario->
                scenario.onActivity{activity->
                    val method=MainActivity::class.java.getDeclaredMethod("settings");method.isAccessible=true
                    dialog=method.invoke(activity) as android.app.AlertDialog
                    val views=all(dialog.window!!.decorView)
                    spinner=views.filterIsInstance<android.widget.Spinner>().first()
                    sliders=views.filterIsInstance<android.widget.SeekBar>()
                    assertEquals(3,sliders.size)
                    assertEquals(listOf(10,40,9),sliders.map{it.progress})
                    spinner.setSelection(PerformanceProfile.ECONOMY.ordinal)
                }
                inst.waitForIdleSync()
                scenario.onActivity{
                    assertEquals(listOf(25,55,21),sliders.map{it.progress})
                    sliders[0].progress=32
                    spinner.setSelection(PerformanceProfile.HIGH.ordinal)
                }
                inst.waitForIdleSync()
                scenario.onActivity{
                    assertEquals(listOf(5,25,3),sliders.map{it.progress})
                    spinner.setSelection(PerformanceProfile.ECONOMY.ordinal)
                }
                inst.waitForIdleSync()
                scenario.onActivity{
                    assertEquals(listOf(32,55,21),sliders.map{it.progress})
                    all(dialog.window!!.decorView).filterIsInstance<android.widget.Button>().first{it.text.toString()=="Bu modun varsayılanlarına dön"}.performClick()
                    assertEquals(listOf(25,55,21),sliders.map{it.progress})
                    sliders[0].progress=29
                    dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
                }
                inst.waitForIdleSync()
                scenario.recreate()
                scenario.onActivity{activity->
                    assertEquals(DetectionTuning(44,65,24),ProfileTuningStore(activity.getPreferences(android.content.Context.MODE_PRIVATE)).current().tuning)
                    val method=MainActivity::class.java.getDeclaredMethod("settings");method.isAccessible=true
                    val reopened=method.invoke(activity) as android.app.AlertDialog
                    val views=all(reopened.window!!.decorView)
                    val seek=views.filterIsInstance<android.widget.SeekBar>()
                    assertEquals(listOf(29,55,21),seek.map{it.progress})
                    seek[0].progress=12
                    reopened.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
                }
                inst.waitForIdleSync()
                assertEquals(DetectionTuning(44,65,24),ProfileTuningStore(prefs).current().tuning)
            }
        }finally{prefs.edit().clear().commit()}
    }

    @Test fun adaptiveSceneSwitchPersistsWithoutChangingBaseSliders(){
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val prefs=ctx.getSharedPreferences("MainActivity",android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        fun all(v:android.view.View):List<android.view.View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
        try{
            ActivityScenario.launch(MainActivity::class.java).use{scenario->
                scenario.onActivity{activity->
                    val method=MainActivity::class.java.getDeclaredMethod("settings");method.isAccessible=true
                    val dlg=method.invoke(activity) as android.app.AlertDialog
                    val toggle=all(dlg.window!!.decorView).filterIsInstance<android.widget.Switch>().first{it.text.toString()=="Otomatik ışık ve hassasiyet"}
                    assertTrue(toggle.isChecked);toggle.isChecked=false
                    dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
                }
                inst.waitForIdleSync()
                val current=ProfileTuningStore(prefs).current()
                assertFalse(current.adaptive);assertEquals(PerformanceProfile.BALANCED.defaults,current.tuning)
                scenario.recreate()
                scenario.onActivity{activity->
                    val method=MainActivity::class.java.getDeclaredMethod("settings");method.isAccessible=true
                    val dlg=method.invoke(activity) as android.app.AlertDialog
                    val toggle=all(dlg.window!!.decorView).filterIsInstance<android.widget.Switch>().first{it.text.toString()=="Otomatik ışık ve hassasiyet"}
                    assertFalse(toggle.isChecked);toggle.isChecked=true
                    dlg.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
                }
                inst.waitForIdleSync()
                assertFalse(ProfileTuningStore(prefs).current().adaptive)
            }
        }finally{prefs.edit().clear().commit()}
    }

    @Test fun dimRealPhotoCorrectionLeavesOriginalAndDetectsCat(){
        val inst=InstrumentationRegistry.getInstrumentation()
        val original=inst.context.assets.open("object_test.jpg").use{android.graphics.BitmapFactory.decodeStream(it)}
        val dark=Bitmap.createBitmap(original.width,original.height,Bitmap.Config.ARGB_8888)
        val dimPaint=Paint().apply{
            colorFilter=android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix(floatArrayOf(
                .32f,0f,0f,0f,0f,0f,.32f,0f,0f,0f,0f,0f,.32f,0f,0f,0f,0f,0f,1f,0f)))
        }
        Canvas(dark).drawBitmap(original,0f,0f,dimPaint)
        val sample=SceneBitmap.measure(dark)
        val decision=ScenePolicy.decide(PerformanceProfile.BALANCED.defaults,sample,PerformanceProfile.BALANCED)
        assertEquals(SceneLighting.DIM,decision.lighting);assertTrue(decision.needsCorrection)
        val before=dark.getPixel(dark.width/2,dark.height/2)
        val corrected=SceneBitmap.corrected(dark,decision)
        try{
            assertTrue(SceneBitmap.measure(corrected).median>sample.median)
            assertEquals(before,dark.getPixel(dark.width/2,dark.height/2));assertFalse(dark.isRecycled)
            FrameDetector.create(inst.targetContext).use{engine->
                val found=engine.find(corrected,.25f)
                android.util.Log.i("AkilliKamera","Dim scene: $sample; corrected: ${SceneBitmap.measure(corrected)}; found: $found")
                assertTrue("Expected cat in corrected dim photograph: $found",found.any{it.name=="Kedi"})
            }
        }finally{corrected.recycle();dark.recycle();original.recycle()}
    }

    @Test fun localEnrollmentMigrationAndIntegrity(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val file=java.io.File(ctx.filesDir,"enrollments.enc")
        val legacy=java.io.File(ctx.filesDir,"enrollments.json")
        val record=Enrollment(name="Gizli örnek test",type=Enrollment.OBJECT,samples=listOf(FloatArray(128){if(it==0)1f else 0f}))
        val encoded=EnrollmentStore(ctx).encode(listOf(record))
        try{
            android.util.AtomicFile(file).delete();legacy.writeText(encoded)
            val migrated=EnrollmentStore(ctx)
            assertNull(migrated.loadError);assertEquals(record.name,migrated.all().single().name)
            assertFalse(legacy.exists());assertTrue(file.exists())
            assertFalse(file.readBytes().toString(Charsets.UTF_8).contains(record.name))
            assertEquals(record.name,EnrollmentStore(ctx).all().single().name)
            val corrupted=file.readBytes();corrupted[corrupted.lastIndex]=(corrupted.last().toInt() xor 1).toByte();file.writeBytes(corrupted)
            val broken=EnrollmentStore(ctx);assertNotNull(broken.loadError)
            try{broken.save(emptyList());fail("Corrupt data must not be overwritten")}catch(_:IllegalStateException){}
            assertArrayEquals(corrupted,file.readBytes())
            broken.save(listOf(record),true);assertEquals(record.name,EnrollmentStore(ctx).all().single().name)
            val cached=java.io.File(ctx.cacheDir,"integrity-test.onnx")
            cached.writeText("invalid")
            assertTrue(VerifiedAssets.copy(ctx,"yunet.onnx",cached).length()>10000)
            cached.delete()
        }finally{android.util.AtomicFile(file).delete();legacy.delete()}
    }

    @Test fun recordMediaPipeBitmapOwnership() {
        val disposable = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        BitmapImageBuilder(disposable).build().close()
        android.util.Log.i("AkilliKamera", "MPImage.close recycled its source: ${disposable.isRecycled}")
        if (!disposable.isRecycled) disposable.recycle()
    }
}
