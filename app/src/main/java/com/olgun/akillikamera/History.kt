package com.olgun.akillikamera

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.LocalDate
import java.text.Collator
import android.util.AtomicFile
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal val historyFormat=DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm",Locale.ROOT)

data class HistoryEntry(val name:String,val time:String?){
    val displayTime get()=time?:"—"
    fun dateTime():LocalDateTime?=time?.let{runCatching{LocalDateTime.parse(it,historyFormat)}.getOrNull()}
    /** Excel's date serial retains native chronological sorting and filtering. */
    fun excelDate():Double? = time?.let{
        runCatching{
            val dt=LocalDateTime.parse(it,historyFormat)
            ChronoUnit.DAYS.between(java.time.LocalDate.of(1899,12,30),dt.toLocalDate()).toDouble()+
                (dt.hour*60+dt.minute)/1440.0
        }.getOrNull()
    }
}

enum class HistorySort(val title:String){NEWEST("En yeni"),OLDEST("En eski"),NAME("Ada göre")}
data class HistoryFilter(val query:String="",val from:LocalDate?=null,val to:LocalDate?=null,val sort:HistorySort=HistorySort.NEWEST){
    fun apply(rows:List<HistoryEntry>):List<HistoryEntry>{
        val locale=Locale.forLanguageTag("tr-TR")
        val q=query.trim().lowercase(locale)
        val selected=rows.filter{record->
            val date=record.dateTime()?.toLocalDate()
            (q.isBlank() || record.name.lowercase(locale).contains(q)) &&
                (from==null || date!=null && date>=from) && (to==null || date!=null && date<=to)
        }
        val byTime=compareBy<HistoryEntry>{it.dateTime()==null}.thenComparator{a,b->
            val x=a.dateTime();val y=b.dateTime()
            if(x==null || y==null)0 else if(sort==HistorySort.NEWEST)y.compareTo(x) else x.compareTo(y)
        }
        return if(sort==HistorySort.NAME){
            val collator=Collator.getInstance(locale)
            selected.sortedWith{a,b->collator.compare(a.name,b.name)}
        }else selected.sortedWith(byTime)
    }
}
/** A session is a set of names, in first appearance order. New sessions may repeat names.
 * The timestamp is the local device time at first observation, not export time.
 */
class NameHistory(context: Context,private val now:()->LocalDateTime={LocalDateTime.now()}) {
    private val file=File(context.filesDir,"history_names.txt")
    private val old=File(context.filesDir,"sayim.csv")
    private val seen=linkedSetOf<String>()
    var recording=false
        private set
    init {
        if (!file.exists() && old.exists()) {
            // Migrate the name column of the earlier semicolon CSV, including quoted fields.
            val names=old.readLines().drop(1).mapNotNull { row ->
                val fields=Regex("\"((?:[^\"]|\"\")*)\"(?:;|$)").findAll(row).map { it.groupValues[1].replace("\"\"","\"") }.toList()
                fields.getOrNull(3)?.let(::clean)?.takeIf { it.isNotBlank() }
            }
            if(names.isNotEmpty()) file.writeText(names.joinToString("\n",postfix="\n"))
        }
    }
    private fun clean(name:String)=name.replace(Regex("[\\p{Cntrl}]")," ").trim().take(120)
    fun start(names:List<String>) { seen.clear(); recording=true; observe(names) }
    fun stop() { recording=false }
    fun resume(){ recording=true }
    fun observe(names:List<String>):Boolean = if(recording) recordRead(names) else false
    /** Spoken readings are saved even when continuous recording is off. */
    fun recordRead(names:List<String>):Boolean {
        val new=names.map(::clean).filter{it.isNotBlank() && it !in seen}.distinct()
        if(new.isNotEmpty()) {
            val time=now().format(historyFormat)
            file.appendText(new.joinToString("\n",postfix="\n"){"$it\t$time"},Charsets.UTF_8)
            seen.addAll(new)
        }
        return new.isNotEmpty()
    }
    fun entries():List<HistoryEntry> = if(file.exists()) file.readLines(Charsets.UTF_8).mapNotNull{row->
        val name=clean(row.substringBefore('\t'))
        if(name.isBlank())null else {
            val time=row.substringAfter('\t',"").takeIf{it.isNotBlank() && runCatching{LocalDateTime.parse(it,historyFormat)}.isSuccess}
            HistoryEntry(name,time)
        }
    } else emptyList()
    fun names():List<String> = entries().map{it.name}
    /** Multiset merge: importing the same report twice does not add duplicates. */
    fun importRows(incoming:List<HistoryEntry>):Int{
        require(incoming.size<=50000){"En fazla 50.000 satır içe aktarılabilir"}
        val existing=entries()
        val known=existing.groupingBy{it}.eachCount().toMutableMap()
        val additions=mutableListOf<HistoryEntry>()
        incoming.forEach{r->
            val item=HistoryEntry(clean(r.name),r.dateTime()?.format(historyFormat))
            if(item.name.isNotBlank()){
                val n=known[item]?:0
                if(n>0)known[item]=n-1 else additions.add(item)
            }
        }
        if(additions.isNotEmpty()){
            val atomic=AtomicFile(file)
            val out=atomic.startWrite()
            try{
                (existing+additions).forEach{r->out.write((r.name+(r.time?.let{"\t$it"}?:"")+"\n").toByteArray(Charsets.UTF_8))}
                atomic.finishWrite(out)
            }catch(e:Exception){atomic.failWrite(out);throw e}
        }
        return additions.size
    }
    fun clear(){ stop(); seen.clear(); file.delete(); old.delete() }
}

object ReportWriter {
    const val TITLE="Akıllı Kamera"
    private fun xml(s:String)=s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;")
    private data class Cell(val text:String="",val number:Double?=null,val date:Boolean=false)
    fun xlsx(out:OutputStream, rows:List<HistoryEntry>)=workbook(out,listOf("Nesne/Kişi","Zaman"),listOf(48,27),
        rows.map{listOf(Cell(it.name),Cell(number=it.excelDate(),date=true))})
    fun statisticsXlsx(out:OutputStream,rows:List<Statistic>)=workbook(out,listOf("Nesne/Kişi","En yüksek adet","Sağa geçiş","Sola geçiş"),listOf(42,22,19,19),
        rows.map{listOf(Cell(it.name),Cell(number=it.max.toDouble()),Cell(number=it.forward.toDouble()),Cell(number=it.backward.toDouble()))})
    private fun workbook(out:OutputStream,headers:List<String>,widths:List<Int>,rows:List<List<Cell>>) {
        val end=('A'.code+headers.size-1).toChar()
        ZipOutputStream(out).use { zip ->
            fun entry(path:String,body:String) { zip.putNextEntry(ZipEntry(path)); zip.write(body.toByteArray(Charsets.UTF_8)); zip.closeEntry() }
            entry("[Content_Types].xml","""<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/></Types>""")
            entry("_rels/.rels","""<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            entry("xl/workbook.xml","""<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Geçmiş" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            entry("xl/_rels/workbook.xml.rels","""<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""")
            entry("xl/styles.xml","""<?xml version="1.0" encoding="UTF-8"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><numFmts count="1"><numFmt numFmtId="164" formatCode="dd.mm.yyyy hh:mm"/></numFmts><fonts count="3"><font><sz val="12"/><name val="Arial"/><color rgb="FF1E293B"/></font><font><b/><sz val="20"/><name val="Arial"/><color rgb="FFFFFFFF"/></font><font><b/><sz val="12"/><name val="Arial"/><color rgb="FF1E293B"/></font></fonts><fills count="4"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF000000"/><bgColor indexed="64"/></patternFill></fill><fill><patternFill patternType="solid"><fgColor rgb="FFE2E8F0"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="2"><border><left/><right/><top/><bottom/><diagonal/></border><border><left style="thin"><color rgb="FFD5DDE6"/></left><right style="thin"><color rgb="FFD5DDE6"/></right><top style="thin"><color rgb="FFD5DDE6"/></top><bottom style="thin"><color rgb="FFD5DDE6"/></bottom><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="5"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf><xf numFmtId="0" fontId="2" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1"/><xf numFmtId="164" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center"/></xf><xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>""")
            val sheet=buildString{
                append("""<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><cols>""")
                widths.forEachIndexed{i,w->append("<col min=\"${i+1}\" max=\"${i+1}\" width=\"$w\" customWidth=\"1\"/>")}
                append("""</cols><sheetData><row r="1" ht="34" customHeight="1"><c r="A1" s="1" t="inlineStr"><is><t>""")
                append(TITLE);append("</t></is></c>")
                for(col in 'B'..end)append("<c r=\"${col}1\" s=\"1\"/>")
                append("""</row><row r="2" ht="24" customHeight="1">""")
                headers.forEachIndexed{i,h->append("<c r=\"${('A'.code+i).toChar()}2\" s=\"2\" t=\"inlineStr\"><is><t>${xml(h)}</t></is></c>")}
                append("</row>")
                rows.forEachIndexed{i,cols->
                    val row=i+3;append("<row r=\"$row\">")
                    cols.forEachIndexed{j,cell->
                        val ref="${('A'.code+j).toChar()}$row"
                        val v=cell.number
                        if(v!=null)append("<c r=\"$ref\" s=\"${if(cell.date)3 else 4}\"><v>$v</v></c>")
                        else if(cell.text.isNotEmpty())append("<c r=\"$ref\" s=\"4\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xml(cell.text)}</t></is></c>")
                        else append("<c r=\"$ref\" s=\"4\"/>")
                    }
                    append("</row>")
                }
                append("""</sheetData><mergeCells count="1"><mergeCell ref="A1:${end}1"/></mergeCells></worksheet>""")
            }
            entry("xl/worksheets/sheet1.xml",sheet)
        }
    }
    fun pdf(out:OutputStream,rows:List<HistoryEntry>)=pdfTable(out,listOf("Nesne/Kişi","Zaman"),listOf(333f,198f),rows.map{listOf(it.name,it.displayTime)})
    fun statisticsPdf(out:OutputStream,rows:List<Statistic>)=pdfTable(out,listOf("Nesne/Kişi","En yüksek adet","Sağa geçiş","Sola geçiş"),
        listOf(225f,116f,95f,95f),rows.map{listOf(it.name,it.max.toString(),it.forward.toString(),it.backward.toString())})
    private fun pdfTable(out:OutputStream,headers:List<String>,widths:List<Float>,rows:List<List<String>>){
        val doc=PdfDocument()
        try{
            val pages=if(rows.isEmpty())listOf(emptyList())else rows.chunked(29)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            pages.forEachIndexed{index,items->
                val page=doc.startPage(PdfDocument.PageInfo.Builder(595,842,index+1).create())
                val c=page.canvas;c.drawColor(Color.WHITE)
                paint.color=Color.BLACK;paint.style=Paint.Style.FILL;c.drawRect(32f,32f,563f,91f,paint)
                paint.color=Color.WHITE;paint.textSize=24f;paint.typeface=Typeface.create("sans-serif",Typeface.BOLD);paint.textAlign=Paint.Align.CENTER
                c.drawText(TITLE,297.5f,69f,paint)
                paint.style=Paint.Style.FILL;paint.color=Color.rgb(226,232,240);c.drawRect(32f,99f,563f,127f,paint)
                paint.textAlign=Paint.Align.LEFT
                fun line(values:List<String>,y:Float,bold:Boolean){
                    var x=32f;paint.color=Color.rgb(30,41,59)
                    paint.typeface=Typeface.create("sans-serif",if(bold)Typeface.BOLD else Typeface.NORMAL)
                    values.forEachIndexed{i,value->
                        paint.textSize=14f
                        while(paint.textSize>6f && paint.measureText(value)>widths[i]-14f)paint.textSize-=.5f
                        c.drawText(value,x+7f,y,paint);x+=widths[i]
                    }
                }
                line(headers,118f,true)
                items.forEachIndexed{row,values->val y=146f+row*22f;line(values,y,false);paint.color=Color.rgb(213,221,230);c.drawLine(32f,y+7,563f,y+7,paint)}
                paint.color=Color.rgb(213,221,230);var x=32f
                widths.dropLast(1).forEach{w->x+=w;c.drawLine(x,99f,x,if(items.isEmpty())127f else 153f+(items.size-1)*22f,paint)}
                doc.finishPage(page)
            }
            doc.writeTo(out)
        }finally{doc.close()}
    }
}
