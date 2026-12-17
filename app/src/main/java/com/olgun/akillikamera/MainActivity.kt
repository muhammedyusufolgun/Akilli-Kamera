package com.olgun.akillikamera

import android.Manifest
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.media.MediaMetadataRetriever
import android.speech.tts.TextToSpeech
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
    private lateinit var details: TextView
    private lateinit var scroll: ScrollView
    private var speech: TextToSpeech? = null
    private var initializingSpeech = false
    private var speechReady = false
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var detector: FrameDetector? = null // worker thread only
    private val counter = CrossingCounter() // worker thread only
    @Volatile private var generation = 0
    @Volatile private var live = false
    @Volatile private var mode = 0
    @Volatile private var line = .5f
    @Volatile private var label = "Nesne"
    @Volatile private var threshold = 50
    @Volatile private var minArea = 12
    @Volatile private var confidence = .45f
    private var front = false
    private var findings = emptyList<Finding>()
    private var passages = emptyMap<String, Passage>()
    private var lastFrame: Bitmap? = null
    private var pendingExport = ""
    private var currentSource = "Kamera"
    private var lastSpoken = ""
    private var lastSpeakTime = 0L
    private var speakAuto = false
    private val modelFile get() = File(filesDir,"custom.tflite")
    private val historyFile get() = File(filesDir,"sayim.csv")
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else status.text = "Kamera izni verilmedi. Fotoğraf veya video seçebilirsiniz."
    }
    private val photoPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { analyzePhoto(it) } }
    private val videoPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { analyzeVideo(it) } }
    private val modelPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { importModel(it) } }
    private val exportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) try {
            contentResolver.openOutputStream(uri)?.use { it.write(pendingExport.toByteArray(Charsets.UTF_8)) }
                ?: error("Dosya açılamadı")
            toast("CSV kaydedildi")
        } catch (e: Exception) { toast("Dışa aktarma başarısız: ${e.message}") }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = bg; window.navigationBarColor = bg
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        buildUi()
        status.text = "Hazır • Başlamak için Kamera, Fotoğraf veya Video seçin"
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
        text=title; isAllCaps=false; textSize=13f; setTextColor(blue); background=rounded(Color.WHITE,0xffcbd5e1.toInt())
        minHeight=dp(42); minimumHeight=dp(42); setPadding(dp(8),dp(6),dp(8),dp(6))
        setOnClickListener { action() }
    }
    private fun buttons(vararg entries: Pair<String,()->Unit>) = LinearLayout(this).apply {
        orientation=LinearLayout.HORIZONTAL
        entries.forEach { (name,action) -> addView(button(name,action),LinearLayout.LayoutParams(0,dp(44),1f).apply { setMargins(dp(2),dp(3),dp(2),dp(3)) }) }
    }
    private fun buildUi() {
        root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(dp(8),dp(4),dp(8),dp(4)) }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, inset ->
            val bars = inset.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(8)+bars.left,dp(4)+bars.top,dp(8)+bars.right,dp(4)+bars.bottom)
            inset
        }
        val header = LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL; setBackgroundColor(Color.WHITE); setPadding(dp(8),dp(4),dp(8),dp(4)) }
        val logo = ImageView(this).apply { setImageResource(com.olgun.akillikamera.R.drawable.ic_camera) }
        header.addView(logo,LinearLayout.LayoutParams(dp(38),dp(38)))
        val titles = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; addView(text("Akıllı Kamera",20,blue,true)); addView(text("Nesne tanıma • Sayma • Hareket",11,muted)) }
        header.addView(titles,LinearLayout.LayoutParams(0,-2,1f))
        header.addView(text("OLGUN",12,muted,true))
        root.addView(header)
        status = text("Kamera hazırlanıyor…",12,muted)
        root.addView(status)
        body=LinearLayout(this)
        root.addView(body, LinearLayout.LayoutParams(-1,0,1f))
        surface=FrameView(this).apply { setBackgroundColor(0xff0f172a.toInt()) }
        panel=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(4),dp(4),dp(4),dp(4)) }
        scroll=ScrollView(this).apply { isFillViewport=true; addView(panel) }
        val modes = Spinner(this)
        modes.adapter = ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("Nesne tanıma", "Küçük nesne sayma", "Hareket / geçiş sayacı"))
        panel.addView(modes,LinearLayout.LayoutParams(-1,dp(48)))
        // Listener can run during initial layout. Initialize all referenced views first.
        val modeListener = object: AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) {}
            override fun onItemSelected(parent: AdapterView<*>?,view: View?,position: Int,id: Long) {
                if(mode != position) {
                    mode=position; generation++; passages=emptyMap(); findings=emptyList()
                    worker.execute { counter.reset() }
                    surface.setFrame(lastFrame,emptyList(),mode==2,line); refresh()
                    status.text=if(live) "Canlı kamera • ${modes.selectedItem}" else "Mod seçildi • Kamerayı veya dosyayı açın"
                }
                details.text=when(position) {
                    1 -> "Düz ve tek renkli zeminde parçaları ayırın. Ayarlar'dan nesne adını, kontrastı ve asgari alanı seçin."
                    2 -> "Sabit kamera kullanın. Kırmızı çizgiye dokunarak yerini değiştirin. Geçişler iki yönde sayılır."
                    else -> "Ekrandaki anlık nesneler sayılır; model yalnızca eğitildiği sınıfları tanır."
                }
            }
        }
        panel.addView(buttons("Kamera" to { startCamera() },"Kamera çevir" to { front=!front; startCamera() },"Dondur" to { stopSource(); status.text="Görüntü donduruldu" }))
        panel.addView(buttons("Fotoğraf" to { photoPicker.launch("image/*") },"Video" to { videoPicker.launch("video/*") },"Ayarlar" to { settings() }))
        summary=text("Toplam: 0 nesne",22,blue,true)
        panel.addView(summary)
        results=text("Henüz nesne tespit edilmedi.",15,ink)
        results.setBackground(rounded(Color.WHITE,0xffe2e8f0.toInt()))
        panel.addView(results)
        details=text("Ekrandaki anlık nesneler sayılır; model yalnızca eğitildiği sınıfları tanır.",12,muted)
        panel.addView(details)
        panel.addView(buttons("Sesli oku" to { speak(true) },"Kaydet" to { saveHistory() },"Sıfırla" to { resetCounts() }))
        panel.addView(buttons("Geçmiş" to { showHistory() },"Excel / CSV" to { exportHistory() },"Model" to { modelMenu() }))
        panel.addView(text("Çevrimdışı • Görüntüler telefonda işlenir",11,muted))
        root.addView(text("Muhammed Yusuf OLGUN",11,muted).apply { gravity=Gravity.CENTER })
        layoutBody()
        modes.onItemSelectedListener = modeListener
        setContentView(root)
    }
    private fun layoutBody() {
        body.removeAllViews()
        val landscape=resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE
        body.orientation=if(landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if(landscape) {
            body.addView(surface,LinearLayout.LayoutParams(0,-1,1.2f))
            body.addView(scroll,LinearLayout.LayoutParams(0,-1,1f))
        } else {
            body.addView(surface,LinearLayout.LayoutParams(-1,0,1.1f))
            body.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        }
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        layoutBody()
        analysis?.targetRotation = window.decorView.display?.rotation ?: Surface.ROTATION_0
        worker.execute { counter.discardTracks() }
    }
    private fun startCamera() {
        if (ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) {
            cameraPermission.launch(Manifest.permission.CAMERA); return
        }
        stopSource()
        val token=generation
        currentSource="Kamera"; live=true
        status.text="Kamera açılıyor…"
        val future=try { ProcessCameraProvider.getInstance(this) } catch(e: Exception) {
            live=false; reportError(e); return
        } catch(e: LinkageError) { live=false; reportError(e); return }
        future.addListener({
            if(token!=generation || !live || isDestroyed) return@addListener
            try {
                val p=future.get(); provider=p
                val selector=if(front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val a=ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setTargetResolution(android.util.Size(960,720))
                    .setTargetRotation(window.decorView.display?.rotation ?: Surface.ROTATION_0).build()
                a.setAnalyzer(worker) { proxy ->
                    try {
                        if(live) {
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
                status.text="Canlı kamera • Çevrimdışı"
            } catch(e: Exception) { live=false; reportError(e) } catch(e: LinkageError) { live=false; reportError(e) }
        },ContextCompat.getMainExecutor(this))
    }
    private fun stopSource() {
        live=false; generation++
        try { analysis?.clearAnalyzer(); provider?.unbindAll() } catch(e: Exception) { Log.w("AkilliKamera", "Kamera durdurma", e) }
        analysis=null
        if (!worker.isShutdown) worker.execute { counter.discardTracks() }
    }
    private fun createDetector(custom: File?=null): FrameDetector = FrameDetector.create(this, custom)
    private fun processFrame(bitmap: Bitmap,token: Int,time: Long,track: Boolean) {
        if(token!=generation || isDestroyed) return
        val m=mode
        val found=if(m==1) {
            val scale=min(1f,800f/max(bitmap.width,bitmap.height))
            val reduced=Bitmap.createScaledBitmap(bitmap,max(1,(bitmap.width*scale).roundToInt()),max(1,(bitmap.height*scale).roundToInt()),true)
            val pixels=IntArray(reduced.width*reduced.height)
            reduced.getPixels(pixels,0,reduced.width,0,0,reduced.width,reduced.height)
            val list=SmallCounter.count(pixels,reduced.width,reduced.height,label,threshold,minArea)
            if(reduced!==bitmap) reduced.recycle()
            list
        } else {
            val d=detector ?: createDetector(modelFile.takeIf { it.exists() }).also { detector=it }
            d.find(bitmap, confidence)
        }
        if(token!=generation) return
        val pass=if(m==2 && track) counter.update(found,time,line) else counter.snapshot()
        runOnUiThread {
            if(token==generation && !isDestroyed && !bitmap.isRecycled) {
                lastFrame=bitmap; findings=found; passages=pass
                surface.setFrame(bitmap,found,m==2,line); refresh()
                if(speakAuto && live) speak(false)
            }
        }
    }
    private fun refresh() {
        if(mode==2) {
            val f=passages.values.sumOf{it.forward}; val b=passages.values.sumOf{it.backward}
            summary.text="Toplam geçiş: ${f+b}  •  → $f  ← $b"
            results.text=if(passages.isEmpty()) "Henüz çizgi geçişi yok. Görünen: ${findings.size}" else
                passages.entries.joinToString("\n"){ (n,p)->"$n     → ${p.forward}  ← ${p.backward}" }
        } else {
            summary.text="Toplam: ${findings.size} nesne"
            results.text=if(findings.isEmpty()) "Nesne tespit edilmedi." else findings.groupBy{it.name}.entries.sortedByDescending{it.value.size}.joinToString("\n"){(n,v)->
                val score=v.mapNotNull{it.confidence}.takeIf{it.isNotEmpty()}?.average()?.times(100)?.roundToInt()
                "$n     ${v.size} adet"+(score?.let{"  •  %$it"} ?: "")
            }
        }
    }
    private fun resetCounts() {
        generation++; worker.execute { counter.reset() }
        findings=emptyList(); passages=emptyMap(); refresh(); surface.setFrame(lastFrame,emptyList(),mode==2,line)
        toast("Sayaç sıfırlandı")
    }
    private fun analyzePhoto(uri: Uri) {
        stopSource(); val token=generation; currentSource="Fotoğraf"; status.text="Fotoğraf inceleniyor…"
        worker.execute {
            try {
                val src=ImageDecoder.createSource(contentResolver,uri)
                val bitmap=ImageDecoder.decodeBitmap(src) { decoder,info,_ ->
                    decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                    val s=min(1f,1280f/max(info.size.width,info.size.height))
                    decoder.setTargetSize(max(1,(info.size.width*s).roundToInt()),max(1,(info.size.height*s).roundToInt()))
                }
                processFrame(bitmap,token,0,false)
                runOnUiThread { if(token==generation) status.text="Fotoğraf analizi • Tamamlandı" }
            } catch(e: Exception) { reportError(e) } catch(e: LinkageError) { reportError(e) }
        }
    }
    private fun analyzeVideo(uri: Uri) {
        stopSource(); val token=generation; currentSource="Video"; status.text="Video inceleniyor… Dondur ile durdurun."
        worker.execute {
            val retriever=MediaMetadataRetriever()
            try {
                counter.reset(); retriever.setDataSource(this,uri)
                val duration=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: error("Video süresi okunamadı")
                var ms=0L
                while(ms<duration && token==generation) {
                    val frame=retriever.getFrameAtTime(ms*1000,MediaMetadataRetriever.OPTION_CLOSEST)
                    if(frame!=null) {
                        val s=min(1f,960f/max(frame.width,frame.height))
                        val resized=Bitmap.createScaledBitmap(frame,max(1,(frame.width*s).roundToInt()),max(1,(frame.height*s).roundToInt()),true)
                        if(resized!==frame) frame.recycle()
                        processFrame(resized,token,ms,true)
                    }
                    val percent=(ms*100/max(1L,duration)).toInt()
                    runOnUiThread { if(token==generation) status.text="Video analizi • %$percent" }
                    ms+=200
                }
                runOnUiThread { if(token==generation) status.text="Video analizi • Tamamlandı (0,2 sn örnekleme)" }
            } catch(e: Exception) { reportError(e) } catch(e: LinkageError) { reportError(e) } finally { retriever.release() }
        }
    }
    private fun settings() {
        val box=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(8),dp(20),dp(8)) }
        val name=EditText(this).apply { setText(label); hint="Örn. Boncuk, Kalem"; setSingleLine(true) }
        box.addView(text("Küçük nesne adı")); box.addView(name)
        fun slider(title: String,initial: Int,max: Int,min: Int=0): SeekBar {
            val caption=text("$title: $initial"); box.addView(caption)
            return SeekBar(this).apply { this.max=max-min; progress=initial-min; setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?,p: Int,from: Boolean){ caption.text="$title: ${p+min}" }
                override fun onStartTrackingTouch(s: SeekBar?){}; override fun onStopTrackingTouch(s: SeekBar?){}
            }); box.addView(this) }
        }
        val c=slider("Model güven eşiği (%)",(confidence*100).roundToInt(),90,15)
        val t=slider("Zemin kontrast eşiği",threshold,150,10)
        val a=slider("Asgari parça alanı (piksel)",minArea,500,3)
        val auto=CheckBox(this).apply { text="Değişiklikte otomatik sesli oku"; isChecked=speakAuto }; box.addView(auto)
        AlertDialog.Builder(this).setTitle("Algılama ayarları").setView(box).setPositiveButton("Uygula") { _,_->
            label=name.text.toString().trim().take(40).ifBlank{"Nesne"}; confidence=(c.progress+15)/100f; threshold=t.progress+10; minArea=a.progress+3; speakAuto=auto.isChecked
        }.setNegativeButton("Vazgeç",null).show()
    }
    private fun modelMenu() {
        AlertDialog.Builder(this).setTitle("Nesne modeli").setMessage("Standart model 80 COCO sınıfını tanır. Halı, terlik, boncuk ve kalem gibi yeni sınıflar için dışarıda eğitilmiş, etiket metadata'lı uyumlu TFLite nesne algılama modeli içe aktarılabilir. Telefonda model eğitimi yapılmaz.")
            .setPositiveButton("Model seç") { _,_-> modelPicker.launch("*/*") }
            .setNeutralButton("Standart modele dön") { _,_-> stopSource(); worker.execute {
                detector?.close(); detector=null; modelFile.delete()
                runOnUiThread { toast("Standart model etkin"); startCamera() }
            }}.setNegativeButton("Kapat",null).show()
    }
    private fun importModel(uri: Uri) {
        stopSource(); status.text="Özel model doğrulanıyor…"
        worker.execute {
            val tmp=File(filesDir,"validate.tflite")
            try {
                contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { out ->
                    val buffer=ByteArray(65536); var total=0L
                    while(true) { val n=input.read(buffer); if(n<0) break; total+=n; require(total<=100L*1024*1024){"Model 100 MB sınırını aşıyor"}; out.write(buffer,0,n) }
                }} ?: error("Dosya açılamadı")
                val candidate=createDetector(tmp)
                try { check(tmp.renameTo(modelFile)) {"Model kaydedilemedi"} } catch(e: Exception) { candidate.close(); throw e }
                detector?.close(); detector=candidate
                runOnUiThread { toast("Özel model etkin"); startCamera() }
            } catch(e: Exception) { reportError(e) } catch(e: LinkageError) { reportError(e) } finally { tmp.delete() }
        }
    }
    private fun speak(manual: Boolean) {
        if (speech == null) {
            if (initializingSpeech) return
            initializingSpeech = true
            try {
                // OnInit may be invoked before the constructor returns. Queue on the view.
                speech = TextToSpeech(applicationContext) { code ->
                    root.post {
                        initializingSpeech = false
                        if (isDestroyed) return@post
                        try {
                            val engine = speech
                            val voice = if (code == TextToSpeech.SUCCESS) engine?.voices?.firstOrNull {
                                it.locale.language=="tr" && !it.isNetworkConnectionRequired
                            } else null
                            speechReady = voice != null
                            if (voice != null) engine?.voice = voice
                            if (speechReady) speak(manual)
                            else if (manual) toast("Türkçe çevrimdışı ses bulunamadı. Telefonun sesli okuma ayarlarını kontrol edin.")
                        } catch (e: Exception) {
                            speechReady = false
                            Log.w("AkilliKamera", "Ses motoru hazırlama", e)
                            if (manual) toast("Ses motoru açılamadı")
                        }
                    }
                }
            } catch (e: Exception) {
                initializingSpeech = false
                if (manual) toast("Ses motoru açılamadı")
            }
            return
        }
        if(!speechReady) { if(manual) toast("Türkçe çevrimdışı TTS sesi bulunamadı. Telefonun sesli okuma ayarlarından yükleyin."); return }
        val message=if(mode==2) "Toplam geçiş ${passages.values.sumOf{it.forward+it.backward}}. "+passages.entries.joinToString{(n,p)->"$n, sağa ${p.forward}, sola ${p.backward}"} else
            if(findings.isEmpty()) "Nesne bulunamadı" else findings.groupingBy{it.name}.eachCount().entries.joinToString{(n,count)->"$count adet $n"}
        val now=SystemClock.elapsedRealtime()
        if(manual || (message!=lastSpoken && now-lastSpeakTime>4000)) {
            try { speech?.speak(message,TextToSpeech.QUEUE_FLUSH,null,"sayim"); lastSpoken=message; lastSpeakTime=now }
            catch (e: Exception) { Log.w("AkilliKamera","Sesli okuma",e); if(manual) toast("Sesli okuma başarısız") }
        }
    }
    private fun csvQuote(value: String): String {
        val clean=if(value.firstOrNull() in listOf('=','+','-','@','\t','\r')) "'"+value else value
        return "\"" + clean.replace("\"","\"\"") + "\""
    }
    private fun csvRows(): String {
        val date=SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.US).format(Date())
        val items=if(mode==2) passages.entries.map{(n,p)->listOf(date,currentSource,"Geçiş",n,(p.forward+p.backward).toString(),p.forward.toString(),p.backward.toString())}
            else findings.groupingBy{it.name}.eachCount().entries.map{(n,c)->listOf(date,currentSource,if(mode==1)"Küçük nesne" else "Nesne",n,c.toString(),"","")}
        return items.joinToString("\r\n"){it.joinToString(";"){v->csvQuote(v)}}.let{if(it.isEmpty()) "" else it+"\r\n"}
    }
    private val csvHeader="Tarih;Kaynak;Mod;Nesne;Adet;Sağa;Sola\r\n"
    private fun saveHistory() {
        val rows=csvRows()
        if(rows.isEmpty()){toast("Kaydedilecek sayım yok");return}
        try { if(!historyFile.exists()) historyFile.writeText(csvHeader); historyFile.appendText(rows); toast("Sayım kaydedildi") } catch(e: Exception){ toast("Kayıt hatası: ${e.message}") }
    }
    private fun showHistory() {
        val content=if(historyFile.exists()) historyFile.readLines().drop(1).takeLast(100).joinToString("\n") else "Henüz kayıt yok."
        AlertDialog.Builder(this).setTitle("Sayım geçmişi (son 100 satır)").setMessage(content)
            .setNeutralButton("Temizle"){_,_->AlertDialog.Builder(this).setMessage("Tüm sayım geçmişi silinsin mi?").setPositiveButton("Sil"){_,_->historyFile.delete();toast("Geçmiş silindi")}.setNegativeButton("Vazgeç",null).show()}.setPositiveButton("Kapat",null).show()
    }
    private fun exportHistory() {
        AlertDialog.Builder(this).setTitle("Excel uyumlu CSV").setItems(arrayOf("Anlık sayım","Kayıtlı geçmiş")){_,which->
            pendingExport="\uFEFF"+if(which==0) csvHeader+csvRows() else if(historyFile.exists()) historyFile.readText() else csvHeader
            exportPicker.launch("Akilli-Kamera-Sayim.csv")
        }.show()
    }
    private fun toast(s: String) { Toast.makeText(this,s,Toast.LENGTH_SHORT).show() }
    private fun reportError(e: Throwable) {
        Log.e("AkilliKamera", "Kamera veya model hatası", e)
        runOnUiThread { if(!isDestroyed) {
            if(live) stopSource()
            status.text="Analiz hatası: ${e.javaClass.simpleName} • ${e.message?.take(100).orEmpty()}"
        } }
    }
    override fun onDestroy() {
        stopSource(); worker.execute { detector?.close(); detector=null }; worker.shutdown()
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
                canvas.drawText("Kamera / fotoğraf / video",width/2f,height/2f,paint); paint.textAlign=Paint.Align.LEFT
                return
            }
            val s=min(width.toFloat()/bitmap.width,height.toFloat()/bitmap.height)
            val w=bitmap.width*s; val h=bitmap.height*s
            dest.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
            paint.style=Paint.Style.FILL; paint.isFilterBitmap=true; canvas.drawBitmap(bitmap,null,dest,paint)
            for(f in boxes) {
                val r=RectF(dest.left+f.l*w,dest.top+f.t*h,dest.left+f.r*w,dest.top+f.b*h)
                paint.color=0xff22c55e.toInt(); paint.strokeWidth=dp(2).toFloat(); paint.style=Paint.Style.STROKE
                canvas.drawRect(r,paint)
                val label=f.name + (f.confidence?.let{" %${(it*100).roundToInt()}"} ?: "")
                paint.style=Paint.Style.FILL; paint.textSize=dp(11).toFloat()
                val y=max(dest.top+dp(15),r.top)
                val right=min(dest.right,r.left+paint.measureText(label)+dp(7))
                canvas.drawRect(r.left,y-dp(15),right,y,paint); paint.color=Color.BLACK
                canvas.drawText(label,r.left+dp(3),y-dp(3),paint)
            }
            if(crossing){paint.color=0xffef4444.toInt();paint.strokeWidth=dp(3).toFloat();canvas.drawLine(dest.left+position*w,dest.top,dest.left+position*w,dest.bottom,paint)}
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if(crossing && event.action==MotionEvent.ACTION_UP && dest.width()>0) {
                line=((event.x-dest.left)/dest.width()).coerceIn(.1f,.9f); position=line
                worker.execute { counter.discardTracks() }; invalidate(); performClick(); return true
            }
            return crossing
        }
        override fun performClick(): Boolean { super.performClick(); return true }
    }
}
