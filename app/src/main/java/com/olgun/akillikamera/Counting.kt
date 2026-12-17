package com.olgun.akillikamera

import kotlin.math.*

data class Finding(val name: String, val confidence: Float?, val l: Float, val t: Float, val r: Float, val b: Float, val suggestion:Boolean=false) {
    val x get() = (l+r)/2
    val y get() = (t+b)/2
}
/** Independent switches allow recognition, small-part counting and crossing simultaneously. */
data class DetectionModes(val recognize:Boolean=true,val small:Boolean=false,val crossing:Boolean=false) {
    val any get()=recognize||small||crossing
    fun toggle(index:Int)=when(index){0->copy(recognize=!recognize);1->copy(small=!small);2->copy(crossing=!crossing);else->this}
}
fun overlap(a:Finding,b:Finding):Float {
    val intersection=(min(a.r,b.r)-max(a.l,b.l)).coerceAtLeast(0f)*(min(a.b,b.b)-max(a.t,b.t)).coerceAtLeast(0f)
    val areaA=(a.r-a.l)*(a.b-a.t);val areaB=(b.r-b.l)*(b.b-b.t)
    return if(areaA+areaB-intersection>0) intersection/(areaA+areaB-intersection) else 0f
}
fun intersectionOverSmaller(a:Finding,b:Finding):Float{
    val intersection=(min(a.r,b.r)-max(a.l,b.l)).coerceAtLeast(0f)*(min(a.b,b.b)-max(a.t,b.t)).coerceAtLeast(0f)
    val smaller=min((a.r-a.l)*(a.b-a.t),(b.r-b.l)*(b.b-b.t))
    return if(smaller>0)intersection/smaller else 0f
}
fun combineFindings(recognized:List<Finding>,small:List<Finding>):List<Finding> =
    recognized+small.filter{ candidate->recognized.none{ known->overlap(candidate,known)>.35f } }
fun mergeDetections(items:List<Finding>):List<Finding> {
    val result=mutableListOf<Finding>()
    for(f in items.sortedByDescending{it.confidence?:0f}) {
        if(f.r<=f.l || f.b<=f.t || f.name.isBlank() || f.name=="???")continue
        if(result.none{other->
            val iou=overlap(other,f)
            val same=other.name==f.name
            val ratio=min((other.r-other.l)*(other.b-other.t),(f.r-f.l)*(f.b-f.t))/max((other.r-other.l)*(other.b-other.t),(f.r-f.l)*(f.b-f.t))
            val coverage=intersectionOverSmaller(other,f)
            // Strongly overlapping labels often describe the same instance. Do not
            // suppress a much smaller, independently localized item (e.g. phone in hand).
            iou>.75f || (same && (iou>.4f || ratio>.30f && coverage>.85f)) ||
                (!same && (iou>.60f || ratio>.40f && coverage>.80f))
        }) result.add(f)
    }
    return result
}
data class Passage(val forward: Int = 0, val backward: Int = 0)
/** Predicted-centroid association with bounding-box overlap, global one-to-one
 * assignment, label continuity and a dead zone around the counting line. */
class CrossingCounter {
    private data class Track(var finding:Finding,var last:Long,var stableSide:Int,
        var vx:Float=0f,var vy:Float=0f,var hits:Int=1,var pendingSide:Int=0,var pendingHits:Int=0)
    private data class Candidate(val track:Int,val detection:Int,val cost:Float)
    private val tracks=mutableListOf<Track>()
    private val totals=linkedMapOf<String,Passage>()
    private fun side(x:Float,line:Float)=when{ x<line-.045f->-1;x>line+.045f->1;else->0 }
    fun reset(){tracks.clear();totals.clear()}
    fun discardTracks(){tracks.clear()}
    fun snapshot()=totals.toMap()
    fun update(findings:List<Finding>,timeMs:Long,line:Float):Map<String,Passage>{
        tracks.removeAll{timeMs-it.last>2400 || timeMs<it.last}
        val candidates=mutableListOf<Candidate>()
        for((i,tr) in tracks.withIndex()){
            val dt=(timeMs-tr.last).coerceIn(1,1600).toFloat()
            val dx=(tr.vx*dt).coerceIn(-.35f,.35f);val dy=(tr.vy*dt).coerceIn(-.35f,.35f)
            val predicted=tr.finding.copy(l=tr.finding.l+dx,r=tr.finding.r+dx,t=tr.finding.t+dy,b=tr.finding.b+dy)
            for((j,f) in findings.withIndex()){
                val d=hypot(f.x-predicted.x,f.y-predicted.y)
                val iou=overlap(predicted,f)
                val same=tr.finding.name==f.name
                val allowed=if(same)d<.31f || iou>.1f else d<.07f && iou>.55f
                if(allowed)candidates.add(Candidate(i,j,d*.75f+(1f-iou)*.20f+(if(same)0f else .25f)))
            }
        }
        val usedTracks=mutableSetOf<Int>();val usedDetections=mutableSetOf<Int>()
        for(c in candidates.sortedBy{it.cost}){
            if(c.track in usedTracks || c.detection in usedDetections)continue
            usedTracks.add(c.track);usedDetections.add(c.detection)
            val tr=tracks[c.track];val f=findings[c.detection]
            val dt=(timeMs-tr.last).coerceAtLeast(1).toFloat()
            val nx=(f.x-tr.finding.x)/dt;val ny=(f.y-tr.finding.y)/dt
            tr.vx=(tr.vx*.45f+nx*.55f).coerceIn(-.0015f,.0015f)
            tr.vy=(tr.vy*.45f+ny*.55f).coerceIn(-.0015f,.0015f)
            tr.hits++
            val current=side(f.x,line)
            if(current!=0 && tr.stableSide==0){tr.stableSide=current}
            else if(current!=0 && current!=tr.stableSide){
                if(tr.pendingSide==current)tr.pendingHits++ else {tr.pendingSide=current;tr.pendingHits=1}
                // Strong displacement outside the dead zone or two corroborating frames.
                val strong=abs(f.x-line)>=.095f && tr.hits>=3
                if(tr.pendingHits>=2 || strong){
                    val name=if(tr.finding.name=="İnsan" && f.name!="İnsan")f.name else tr.finding.name
                    val old=totals[name]?:Passage()
                    totals[name]=if(current==1)old.copy(forward=old.forward+1)else old.copy(backward=old.backward+1)
                    tr.stableSide=current;tr.pendingHits=0;tr.pendingSide=0
                }
            }else if(current==tr.stableSide){tr.pendingHits=0;tr.pendingSide=0}
            val stableName=if(tr.finding.name!="İnsan" && f.name=="İnsan")tr.finding.name else f.name
            tr.finding=f.copy(name=stableName);tr.last=timeMs
        }
        findings.forEachIndexed{j,f->if(j !in usedDetections)tracks.add(Track(f,timeMs,side(f.x,line)))}
        return snapshot()
    }
}
object SmallCounter {
    // Assumes a plain background, separate non-touching foreground pieces.
    fun count(pixels: IntArray, w: Int, h: Int, label: String, threshold: Int, minArea: Int): List<Finding> {
        require(w > 0 && h > 0 && pixels.size == w*h)
        fun red(c: Int) = c shr 16 and 255
        fun green(c: Int) = c shr 8 and 255
        fun blue(c: Int) = c and 255
        val edge = (0 until w step 3).flatMap { listOf(pixels[it], pixels[(h-1)*w+it]) } +
            (0 until h step 3).flatMap { listOf(pixels[it*w], pixels[it*w+w-1]) }
        fun median(f: (Int)->Int) = edge.map(f).sorted()[edge.size/2]
        val r = median(::red); val g = median(::green); val b = median(::blue)
        val mask = BooleanArray(pixels.size) { i ->
            val c = pixels[i]
            maxOf(abs(red(c)-r),abs(green(c)-g),abs(blue(c)-b)) >= threshold
        }
        val queue = IntArray(pixels.size)
        val results = ArrayList<Finding>()
        for (i in mask.indices) if (mask[i]) {
            var head = 0; var tail = 0
            var minX = w; var minY = h; var maxX = 0; var maxY = 0
            var edgeTouch = false
            fun push(index: Int) { if (mask[index]) { mask[index] = false; queue[tail++] = index } }
            push(i)
            while (head < tail) {
                val p = queue[head++]; val x = p % w; val y = p / w
                minX = min(minX,x); minY = min(minY,y); maxX = max(maxX,x); maxY = max(maxY,y)
                if (x == 0 || y == 0 || x == w-1 || y == h-1) edgeTouch = true
                if (x > 0) push(p-1); if (x < w-1) push(p+1)
                if (y > 0) push(p-w); if (y < h-1) push(p+w)
            }
            if (!edgeTouch && tail >= minArea && tail < pixels.size/3) {
                results.add(Finding(label,null,minX.toFloat()/w,minY.toFloat()/h,(maxX+1f)/w,(maxY+1f)/h))
            }
        }
        return results
    }
}
object TurkishLabels {
    private val labels = mapOf(
        "person" to "İnsan", "bicycle" to "Bisiklet", "car" to "Araba", "motorcycle" to "Motosiklet",
        "airplane" to "Uçak", "bus" to "Otobüs", "train" to "Tren", "truck" to "Kamyon", "boat" to "Tekne",
        "traffic light" to "Trafik ışığı", "fire hydrant" to "Yangın musluğu", "stop sign" to "Dur levhası",
        "parking meter" to "Parkmetre", "bench" to "Bank", "bird" to "Kuş", "cat" to "Kedi", "dog" to "Köpek",
        "horse" to "At", "sheep" to "Koyun", "cow" to "İnek", "elephant" to "Fil", "bear" to "Ayı",
        "zebra" to "Zebra", "giraffe" to "Zürafa", "backpack" to "Sırt çantası", "umbrella" to "Şemsiye",
        "handbag" to "Çanta", "tie" to "Kravat", "suitcase" to "Bavul", "frisbee" to "Frizbi",
        "skis" to "Kayak", "snowboard" to "Snowboard", "sports ball" to "Top", "kite" to "Uçurtma",
        "baseball bat" to "Beyzbol sopası", "baseball glove" to "Beyzbol eldiveni", "skateboard" to "Kaykay",
        "surfboard" to "Sörf tahtası", "tennis racket" to "Tenis raketi", "bottle" to "Şişe",
        "wine glass" to "Kadeh", "cup" to "Fincan", "fork" to "Çatal", "knife" to "Bıçak", "spoon" to "Kaşık",
        "bowl" to "Kase", "banana" to "Muz", "apple" to "Elma", "sandwich" to "Sandviç", "orange" to "Portakal",
        "broccoli" to "Brokoli", "carrot" to "Havuç", "hot dog" to "Sosisli", "pizza" to "Pizza",
        "donut" to "Donut", "cake" to "Pasta", "chair" to "Sandalye", "couch" to "Koltuk", "sofa" to "Koltuk",
        "potted plant" to "Saksı bitkisi", "bed" to "Yatak", "dining table" to "Masa", "table" to "Masa",
        "toilet" to "Klozet", "tv" to "Televizyon", "laptop" to "Dizüstü bilgisayar", "mouse" to "Fare",
        "remote" to "Kumanda", "keyboard" to "Klavye", "cell phone" to "Telefon", "microwave" to "Mikrodalga",
        "oven" to "Fırın", "toaster" to "Ekmek kızartıcı", "sink" to "Lavabo", "refrigerator" to "Buzdolabı",
        "book" to "Kitap", "clock" to "Saat", "vase" to "Vazo", "scissors" to "Makas",
        "teddy bear" to "Oyuncak ayı", "hair drier" to "Saç kurutucu", "toothbrush" to "Diş fırçası",
        "bath towel" to "Havlu", "handkerchief" to "Mendil", "pillow" to "Yastık", "quilt" to "Yorgan", "notebook" to "Defter", "desktop computer" to "Masaüstü bilgisayar", "computer keyboard" to "Klavye", "coffee mug" to "Kupa", "water bottle" to "Su şişesi", "doormat" to "Paspas", "rug" to "Halı", "carpet" to "Halı", "sandal" to "Sandalet", "running shoe" to "Spor ayakkabı", "ballpoint" to "Tükenmez kalem", "fountain pen" to "Dolma kalem", "pencil box" to "Kalem kutusu", "slipper" to "Terlik", "bead" to "Boncuk", "pencil" to "Kalem", "pen" to "Kalem"
    )
    fun translate(name: String) = labels[name.lowercase().trim().replace('_',' ')] ?: labels[name.substringBefore(",").lowercase().trim().replace('_',' ')] ?: name.substringBefore(",")
}
