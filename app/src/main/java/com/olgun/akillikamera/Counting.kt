package com.olgun.akillikamera

import kotlin.math.*

data class Finding(val name: String, val confidence: Float?, val l: Float, val t: Float, val r: Float, val b: Float, val suggestion:Boolean=false) {
    val x get() = (l+r)/2
    val y get() = (t+b)/2
}
data class Passage(val forward: Int = 0, val backward: Int = 0)
class CrossingCounter {
    private data class Track(var finding: Finding, var last: Long, var side: Int)
    private val tracks = mutableListOf<Track>()
    private val totals = linkedMapOf<String, Passage>()
    private fun side(x: Float, line: Float) = when {
        x < line - .035f -> -1
        x > line + .035f -> 1
        else -> 0
    }
    fun reset() { tracks.clear(); totals.clear() }
    fun discardTracks() { tracks.clear() }
    fun snapshot() = totals.toMap()
    fun update(findings: List<Finding>, timeMs: Long, line: Float): Map<String, Passage> {
        tracks.removeAll { timeMs - it.last > 1100 || timeMs < it.last }
        val used = mutableSetOf<Int>()
        // Greedy nearest-centroid assignment, class-constrained and one-to-one.
        for (f in findings.sortedByDescending { it.confidence ?: 1f }) {
            val candidate = tracks.indices.filter { it !in used && tracks[it].finding.name == f.name }
                .map { i -> i to hypot(f.x-tracks[i].finding.x, f.y-tracks[i].finding.y) }
                .filter { it.second < .25f }.minByOrNull { it.second }?.first
            val s = side(f.x, line)
            if (candidate == null) {
                used.add(tracks.size); tracks.add(Track(f,timeMs,s)); continue
            }
            used.add(candidate)
            val tr = tracks[candidate]
            if (s != 0 && tr.side != 0 && s != tr.side) {
                val p = totals[f.name] ?: Passage()
                totals[f.name] = if (s == 1) p.copy(forward=p.forward+1) else p.copy(backward=p.backward+1)
            }
            if (s != 0) tr.side = s
            tr.finding = f; tr.last = timeMs
        }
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
        "doormat" to "Paspas", "rug" to "Halı", "carpet" to "Halı", "sandal" to "Sandalet", "running shoe" to "Spor ayakkabı", "ballpoint" to "Tükenmez kalem", "fountain pen" to "Dolma kalem", "pencil box" to "Kalem kutusu", "slipper" to "Terlik", "bead" to "Boncuk", "pencil" to "Kalem", "pen" to "Kalem"
    )
    fun translate(name: String) = labels[name.lowercase().trim().replace('_',' ')] ?: labels[name.substringBefore(",").lowercase().trim().replace('_',' ')] ?: name.substringBefore(",")
}
