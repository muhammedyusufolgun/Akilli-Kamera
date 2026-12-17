package com.olgun.akillikamera

import android.Manifest
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.text.Editable
import android.text.TextWatcher
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.speech.tts.TextToSpeech
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.*

class MainActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val blue = Color.rgb(2,132,199)
    private val ink = Color.rgb(30,41,59)
    private val muted = Color.rgb(100,116,139)
    private val bg = Color.rgb(248,250,252)
    private lateinit var root: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var surface: FrameView
    private lateinit var status: TextView
    private lateinit var results: TextView
    private lateinit var summary: TextView
    private lateinit var resultScroll: ScrollView
    private lateinit var previewBox: FrameLayout
    private lateinit var header: TextView
    private lateinit var signature: TextView
    private lateinit var modeButtons: List<Button>
    private lateinit var cameraButton: Button
    private lateinit var freezeButton: Button
    private lateinit var photoButton: Button
    private lateinit var speakButton: Button
    private enum class ImageSource { NONE, CAMERA, FROZEN, PHOTO }
    private var imageSource=ImageSource.NONE
    private var expanded=false
    private var historyAdapter: HistoryAdapter?=null
    private var historyDialog: AlertDialog?=null
    private var historyFilter=HistoryFilter()
    private var historyCount:TextView?=null
    @Volatile private var config=DetectionConfig(PerformanceProfile.BALANCED,PerformanceProfile.BALANCED.defaults,"Nesne")
    private val profile get()=config.profile
    private val confidence get()=config.tuning.confidence
    private lateinit var tuningStore:ProfileTuningStore
    private var screenKept=false
    private var speech: TextToSpeech? = null
    private var initializingSpeech = false
    private var speechReady = false
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var detector: FrameDetector? = null // worker thread only
    private val counter = CrossingCounter() // worker thread only
    private val adaptiveController=AdaptiveTuningController() // worker thread only
    private var effectiveDecision:SceneDecision?=null // UI thread only
    @Volatile private var generation = 0
    @Volatile private var live = false
    private var lastAnalyzedTime=0L
    private var sourceRequest=0
    private var resumeRecording=false
    @Volatile private var modes = DetectionModes()
    private val activeColor = 0xffbae6fd.toInt()
    @Volatile private var line = .5f
    private var front = false
    private var findings = emptyList<Finding>()
    private var passages = emptyMap<String, Passage>()
    private var lastFrame: Bitmap? = null
    private lateinit var history: NameHistory
    private lateinit var enrollments: EnrollmentStore
    private lateinit var recordButton: Button
    private var personal: PersonalRecognizer? = null // worker thread
    private var pendingExport: List<HistoryEntry> = emptyList()
    private var pendingBackup: ByteArray? = null
    private data class EnrollRequest(val type:String, val existing:Enrollment?=null)
    private var enrollRequest: EnrollRequest? = null
    private var awaitingCapturePermission=false
        private var lastSpoken = ""
    private var lastSpeakTime = 0L
    private var readingEnabled = false
    @Volatile private var foreground = false
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(awaitingCapturePermission) {
            awaitingCapturePermission=false
            if(granted) launchEnrollmentCamera() else toast("Fotoğraf çekmek için kamera izni gerekli")
        } else if (granted) startCamera() else status.text = "Kamera izni verilmedi. Fotoğraf seçebilirsiniz."
    }
    private val photoPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { analyzePhoto(it) } }
    private val enrollPhotoPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if(uri!=null) worker.execute {
            try { val bitmap=decodePhoto(uri);runOnUiThread{if(!isDestroyed) confirmEnrollment(bitmap)} }
            catch(e:Exception){runOnUiThread{toast("Fotoğraf açılamadı: ${e.message}")}}
        }
    }
    private val capturePicker = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if(bitmap!=null) confirmEnrollment(bitmap)
    }
    private val xlsxPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { uri ->
        uri?.let{writeReport(it,false,pendingExport.toList())}
    }
    private val pdfPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let{writeReport(it,true,pendingExport.toList())}
    }
    private val backupPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val content=pendingBackup;pendingBackup=null
        if(uri!=null && content!=null) worker.execute{
            try{contentResolver.openOutputStream(uri)?.use{it.write(content)}?:error("Dosya açılamadı");runOnUiThread{toast("Şifreli Tanıt yedeği kaydedildi")}}
            catch(e:Exception){runOnUiThread{toast("Dışa aktarma başarısız: ${e.message}")}}
        }
    }
    private val restorePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let{importEnrollments(it)} }
    private val importHistoryPicker=registerForActivityResult(ActivityResultContracts.OpenDocument()){uri->uri?.let{importHistory(it)}}
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg; window.navigationBarColor = bg
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        history=NameHistory(this)
        enrollments=EnrollmentStore(this)
        tuningStore=ProfileTuningStore(getPreferences(MODE_PRIVATE))
        config=tuningStore.current()
        buildUi()
        status.text = "Hazır • ${profile.title} • Kamera veya fotoğraf açın"
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun text(value: String, size: Int = 15, color: Int=ink, bold: Boolean=false) = TextView(this).apply {
        this.text = value; textSize = size.toFloat(); setTextColor(color); if (bold) setTypeface(typeface,Typeface.BOLD)
        setPadding(dp(4),dp(4),dp(4),dp(4))
    }
    private fun rounded(color: Int, stroke: Int=0) = GradientDrawable().apply {
        setColor(color); cornerRadius=dp(8).toFloat(); if (stroke!=0) setStroke(dp(1),stroke)
    }
    private fun button(title: String, action: ()->Unit) = Button(this).apply {
        text=title; isAllCaps=false; textSize=12f; setTextColor(blue); background=rounded(Color.WHITE,0xffcbd5e1.toInt())
        minHeight=0; minimumHeight=0; minWidth=0; minimumWidth=0
        setPadding(dp(2),dp(2),dp(2),dp(2))
        maxLines=2; gravity=Gravity.CENTER
        stateListAnimator=null
        setOnClickListener { action() }
    }
    private fun buttons(vararg entries: Pair<String,()->Unit>) = LinearLayout(this).apply {
        orientation=LinearLayout.HORIZONTAL
        entries.forEach { (name,action) -> addView(button(name,action),LinearLayout.LayoutParams(0,dp(42),1f).apply { setMargins(dp(2),dp(2),dp(2),dp(2)) }) }
    }
    private fun selected(button:Button, enabled:Boolean) {
        if(button.isSelected==enabled) return
        button.isSelected=enabled
        button.background=rounded(if(enabled) activeColor else Color.WHITE,if(enabled) blue else 0xffcbd5e1.toInt())
        button.setTextColor(if(enabled) 0xff075985.toInt() else blue)
    }
    private fun updateButtons() {
        val keep=foreground && live && profile!=PerformanceProfile.ECONOMY
        if(keep!=screenKept){
            screenKept=keep
            if(keep)window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if(::modeButtons.isInitialized) {
            listOf(modes.recognize,modes.small,modes.crossing).forEachIndexed { i,active -> selected(modeButtons[i],active) }
        }
        if(::cameraButton.isInitialized) selected(cameraButton,live)
        if(::freezeButton.isInitialized) {
            selected(freezeButton,imageSource==ImageSource.FROZEN)
            freezeButton.isEnabled=(live && lastFrame!=null) || imageSource==ImageSource.FROZEN
            freezeButton.alpha=if(freezeButton.isEnabled) 1f else .45f
        }
        if(::photoButton.isInitialized) selected(photoButton,imageSource==ImageSource.PHOTO)
        if(::speakButton.isInitialized) {
            selected(speakButton,readingEnabled)
            speakButton.contentDescription=if(readingEnabled)"Sesli oku, açık" else "Sesli oku, kapalı"
        }
        if(::recordButton.isInitialized) {
            recordButton.text=if(history.recording) "Kaydı Bitir" else "Kaydet"
            selected(recordButton,history.recording)
        }
    }
    private fun toggleMode(index:Int) {
        modes=modes.toggle(index)
        generation++
        val snapshot=modes
        if(index==2) { passages=emptyMap();worker.execute{counter.reset()} }
        else worker.execute{counter.discardTracks()}
        findings=emptyList()
        surface.setFrame(lastFrame,emptyList(),snapshot.crossing,line)
        refresh(); updateButtons()
        if(!live) reanalyzeStill()
    }
    private fun reanalyzeStill() {
        val frame=lastFrame?.takeUnless{it.isRecycled}?.copy(Bitmap.Config.ARGB_8888,false)?:return
        val token=generation
        worker.execute { try{processFrame(frame,token,SystemClock.elapsedRealtime(),false)}catch(e:Exception){reportError(e)}catch(e:LinkageError){reportError(e)} }
    }
    private fun buildUi() {
        root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(bg);setPadding(dp(6),dp(3),dp(6),dp(3)) }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v,inset ->
            val bars=inset.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(6)+bars.left,dp(3)+bars.top,dp(6)+bars.right,dp(3)+bars.bottom);inset
        }
        header=text("Akıllı Kamera",23,Color.WHITE,true).apply {
            gravity=Gravity.CENTER;setBackgroundColor(Color.BLACK)
            contentDescription="Akıllı Kamera — ekrandaki görüntüyü temizle"
            setOnClickListener { clearDisplay() };setPadding(dp(4),dp(6),dp(4),dp(6))
        }
        root.addView(header,LinearLayout.LayoutParams(-1,-2))
        status=text("Hazır",11,muted).apply { maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END;setPadding(dp(3),dp(2),dp(3),dp(2)) }
        root.addView(status)
        body=LinearLayout(this)
        root.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        surface=FrameView(this).apply { setBackgroundColor(0xff0f172a.toInt());contentDescription="Kamera görüntüsü. Büyütmek veya küçültmek için çift dokunun." }
        previewBox=FrameLayout(this).apply {
            addView(surface,FrameLayout.LayoutParams(-1,-1))
            val flip=ImageButton(this@MainActivity).apply {
                setImageResource(R.drawable.ic_flip_camera)
                setPadding(dp(8),dp(8),dp(8),dp(8));scaleType=ImageView.ScaleType.FIT_CENTER
                background=rounded(0xe6ffffff.toInt(),0xffcbd5e1.toInt())
                contentDescription="Kamera çevir"
                setOnClickListener { front=!front; startCamera(preserveSession=true) }
            }
            addView(flip,FrameLayout.LayoutParams(dp(42),dp(42),Gravity.TOP or Gravity.END).apply {setMargins(dp(6),dp(6),dp(6),dp(6))})
        }
        panel=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(0,dp(2),0,0) }
        val modeRow=buttons("Nesne / Kişi" to {toggleMode(0)},"Küçük nesne" to {toggleMode(1)},"Hareket / Geçiş" to {toggleMode(2)})
        modeButtons=(0..2).map{modeRow.getChildAt(it) as Button}
        panel.addView(modeRow)
        val sourceRow=buttons("Kamera" to {startCamera()},"Dondur" to {toggleFreeze()},"Fotoğraf" to {photoPicker.launch("image/*")} )
        cameraButton=sourceRow.getChildAt(0) as Button;freezeButton=sourceRow.getChildAt(1) as Button;photoButton=sourceRow.getChildAt(2) as Button
        panel.addView(sourceRow)
        panel.addView(buttons("Tanıt" to {enrollmentMenu()},"Ayarlar" to {settings()},"Sıfırla" to {resetCounts()}))
        summary=text("Toplam: 0 nesne",16,blue,true).apply{setPadding(dp(3),dp(2),dp(3),dp(2));maxLines=2}
        panel.addView(summary)
        results=text("Henüz nesne tespit edilmedi.",13,ink)
        resultScroll=ScrollView(this).apply {isFillViewport=true;setBackground(rounded(Color.WHITE,0xffe2e8f0.toInt()));addView(results,FrameLayout.LayoutParams(-1,-2))}
        panel.addView(resultScroll,LinearLayout.LayoutParams(-1,0,1f))
        // Keep the lower controls and signature visible; only the results list scrolls.
        val recordRow=buttons("Sesli oku" to {toggleSpeech()},"Kaydet" to {toggleRecording()},"Geçmiş" to {showHistory()},"Dışarı aktar" to {exportHistory()})
        speakButton=recordRow.getChildAt(0) as Button
        recordButton=recordRow.getChildAt(1) as Button
        panel.addView(recordRow)
        signature=text("Muhammed Yusuf OLGUN",11,muted).apply{gravity=Gravity.CENTER;setPadding(0,dp(2),0,dp(2))}
        root.addView(signature,LinearLayout.LayoutParams(-1,-2))
        layoutBody();setContentView(root);updateButtons()
    }
    private fun layoutBody() {
        body.removeAllViews()
        header.visibility=if(expanded)View.GONE else View.VISIBLE
        status.visibility=if(expanded)View.GONE else View.VISIBLE
        signature.visibility=if(expanded)View.GONE else View.VISIBLE
        val landscape=resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE
        body.orientation=if(landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if(expanded) body.addView(previewBox,LinearLayout.LayoutParams(-1,-1))
        else if(landscape) {
            body.addView(previewBox,LinearLayout.LayoutParams(0,-1,1.2f))
            body.addView(panel,LinearLayout.LayoutParams(0,-1,1f))
        } else {
            // Controls have fixed compact heights; the camera and results share remaining space.
            body.addView(previewBox,LinearLayout.LayoutParams(-1,0,1.7f))
            val controlsHeight=(resources.configuration.screenHeightDp*.42f).roundToInt().coerceIn(255,340)
            body.addView(panel,LinearLayout.LayoutParams(-1,dp(controlsHeight)))
        }
    }
    private fun toggleExpanded() { expanded=!expanded;layoutBody() }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        layoutBody()
        analysis?.targetRotation = window.decorView.display?.rotation ?: Surface.ROTATION_0
        worker.execute { counter.discardTracks() }
    }
    private fun startCamera(preserveSession:Boolean=false) {
        if (ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) {
            cameraPermission.launch(Manifest.permission.CAMERA); return
        }
        if(!preserveSession && live) return
        val continuing=preserveSession && live
        stopSource()
        if(!continuing){
            passages=emptyMap();worker.execute{counter.reset()}
            beginRecording(emptyList())
        }
        val token=sourceRequest
        worker.execute{lastAnalyzedTime=0L}
        imageSource=ImageSource.CAMERA;live=true;lastSpoken="";lastSpeakTime=0;speech?.stop()
        findings=emptyList();effectiveDecision=null;displayFrame(null,emptyList());refresh();updateButtons()
        status.text="Kamera açılıyor • ${profile.title}…"
        val future=try { ProcessCameraProvider.getInstance(this) } catch(e: Exception) {
            live=false; reportError(e); return
        } catch(e: LinkageError) { live=false; reportError(e); return }
        future.addListener({
            if(token!=sourceRequest || !live || isDestroyed) return@addListener
            try {
                val p=future.get(); provider=p
                val selector=if(front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val a=ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setTargetResolution(android.util.Size(profile.width,profile.height))
                    .setTargetRotation(window.decorView.display?.rotation ?: Surface.ROTATION_0).build()
                a.setAnalyzer(worker) { proxy ->
                    try {
                        if(live && foreground) {
                            val now=SystemClock.elapsedRealtime()
                            if(now-lastAnalyzedTime<profile.intervalMs)return@setAnalyzer
                            lastAnalyzedTime=now
                            val frameToken=generation
                            val rotation=proxy.imageInfo.rotationDegrees
                            val matrix=Matrix().apply { postRotate(rotation.toFloat()); if(front) postScale(-1f,1f) }
                            val raw=proxy.toBitmap()
                            val bm=Bitmap.createBitmap(raw,0,0,raw.width,raw.height,matrix,true)
                            if(bm!==raw) raw.recycle()
                            processFrame(bm,frameToken,SystemClock.elapsedRealtime(),true)
                        }
                    } catch(e: Exception) { reportError(e) } catch(e: LinkageError) { reportError(e) } finally { proxy.close() }
                }
                p.unbindAll(); p.bindToLifecycle(this,selector,a); analysis=a
                status.text="Canlı kamera • ${profile.title} • Çevrimdışı"
            } catch(e: Exception) { live=false; reportError(e) } catch(e: LinkageError) { live=false; reportError(e) }
        },ContextCompat.getMainExecutor(this))
    }
    private fun stopSource() {
        live=false; imageSource=ImageSource.NONE; generation++;sourceRequest++
        try { analysis?.clearAnalyzer(); provider?.unbindAll() } catch(e: Exception) { Log.w("AkilliKamera", "Kamera durdurma", e) }
        analysis=null
        if(::recordButton.isInitialized) updateButtons()
        if (!worker.isShutdown) worker.execute { counter.discardTracks() }
    }
    private fun toggleFreeze(){
        if(imageSource==ImageSource.FROZEN){startCamera();return}
        if(!live || lastFrame==null)return
        finishRecording();stopSource()
        imageSource=ImageSource.FROZEN
        status.text=sceneStatus("Görüntü donduruldu • Dondur ile devam edin",effectiveDecision)
        updateButtons()
    }
    private fun createDetector(): FrameDetector = FrameDetector.create(this)
    private fun personalEngine(): PersonalRecognizer = personal ?: PersonalRecognizer(applicationContext).also { personal=it }
    private fun displayFrame(bitmap:Bitmap?,boxes:List<Finding>){
        val previous=lastFrame
        lastFrame=bitmap
        surface.setFrame(bitmap,boxes,modes.crossing,line)
        if(previous!=null && previous!==bitmap && !previous.isRecycled)previous.recycle()
    }
    private fun clearDisplay() {
        finishRecording();stopSource();findings=emptyList();passages=emptyMap()
        worker.execute{counter.reset()};effectiveDecision=null;displayFrame(null,emptyList())
        lastSpoken="";lastSpeakTime=0;speech?.stop()
        refresh();updateButtons();status.text="Görüntü temizlendi • Kamera veya fotoğraf seçin"
    }
    private fun sceneStatus(base:String,decision:SceneDecision?):String{
        if(decision==null)return base
        val mode=if(decision.lighting==SceneLighting.MANUAL)"Elle" else "Oto • ${decision.lighting.title}"
        return "$base\n$mode • Güven %${decision.tuning.confidencePercent} • Kontrast ${decision.tuning.contrast}"
    }
    private fun processFrame(bitmap: Bitmap,token: Int,time: Long,track: Boolean) {
        if(token!=generation || isDestroyed) {bitmap.recycle();return}
        val m=modes
        val selected=config
        val mode=selected.profile
        val started=SystemClock.elapsedRealtime()
        val decision=if(m.any && selected.adaptive){
            try{adaptiveController.apply(selected,SceneBitmap.measure(bitmap),token,track)}
            catch(e:Exception){Log.w("AkilliKamera","Otomatik ayar örnekleme",e);SceneDecision(SceneLighting.MANUAL,selected.tuning)}
        }else SceneDecision(SceneLighting.MANUAL,selected.tuning)
        val tuning=decision.tuning
        var correctionUsed=false
        var engineError=false
        val detected = if(m.recognize || m.crossing) {
            try {
                val d=detector ?: createDetector().also{detector=it}
                val original=d.scan(bitmap,tuning.confidence,mode,still=!track)
                // Preserve display pixels and established boxes. In difficult light,
                // retry only a non-localized/empty scene, within a strict time budget.
                val retry=d.available && original.none{it.name!="İnsan"} &&
                    adaptiveController.allowCorrection(decision,track,SystemClock.elapsedRealtime())
                val result=if(retry)try{
                    val corrected=SceneBitmap.corrected(bitmap,decision)
                    try{
                        correctionUsed=true
                        mergeDetections(original+d.find(corrected,max(.25f,tuning.confidence),secondary=false))
                    }finally{corrected.recycle()}
                }catch(e:Exception){Log.w("AkilliKamera","Işık düzeltme",e);original}
                else original
                if(!d.available)engineError=true
                result
            } catch(e:Exception){engineError=true;Log.w("AkilliKamera","Nesne algılama",e);emptyList()}
              catch(e:LinkageError){engineError=true;Log.w("AkilliKamera","Nesne algılama kütüphanesi",e);emptyList()}
        } else emptyList()
        val recognized=if(m.recognize) {
            try { personalEngine().match(bitmap,detected,enrollments.all(),mode) }
            catch(e:Exception){Log.w("AkilliKamera","Tanıt analizi",e);detected}
            catch(e:LinkageError){Log.w("AkilliKamera","Tanıt kütüphanesi",e);detected}
        } else detected
        val small=if(m.small) {
            val scale=min(1f,mode.smallMaxDimension.toFloat()/max(bitmap.width,bitmap.height))
            val reduced=Bitmap.createScaledBitmap(bitmap,max(1,(bitmap.width*scale).roundToInt()),max(1,(bitmap.height*scale).roundToInt()),true)
            try{
                val pixels=IntArray(reduced.width*reduced.height)
                reduced.getPixels(pixels,0,reduced.width,0,0,reduced.width,reduced.height)
                SmallCounter.count(pixels,reduced.width,reduced.height,selected.smallLabel,tuning.contrast,tuning.minArea)
            }finally{if(reduced!==bitmap)reduced.recycle()}
        } else emptyList()
        val entries=enrollments.all()
        val onlyPeople=recognized.all { it.name=="İnsan" || entries.any{e->e.type==Enrollment.FACE && e.name==it.name} }
        val suggestion=if(m.recognize && onlyPeople && small.isEmpty()) {
            try { personalEngine().classify(bitmap,tuning.confidence)?.let{listOf(it.copy(suggestion=true))}?:emptyList() }
            catch(e:Exception){Log.w("AkilliKamera","Sınıflandırma",e);emptyList()}
            catch(e:LinkageError){Log.w("AkilliKamera","Sınıflandırma kütüphanesi",e);emptyList()}
        } else emptyList()
        val found=combineFindings(recognized,small)+suggestion
        if(token!=generation) {bitmap.recycle();return}
        val pass=if(m.crossing && track) counter.update(found.filterNot{it.suggestion},time,line) else counter.snapshot()
        runOnUiThread {
            if(token==generation && !isDestroyed && !bitmap.isRecycled) {
                findings=found; passages=pass;effectiveDecision=decision.takeIf{m.any}
                displayFrame(bitmap,found); refresh()
                if(history.recording){
                    storeNames(found.confirmedNames(),false)
                }
                if(track && live){
                    val base=if(engineError)"Nesne motoru kullanılamıyor • ${profile.title}" else "Canlı • ${profile.title} • ${SystemClock.elapsedRealtime()-started} ms"
                    status.text=sceneStatus(base,effectiveDecision)
                }else if(engineError)status.text=sceneStatus("Nesne motoru kullanılamıyor",effectiveDecision)
                else if(imageSource==ImageSource.PHOTO)status.text=sceneStatus("Fotoğraf analizi • Tamamlandı",effectiveDecision)
                else if(imageSource==ImageSource.FROZEN)status.text=sceneStatus("Görüntü donduruldu",effectiveDecision)
                if(correctionUsed)Log.d("AkilliKamera","Kısıtlı ışık düzeltme denemesi • ${decision.lighting.title}")
                updateButtons()
                speakIfEnabled()
            } else if(!bitmap.isRecycled) bitmap.recycle()
        }
    }
    private fun refresh() {
        val lines=mutableListOf<String>()
        val count=findings.count{!it.suggestion}
        val f=passages.values.sumOf{it.forward};val b=passages.values.sumOf{it.backward}
        summary.text=if(modes.crossing) "Görünen: $count  •  Geçiş: ${f+b} (→$f / ←$b)" else "Toplam: $count nesne"
        findings.groupBy{it.name to it.suggestion}.entries.sortedByDescending{it.value.size}.forEach{(key,v)->
            val n=key.first
            val score=v.mapNotNull{it.confidence}.takeIf{it.isNotEmpty()}?.average()?.times(100)?.roundToInt()
            lines.add((if(key.second) "$n  •  görüntü tahmini" else "$n  •  ${v.size} adet")+(score?.let{"  •  %$it"}?:""))
        }
        if(modes.crossing) passages.forEach{(n,p)->lines.add("$n  •  geçiş → ${p.forward} / ← ${p.backward}")}
        results.text=lines.ifEmpty{listOf(if(modes.any) "Nesne tespit edilmedi." else "Algılama modu seçin.")}.joinToString("\n")
    }
    private fun resetCounts() {
        generation++; worker.execute { counter.reset() }
        passages=emptyMap();refresh();surface.setFrame(lastFrame,findings,modes.crossing,line)
        toast("Geçiş sayacı sıfırlandı. Nesne sayımı anlıktır; geçmiş ve Tanıt korunur.")
    }
    private fun analyzePhoto(uri: Uri) {
        finishRecording();stopSource()
        findings=emptyList();passages=emptyMap();effectiveDecision=null;displayFrame(null,emptyList());refresh()
        worker.execute{counter.reset()}
        imageSource=ImageSource.PHOTO;lastSpoken="";lastSpeakTime=0;speech?.stop()
        beginRecording(emptyList()); val token=generation; status.text="Fotoğraf inceleniyor…";updateButtons()
        worker.execute {
            try {
                val bitmap=decodePhoto(uri)
                processFrame(bitmap,token,0,false)
                runOnUiThread { if(token==generation) {finishRecording(); if(!status.text.toString().contains("motoru kullanılamıyor"))status.text=sceneStatus("Fotoğraf analizi • Tamamlandı",effectiveDecision);updateButtons()} }
            } catch(e: Exception) { reportError(e) } catch(e: LinkageError) { reportError(e) }
        }
    }
    private fun decodePhoto(uri:Uri):Bitmap {
        val src=ImageDecoder.createSource(contentResolver,uri)
        return ImageDecoder.decodeBitmap(src){decoder,info,_->
            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
            val scale=min(1f,1280f/max(info.size.width,info.size.height))
            decoder.setTargetSize(max(1,(info.size.width*scale).roundToInt()),max(1,(info.size.height*scale).roundToInt()))
        }
    }
    private fun settings():AlertDialog {
        val box=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(6),dp(16),dp(10)) }
        val profileChoices=PerformanceProfile.entries
        val draft=TuningDraft(profile,tuningStore.all())
        val profileSelector=Spinner(this).apply{
            contentDescription="Performans modu"
            adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,profileChoices.map{it.title})
            setSelection(draft.selected.ordinal)
        }
        box.addView(text("Performans modu",14,ink,true));box.addView(profileSelector)
        val profileInfo=text(draft.selected.description,12,muted)
        box.addView(profileInfo)
        val autoSwitch=Switch(this).apply{
            text="Otomatik ışık ve hassasiyet"
            contentDescription="Otomatik ışık ve hassasiyet"
            isChecked=config.adaptive;setTextColor(ink);textSize=14f
            setPadding(dp(4),dp(6),dp(4),dp(6))
        }
        box.addView(autoSwitch)
        box.addView(text("Açıkken ortam ışığına göre güven ve kontrast eşikleri sınırlı uyarlanır. Çubuklar taban değerlerdir; kapatınca aynen uygulanır.",11,muted))
        val name=EditText(this).apply { setText(config.smallLabel); hint="Örn. Boncuk, Kalem"; setSingleLine(true) }
        box.addView(text("Küçük nesne adı"));box.addView(name)
        fun slider(title:String,initial:Int,max:Int,min:Int,suffix:String=""):SeekBar{
            val caption=text("$title: $initial$suffix",14,ink,true);box.addView(caption)
            return SeekBar(this).apply{
                contentDescription=title
                this.max=max-min;progress=initial-min
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onProgressChanged(s:SeekBar?,p:Int,from:Boolean){caption.text="$title: ${p+min}$suffix"}
                    override fun onStartTrackingTouch(s:SeekBar?){}
                    override fun onStopTrackingTouch(s:SeekBar?){}
                });box.addView(this)
            }
        }
        val initial=draft.current()
        val c=slider("Tanıma güven eşiği",initial.confidencePercent,90,15,"%")
        box.addView(text("Düşük eşik daha çok aday gösterir; yanlış tahminler de artabilir.",11,muted))
        val t=slider("Zemin kontrast eşiği",initial.contrast,150,10)
        val a=slider("En küçük parça alanı",initial.minArea,500,3," piksel")
        box.addView(text("Kontrast ve parça alanı küçük nesne sayımını etkiler. Küçük parçalar kaçıyorsa azaltın; toz ve gölge sayılıyorsa artırın.",11,muted))
        fun visible()=DetectionTuning(c.progress+15,t.progress+10,a.progress+3)
        fun showTuning(tuning:DetectionTuning){
            c.progress=tuning.confidencePercent-15;t.progress=tuning.contrast-10;a.progress=tuning.minArea-3
            val p=draft.selected
            profileInfo.text="${p.description}\n${p.width} × ${p.height} • Hedef analiz aralığı ${p.intervalMs} ms"
        }
        showTuning(initial)
        profileSelector.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:AdapterView<*>?){}
            override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){
                val next=profileChoices[position]
                if(next!=draft.selected)showTuning(draft.select(next,visible()))
            }
        }
        val reset=button("Bu modun varsayılanlarına dön"){showTuning(draft.reset())}
        box.addView(reset,LinearLayout.LayoutParams(-1,dp(42)).apply{topMargin=dp(4)})
        box.addView(text("Her modun çubuk ayarları ayrı saklanır. Uygula ile kaydedilir.",11,muted))
        val scroll=ScrollView(this).apply{isFillViewport=false;addView(box)}
        return AlertDialog.Builder(this).setTitle("Algılama ayarları").setView(scroll).setPositiveButton("Uygula"){_,_->
            // Spinner's last selection may arrive just before the apply click.
            val next=profileChoices[profileSelector.selectedItemPosition]
            if(next!=draft.selected)showTuning(draft.select(next,visible()))
            val old=config
            val saved=tuningStore.save(next,name.text.toString(),draft.snapshot(visible()),autoSwitch.isChecked)
            val changed=saved.profile!=old.profile
            config=saved
            if(saved!=old){
                generation++;worker.execute{counter.discardTracks()};updateButtons()
                if(live && changed)startCamera(preserveSession=true) else if(!live){if(lastFrame!=null)reanalyzeStill() else status.text="Hazır • ${profile.title} • Kamera veya fotoğraf açın"}
            }
            toast("${next.title} ayarları uygulandı")
        }.setNegativeButton("Vazgeç",null).show()
    }
    private fun toggleSpeech(){
        readingEnabled=!readingEnabled
        lastSpoken="";lastSpeakTime=0
        updateButtons()
        if(readingEnabled){
            toast("Sesli okuma açık")
            speakIfEnabled()
        }else{
            try{speech?.stop()}catch(e:Exception){Log.w("AkilliKamera","Ses durdurma",e)}
            toast("Sesli okuma kapalı")
        }
    }
    private fun speechUnavailable(message:String){
        // Allow a retry after the user installs the Turkish offline voice.
        val notify=readingEnabled
        readingEnabled=false;speechReady=false;initializingSpeech=false
        try{speech?.shutdown()}catch(e:Exception){Log.w("AkilliKamera","Ses motoru kapatma",e)}
        speech=null;updateButtons();if(notify)toast(message)
    }
    private fun speakIfEnabled() {
        if(!readingEnabled || !foreground || isDestroyed)return
        val now=SystemClock.elapsedRealtime()
        if(findings.isEmpty() && passages.isEmpty()){
            // Don't announce an empty scene on every frame; allow reappearing objects to be read again.
            if(now-lastSpeakTime>4000)lastSpoken=""
            return
        }
        if(speech==null) {
            if(initializingSpeech)return
            initializingSpeech=true
            try{
                speech=TextToSpeech(applicationContext){code->
                    root.post{
                        initializingSpeech=false
                        if(isDestroyed)return@post
                        try{
                            val engine=speech
                            val voice=if(code==TextToSpeech.SUCCESS)engine?.voices?.firstOrNull{
                                it.locale.language=="tr" && !it.isNetworkConnectionRequired
                            }else null
                            speechReady=voice!=null
                            if(voice!=null){engine?.voice=voice;speakIfEnabled()}
                            else speechUnavailable("Türkçe çevrimdışı ses bulunamadı. Telefonun sesli okuma ayarlarını kontrol edin.")
                        }catch(e:Exception){
                            Log.w("AkilliKamera","Ses motoru hazırlama",e)
                            speechUnavailable("Ses motoru açılamadı")
                        }
                    }
                }
            }catch(e:Exception){speechUnavailable("Ses motoru açılamadı")}
            return
        }
        if(!speechReady)return
        val visibleMessage=findings.groupingBy{it.name}.eachCount().toSortedMap().entries.joinToString{(n,count)->
            if(enrollments.all().any{it.name==n && it.type==Enrollment.FACE})n
            else if(findings.any{it.name==n && it.suggestion})"$n olabilir"
            else "$count adet $n"
        }
        val message=visibleMessage+if(modes.crossing && passages.isNotEmpty()) ". Toplam geçiş ${passages.values.sumOf{it.forward+it.backward}}. "+passages.toSortedMap().entries.joinToString{(n,p)->"$n, sağa ${p.forward}, sola ${p.backward}"} else ""
        if(message.isBlank() || message==lastSpoken || (lastSpeakTime!=0L && now-lastSpeakTime<4000L))return
        try{
            val result=speech?.speak(message,TextToSpeech.QUEUE_FLUSH,null,"sayim")
            if(result==TextToSpeech.SUCCESS){
                lastSpoken=message;lastSpeakTime=now
                storeNames(findings.confirmedNames()+passages.keys,true)
            }else speechUnavailable("Sesli okuma başarısız")
        }catch(e:Exception){
            Log.w("AkilliKamera","Sesli okuma",e);speechUnavailable("Sesli okuma başarısız")
        }
    }
    private fun beginRecording(names:List<String>) {
        try{
            history.start(names)
            refreshHistoryDialog();updateButtons()
        }
        catch(e:Exception){finishRecording();toast("Kayıt hatası: ${e.message}")}
    }
    private fun storeNames(names:List<String>,reading:Boolean) {
        try {
            val changed=if(reading)history.recordRead(names) else history.observe(names)
            if(changed)refreshHistoryDialog()
        }catch(e:Exception){finishRecording();toast("Geçmiş kaydı başarısız: ${e.message}")}
    }
    private fun toggleRecording() {
        if(history.recording){finishRecording();toast("Kayıt tamamlandı");return}
        if(!live && lastFrame==null){toast("Önce kamera veya fotoğrafı açın");return}
        beginRecording(findings.confirmedNames())
        if(!live){finishRecording();toast("Görüntü kaydedildi")}
        else toast("Kayıt başladı; her isim bir kez yazılacak")
    }
    private fun finishRecording(){
        if(::history.isInitialized && history.recording)history.stop()
        if(::recordButton.isInitialized)updateButtons()
    }
    /** A two-column row that keeps timestamps readable on narrow Android screens. */
    private fun historyRow(name:String,time:String,heading:Boolean=false):LinearLayout=
        LinearLayout(this).apply{
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(8),dp(4),dp(8),dp(4))
            if(heading)setBackgroundColor(0xffe2e8f0.toInt())
            val left=text(name,if(heading)13 else 14,ink,heading).apply{gravity=Gravity.CENTER_VERTICAL}
            val right=text(time,if(heading)13 else 12,ink,heading).apply{gravity=Gravity.CENTER_VERTICAL or Gravity.END}
            addView(left,LinearLayout.LayoutParams(0,-2,1f))
            addView(right,LinearLayout.LayoutParams(dp(124),-2))
            minimumHeight=dp(40)
        }
    private inner class HistoryAdapter(initial:List<HistoryEntry>):BaseAdapter(){
        private var rows=initial
        fun update(next:List<HistoryEntry>){rows=next;notifyDataSetChanged()}
        override fun getCount()=rows.size.coerceAtLeast(1)
        override fun getItem(position:Int):HistoryEntry?=rows.getOrNull(position)
        override fun getItemId(position:Int)=position.toLong()
        override fun isEnabled(position:Int)=false
        override fun getView(position:Int,convertView:View?,parent:ViewGroup?):View{
            val item=getItem(position)
            return historyRow(item?.name?:"Henüz kayıt yok.",item?.displayTime?:"")
        }
    }
    private fun refreshHistoryDialog(){
        if(historyAdapter==null)return
        val all=history.entries();val filtered=historyFilter.apply(all)
        historyAdapter?.update(filtered)
        historyCount?.text="${filtered.size} / ${all.size} kayıt"
    }
    private fun dateLabel(d:LocalDate?)=d?.format(DateTimeFormatter.ofPattern("dd.MM.uuuu"))?:"Tümü"
    private fun chooseHistoryDate(start:Boolean,button:Button){
        val initial=(if(start)historyFilter.from else historyFilter.to)?:LocalDate.now()
        DatePickerDialog(this,{_,y,m,d->
            val date=LocalDate.of(y,m+1,d)
            val next=if(start)historyFilter.copy(from=date)else historyFilter.copy(to=date)
            if(next.from!=null && next.to!=null && next.from>next.to){toast("Başlangıç bitişten sonra olamaz");return@DatePickerDialog}
            historyFilter=next;button.text=(if(start)"Başlangıç: "else"Bitiş: ")+dateLabel(date)
            refreshHistoryDialog()
        },initial.year,initial.monthValue-1,initial.dayOfMonth).show()
    }
    private fun showHistory(){
        historyFilter=HistoryFilter()
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(8),dp(4),dp(8),dp(4))}
        val search=EditText(this).apply{hint="Nesne veya kişi ara";setSingleLine(true);textSize=14f}
        box.addView(search)
        search.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){historyFilter=historyFilter.copy(query=s?.toString().orEmpty());refreshHistoryDialog()}
            override fun afterTextChanged(s:Editable?){}
        })
        lateinit var from:Button;lateinit var to:Button;lateinit var sort:Spinner
        val dates=buttons("Başlangıç: Tümü" to {chooseHistoryDate(true,from)},"Bitiş: Tümü" to {chooseHistoryDate(false,to)},
            "Sıfırla" to {historyFilter=HistoryFilter();search.setText("");from.text="Başlangıç: Tümü";to.text="Bitiş: Tümü";sort.setSelection(0);refreshHistoryDialog()})
        from=dates.getChildAt(0) as Button;to=dates.getChildAt(1) as Button;box.addView(dates)
        val sorts=HistorySort.entries
        sort=Spinner(this).apply{
            adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,sorts.map{it.title})
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
                override fun onNothingSelected(parent:AdapterView<*>?){}
                override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){historyFilter=historyFilter.copy(sort=sorts[position]);refreshHistoryDialog()}
            }
        }
        box.addView(sort)
        historyCount=text("",11,muted).also{box.addView(it)}
        val list=ListView(this)
        list.addHeaderView(historyRow("Nesne/Kişi","Zaman",true),null,false)
        val adapter=HistoryAdapter(historyFilter.apply(history.entries()))
        list.adapter=adapter;historyAdapter=adapter
        box.addView(list,LinearLayout.LayoutParams(-1,dp(if(resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE)150 else 260)))
        val actions=buttons("İçeri aktar" to {historyDialog?.dismiss();importHistoryPicker.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet","application/octet-stream"))},
            "Filtreyi aktar" to {val filtered=historyFilter.apply(history.entries());historyDialog?.dismiss();exportHistory(filtered)})
        box.addView(actions)
        val dlg=AlertDialog.Builder(this).setTitle("Geçmiş").setView(box)
            .setNeutralButton("Temizle"){_,_->AlertDialog.Builder(this).setMessage("Tüm geçmiş silinsin mi? Tanıt kayıtları korunur.").setPositiveButton("Sil"){_,_->finishRecording();history.clear();toast("Geçmiş silindi")}.setNegativeButton("Vazgeç",null).show()}
            .setPositiveButton("Kapat",null).create()
        historyDialog=dlg;dlg.setOnDismissListener{historyAdapter=null;historyDialog=null;historyCount=null};dlg.show();refreshHistoryDialog()
    }
    private fun importHistory(uri:Uri){
        worker.execute{
            try{
                val incoming=contentResolver.openInputStream(uri)?.use{HistoryImport.read(it)}?:error("Excel dosyası açılamadı")
                runOnUiThread{
                    AlertDialog.Builder(this).setTitle("Geçmişi içeri aktar").setMessage("${incoming.size} satır bulundu. Aynı ad ve zamanlı tekrarlar yeniden eklenmeyecek.")
                        .setPositiveButton("İçeri aktar"){_,_->
                            try{finishRecording();val added=history.importRows(incoming);toast("$added yeni kayıt eklendi");showHistory()}catch(e:Exception){toast(e.message?:"İçe aktarma başarısız")}
                        }.setNegativeButton("Vazgeç",null).show()
                }
            }catch(e:Exception){runOnUiThread{toast(e.message?:"Excel içe aktarılamadı")}}
        }
    }
    private fun exportHistory(filtered:List<HistoryEntry>?=null){
        val names=filtered?:history.entries()
        if(names.isEmpty()){toast(if(filtered!=null)"Bu filtrede kayıt yok" else "Önce Kaydet ile geçmiş oluşturun");return}
        val choices=ReportWriter.formats.toTypedArray()
        AlertDialog.Builder(this).setTitle(if(filtered!=null)"Filtrelenmiş geçmişi dışarı aktar"else"Geçmişi dışarı aktar").setItems(choices){_,i->
            if(names.isEmpty()){toast("Bu filtrede kayıt yok");return@setItems}
            pendingExport=names
            if(i==0)xlsxPicker.launch("Akilli-Kamera-Gecmis.xlsx")else pdfPicker.launch("Akilli-Kamera-Gecmis.pdf")
        }.show()
    }
    private fun writeReport(uri:Uri,pdf:Boolean,names:List<HistoryEntry>){
        worker.execute{
            try{
                contentResolver.openOutputStream(uri)?.use{out->
                    if(pdf)ReportWriter.pdf(out,names)else ReportWriter.xlsx(out,names)
                }?:error("Dosya açılamadı")
                runOnUiThread{toast("Rapor kaydedildi")}
            }catch(e:Exception){runOnUiThread{toast("Rapor oluşturulamadı: ${e.message}")}}
        }
    }
    private fun enrollmentMenu(){
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8))}
        val list=enrollments.all()
        enrollments.loadError?.let{box.addView(text(it,12,0xffb91c1c.toInt(),true))}
        box.addView(text("${list.size}/${EnrollmentStore.MAX_RECORDS} kayıt • Her kayıtta en fazla ${EnrollmentStore.MAX_SAMPLES} örnek",12,muted))
        val description=if(list.isEmpty())"Tanıtılmış kişi veya nesne yok." else list.joinToString("\n"){"${it.name}  •  ${if(it.type==Enrollment.FACE)"Kişi" else "Nesne"} (${it.samples.size} örnek)"}
        val sc=ScrollView(this).apply{addView(text(description,15,ink));layoutParams=LinearLayout.LayoutParams(-1,dp(180))}
        box.addView(sc)
        val dialog=AlertDialog.Builder(this).setTitle("Tanıt").setView(box).setPositiveButton("Kapat",null).create()
        box.addView(buttons("Ekle" to {dialog.dismiss();chooseType()},"Düzelt" to {dialog.dismiss();chooseEntry(false)},"Sil" to {dialog.dismiss();chooseEntry(true)}))
        box.addView(buttons("İçeri aktar" to {dialog.dismiss();restorePicker.launch("*/*")},"Dışarı aktar" to {dialog.dismiss();exportEnrollments()}))
        box.addView(text("Yalnızca izinli kişi fotoğraflarını tanıtın. Sonuç benzerlik tahminidir; kimlik doğrulama yerine geçmez.",11,muted))
        dialog.show()
    }
    private fun chooseType(){
        if(enrollments.loadError!=null){toast(enrollments.loadError!!);return}
        if(enrollments.all().size>=EnrollmentStore.MAX_RECORDS){toast("Tanıt kayıt sınırına ulaşıldı");return}
        AlertDialog.Builder(this).setTitle("Tanıtılacak tür").setItems(arrayOf("Kişi","Nesne")){_,i->chooseEnrollmentSource(EnrollRequest(if(i==0)Enrollment.FACE else Enrollment.OBJECT))}.show()
    }
    private fun chooseEntry(delete:Boolean){
        val all=enrollments.all()
        if(all.isEmpty()){toast("Tanıt kaydı yok");return}
        AlertDialog.Builder(this).setTitle(if(delete)"Silinecek kayıt" else "Düzeltilecek kayıt")
            .setItems(all.map{it.name+" • "+if(it.type==Enrollment.FACE)"Kişi" else "Nesne"}.toTypedArray()){_,i->
                val e=all[i]
                if(delete) AlertDialog.Builder(this).setMessage("${e.name} kaydı silinsin mi?").setPositiveButton("Sil"){_,_->
                    try{enrollments.save(enrollments.all().filter{it.id!=e.id});toast("Kayıt silindi");enrollmentMenu()}catch(x:Exception){toast("Silinemedi")}
                }.setNegativeButton("Vazgeç",null).show()
                else AlertDialog.Builder(this).setTitle(e.name).setItems(arrayOf("Adı düzelt","Yeni örnek fotoğraf ekle")){_,which->
                    if(which==0)renameEntry(e)else if(e.samples.size>=EnrollmentStore.MAX_SAMPLES)toast("Bu kayıt en fazla ${EnrollmentStore.MAX_SAMPLES} örnek alabilir")else chooseEnrollmentSource(EnrollRequest(e.type,e))
                }.show()
            }.show()
    }
    private fun renameEntry(entry:Enrollment){
        val field=EditText(this).apply{setSingleLine(true);setText(entry.name)}
        val dialog=AlertDialog.Builder(this).setTitle("Adı düzelt").setView(field).setPositiveButton("Kaydet",null).setNegativeButton("Vazgeç",null).create()
        dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val name=field.text.toString().trim().take(80)
            if(name.isBlank() || name.any{it.isISOControl()}){field.error="Geçerli ad yazın";return@setOnClickListener}
            try{enrollments.save(enrollments.all().map{if(it.id==entry.id)it.copy(name=name)else it});dialog.dismiss();enrollmentMenu()}catch(e:Exception){toast("Ad kaydedilemedi")}
        }};dialog.show()
    }
    private fun chooseEnrollmentSource(request:EnrollRequest){
        enrollRequest=request
        val options=mutableListOf("Galeriden fotoğraf seç","Kamera ile fotoğraf çek")
        if(lastFrame?.isRecycled==false)options.add("Ekrandaki mevcut görüntüyü kullan")
        AlertDialog.Builder(this).setTitle(if(request.type==Enrollment.FACE)"Tek ve net yüz fotoğrafı" else "Tek nesneyi ortalayın")
            .setItems(options.toTypedArray()){_,i->
                when(i){
                    0->enrollPhotoPicker.launch("image/*")
                    1->{finishRecording();stopSource();if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)launchEnrollmentCamera()
                        else{awaitingCapturePermission=true;cameraPermission.launch(Manifest.permission.CAMERA)}}
                    else->lastFrame?.takeUnless{it.isRecycled}?.copy(Bitmap.Config.ARGB_8888,false)?.let{confirmEnrollment(it)}
                }
            }.show()
    }
    private fun launchEnrollmentCamera(){try{capturePicker.launch(null)}catch(e:Exception){toast("Kamera açılamadı, galeriden fotoğraf seçin")}}
    private fun confirmEnrollment(bitmap:Bitmap){
        val request=enrollRequest?:return
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(4),dp(16),dp(4))}
        val preview=ImageView(this).apply{setImageBitmap(bitmap);scaleType=ImageView.ScaleType.FIT_CENTER}
        box.addView(preview,LinearLayout.LayoutParams(-1,dp(180)))
        val field=EditText(this).apply{setSingleLine(true);hint=if(request.type==Enrollment.FACE)"Örn. Yusuf OLGUN" else "Örn. Mavi kalem";setText(request.existing?.name.orEmpty());isEnabled=request.existing==null}
        box.addView(field)
        val consent=CheckBox(this).apply{text="Bu kişinin tanıtılmasına izni var";visibility=if(request.type==Enrollment.FACE)View.VISIBLE else View.GONE}
        box.addView(consent)
        val dialog=AlertDialog.Builder(this).setTitle("Fotoğrafı tanıt").setView(box).setPositiveButton("Kaydet",null).setNegativeButton("Vazgeç",null).create()
        dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val name=field.text.toString().trim().take(80)
            if(name.isBlank() || name.any{it.isISOControl()}){field.error="Ad gerekli";return@setOnClickListener}
            if(request.type==Enrollment.FACE && !consent.isChecked){toast("Kişi iznini onaylayın");return@setOnClickListener}
            val owned=bitmap.copy(Bitmap.Config.ARGB_8888,false)?:return@setOnClickListener
            dialog.dismiss();finishRecording();stopSource();status.text="Tanıt örneği hazırlanıyor…"
            worker.execute{
                try{
                    val detected=if(request.type==Enrollment.OBJECT)try{
                        (detector?:createDetector().also{detector=it}).find(owned,confidence)
                    }catch(e:Exception){emptyList()}catch(e:LinkageError){emptyList()}else emptyList()
                    val sample=personalEngine().sample(owned,request.type,detected)
                    val all=enrollments.all()
                    val entry=request.existing
                    val updated=if(entry==null)all+Enrollment(name=name,type=request.type,samples=listOf(sample))else all.map{if(it.id==entry.id)it.copy(samples=(it.samples+listOf(sample)).take(EnrollmentStore.MAX_SAMPLES))else it}
                    enrollments.save(updated)
                    runOnUiThread{status.text="Tanıtıldı: $name • Kamerayı açın";toast("Tanıt kaydı oluşturuldu");enrollmentMenu()}
                }catch(e:Exception){runOnUiThread{status.text="Tanıt başarısız";toast(e.message?:"Fotoğraf işlenemedi")}}
                catch(e:LinkageError){runOnUiThread{status.text="Tanıt kütüphanesi yüklenemedi";toast("Bu cihazda tanıt motoru kullanılamıyor")}}
                finally{owned.recycle()}
            }
        }};dialog.show()
    }
    private fun passwordDialog(title:String,onPassword:(CharArray)->Unit){
        val field=EditText(this).apply{setSingleLine(true);inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;hint="En az 8 karakter"}
        val dialog=AlertDialog.Builder(this).setTitle(title).setMessage("Kişi ve nesne eşleşme yedeği şifreli olarak saklanır. Parolanızı unutmayın.").setView(field).setPositiveButton("Devam",null).setNegativeButton("Vazgeç",null).create()
        dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            if(field.text.length<8){field.error="En az 8 karakter";return@setOnClickListener}
            val pass=field.text.toString().toCharArray();field.text.clear();dialog.dismiss();onPassword(pass)
        }};dialog.show()
    }
    private fun exportEnrollments(){
        if(enrollments.all().isEmpty()){toast("Dışarı aktarılacak tanıt kaydı yok");return}
        passwordDialog("Yedek parolası"){pass->worker.execute{
            try{val data=enrollments.encrypt(pass);runOnUiThread{pendingBackup=data;backupPicker.launch("SmartCam-Tanit.smartcam")}}
            catch(e:Exception){runOnUiThread{toast("Yedek oluşturulamadı: ${e.message}")}}finally{pass.fill('\u0000')}
        }}
    }
    private fun importEnrollments(uri:Uri){
        passwordDialog("Yedek parolasını girin"){pass->worker.execute{
            try{
                val incoming=contentResolver.openInputStream(uri)?.use{enrollments.decrypt(it,pass)}?:error("Dosya açılamadı")
                runOnUiThread{
                    AlertDialog.Builder(this).setTitle("Tanıt kayıtlarını içeri aktar").setMessage(if(enrollments.loadError!=null)"Tanıt kasası açılamıyor. ${incoming.size} kayıtlı yedek ile kasayı yeniden oluşturmak ister misiniz?"else"${incoming.size} kayıt bulundu. Aynı kimlikli kayıtlar güncellenecek, diğerleri korunacak.")
                        .setPositiveButton("İçeri aktar"){_,_->try{
                            val merged=(enrollments.all()+incoming).associateBy{it.id}.values.toList()
                            enrollments.save(merged,restoreAfterFailure=enrollments.loadError!=null);toast("Tanıt kayıtları içeri aktarıldı");enrollmentMenu()
                        }catch(e:Exception){toast(e.message?:"İçeri aktarma başarısız")}}.setNegativeButton("Vazgeç",null).show()
                }
            }catch(e:Exception){runOnUiThread{toast("Yedek açılamadı: parola veya dosya hatalı")}}
            finally{pass.fill('\u0000')}
        }}
    }
    private fun toast(s: String) { Toast.makeText(this,s,Toast.LENGTH_SHORT).show() }
    private fun reportError(e: Throwable) {
        Log.e("AkilliKamera", "Kamera veya model hatası", e)
        runOnUiThread { if(!isDestroyed) {
            if(live)stopSource()
            if(imageSource==ImageSource.PHOTO && lastFrame==null)imageSource=ImageSource.NONE
            finishRecording();updateButtons()
            status.text="Analiz hatası: ${e.javaClass.simpleName} • ${e.message?.take(100).orEmpty()}"
        } }
    }
    override fun onStart(){
        super.onStart()
        foreground=true
        if(::history.isInitialized && live && resumeRecording){history.resume()}
        updateButtons()
        resumeRecording=false
        if(lastFrame!=null)speakIfEnabled()
    }
    override fun onStop() {
        foreground=false
        updateButtons()
        try{speech?.stop()}catch(e:Exception){Log.w("AkilliKamera","Ses durdurma",e)}
        lastSpoken="";lastSpeakTime=0
        resumeRecording=live && history.recording
        finishRecording();super.onStop()
    }
    override fun onDestroy() {
        finishRecording();stopSource();displayFrame(null,emptyList()); worker.execute { detector?.close(); detector=null;personal?.close();personal=null }; worker.shutdown()
        try { speech?.stop(); speech?.shutdown() } catch(e: Exception) { Log.w("AkilliKamera","Ses motoru kapatma",e) }
        speech=null; super.onDestroy()
    }
    inner class FrameView(context: Context): View(context) {
        private var frame: Bitmap?=null
        private var boxes=emptyList<Finding>()
        private var crossing=false
        private var position=.5f
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        private val dest=RectF()
        fun setFrame(b: Bitmap?, f: List<Finding>, cross: Boolean,l: Float){frame=b?.takeUnless { it.isRecycled }; boxes=f; crossing=cross; position=l; invalidate()}
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val bitmap=frame
            if(bitmap==null || bitmap.isRecycled) {
                paint.color=Color.WHITE; paint.textSize=dp(14).toFloat(); paint.style=Paint.Style.FILL; paint.textAlign=Paint.Align.CENTER
                canvas.drawText("Kamera / fotoğraf",width/2f,height/2f,paint); paint.textAlign=Paint.Align.LEFT
                return
            }
            val s=min(width.toFloat()/bitmap.width,height.toFloat()/bitmap.height)
            val w=bitmap.width*s; val h=bitmap.height*s
            dest.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
            paint.style=Paint.Style.FILL; paint.isFilterBitmap=true; canvas.drawBitmap(bitmap,null,dest,paint)
            for(f in boxes.filterNot{it.suggestion}) {
                val r=RectF(dest.left+f.l*w,dest.top+f.t*h,dest.left+f.r*w,dest.top+f.b*h)
                paint.color=0xff22c55e.toInt(); paint.strokeWidth=dp(2).toFloat(); paint.style=Paint.Style.STROKE
                canvas.drawRect(r,paint)
                val label=f.name + (f.confidence?.let{" %${(it*100).roundToInt()}"} ?: "")
                paint.style=Paint.Style.FILL; paint.textSize=dp(11).toFloat()
                val y=max(dest.top+dp(15),r.top)
                val right=min(dest.right,r.left+paint.measureText(label)+dp(7))
                paint.color=Color.WHITE;canvas.drawRect(r.left,y-dp(15),right,y,paint);paint.color=0xff22c55e.toInt();paint.style=Paint.Style.STROKE;canvas.drawRect(r.left,y-dp(15),right,y,paint);paint.style=Paint.Style.FILL;paint.color=Color.BLACK
                canvas.drawText(label,r.left+dp(3),y-dp(3),paint)
            }
            if(crossing){paint.color=0xffef4444.toInt();paint.strokeWidth=dp(3).toFloat();canvas.drawLine(dest.left+position*w,dest.top,dest.left+position*w,dest.bottom,paint)}
        }
        private val gestures=GestureDetector(context,object:GestureDetector.SimpleOnGestureListener(){
            override fun onDown(e:MotionEvent)=true
            override fun onDoubleTap(e:MotionEvent):Boolean {toggleExpanded();return true}
            override fun onSingleTapConfirmed(e:MotionEvent):Boolean {
                if(crossing && dest.width()>0){
                    line=((e.x-dest.left)/dest.width()).coerceIn(.1f,.9f);position=line
                    worker.execute{counter.discardTracks()};invalidate()
                }
                performClick();return true
            }
        })
        override fun onTouchEvent(event:MotionEvent):Boolean {gestures.onTouchEvent(event);return true}
        override fun performClick(): Boolean { super.performClick(); return true }
    }
}
