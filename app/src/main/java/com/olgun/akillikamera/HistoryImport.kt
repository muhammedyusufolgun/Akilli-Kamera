package com.olgun.akillikamera

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.zip.ZipInputStream
import kotlin.math.roundToLong

/** Imports the app's v1.3 one-column and v1.4+ two-column XLSX reports.
 * Bounded ZIP expansion, no external XML entities or formulas. */
object HistoryImport{
    private const val MAX_BYTES=16*1024*1024
    private const val MAX_ROWS=50002
    private data class Cell(val value:String,val type:String)
    fun read(input:InputStream):List<HistoryEntry>{
        var total=0;var count=0
        val files=mutableMapOf<String,ByteArray>()
        ZipInputStream(input).use{zip->
            val buffer=ByteArray(8192)
            while(true){
                val e=zip.nextEntry?:break
                require(++count<=300){"Çok fazla Excel bileşeni"}
                val needed=e.name in setOf("xl/worksheets/sheet1.xml","xl/sharedStrings.xml","xl/workbook.xml")
                val out=if(needed)ByteArrayOutputStream()else null
                while(true){
                    val n=zip.read(buffer);if(n<0)break
                    total+=n;require(total<=MAX_BYTES){"Excel dosyası açıldığında 16 MB sınırını aşıyor"}
                    out?.write(buffer,0,n)
                }
                if(out!=null){require(e.name !in files){"Tekrarlı Excel bileşeni"};files[e.name]=out.toByteArray()}
                zip.closeEntry()
            }
        }
        val workbook=files["xl/workbook.xml"]?.toString(Charsets.UTF_8).orEmpty()
        require(!Regex("""date1904\s*=\s*["'](1|true)["']""",RegexOption.IGNORE_CASE).containsMatchIn(workbook)){"1904 tarih sistemi desteklenmiyor"}
        val sheet=files["xl/worksheets/sheet1.xml"]?:error("Akıllı Kamera Excel sayfası bulunamadı")
        val shared=files["xl/sharedStrings.xml"]?.let(::sharedStrings).orEmpty()
        val rows=sheetRows(sheet,shared)
        require(rows.firstOrNull()?.get("A")?.value=="Akıllı Kamera"){"Yalnızca Akıllı Kamera geçmiş XLSX dosyası"}
        val second=rows.getOrNull(1)
        val header=second?.get("A")?.value=="Nesne/Kişi" && second?.get("B")?.value=="Zaman"
        // A statistics report must never be imported as a name/time history.
        require(second?.get("A")?.value!="Nesne/Kişi" || header){"Bu dosya geçmiş raporu değil"}
        return rows.drop(if(header)2 else 1).mapNotNull{row->
            val name=row["A"]?.value?.trim().orEmpty()
            if(name.isBlank())null else{
                require(name.length<=120 && name.none{it.isISOControl()}){"Geçersiz kayıt adı"}
                val b=row["B"]
                val time=if(!header || b==null || b.value.isBlank())null else when(b.type){
                    "n",""->{
                        val serial=b.value.toDoubleOrNull()?:error("Geçersiz Excel tarihi")
                        require(serial.isFinite() && serial in 1.0..2958465.99){"Excel tarihi sınır dışında"}
                        LocalDate.of(1899,12,30).atStartOfDay().plusMinutes((serial*1440).roundToLong()).format(historyFormat)
                    }
                    else->LocalDateTime.parse(b.value,historyFormat).format(historyFormat)
                }
                HistoryEntry(name,time)
            }
        }
    }
    private fun parser(bytes:ByteArray):XmlPullParser{
        // Reject DTD/entity declarations and do not process document declarations.
        val text=bytes.toString(Charsets.UTF_8)
        require(!text.contains("<!DOCTYPE",true) && !text.contains("<!ENTITY",true)){"XML belge bildirimi yasak"}
        return Xml.newPullParser().apply{
            setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
            setInput(ByteArrayInputStream(bytes),null)
        }
    }
    private fun sharedStrings(bytes:ByteArray):List<String>{
        val p=parser(bytes);val list=mutableListOf<String>();var current:StringBuilder?=null
        while(p.eventType!=XmlPullParser.END_DOCUMENT){
            if(p.eventType==XmlPullParser.START_TAG)when(p.name){
                "si"->current=StringBuilder()
                "t"->current?.append(p.nextText())
            }
            else if(p.eventType==XmlPullParser.END_TAG && p.name=="si"){
                require(list.size<MAX_ROWS*3);list.add(current?.toString().orEmpty());current=null
            }
            p.next()
        }
        return list
    }
    private fun sheetRows(bytes:ByteArray,shared:List<String>):List<Map<String,Cell>>{
        val p=parser(bytes);val result=mutableListOf<Map<String,Cell>>()
        var row=linkedMapOf<String,Cell>();var column="";var type="";var value=StringBuilder();var inCell=false
        while(p.eventType!=XmlPullParser.END_DOCUMENT){
            if(p.eventType==XmlPullParser.START_TAG)when(p.name){
                "row"->row=linkedMapOf()
                "c"->{column=p.getAttributeValue(null,"r").orEmpty().takeWhile{it.isLetter()};type=p.getAttributeValue(null,"t").orEmpty();value=StringBuilder();inCell=true}
                "f"->if(inCell && column in listOf("A","B"))error("Excel formülü içeren kayıtlar kabul edilmez")
                "t","v"->if(inCell && column in listOf("A","B"))value.append(p.nextText())
            }else if(p.eventType==XmlPullParser.END_TAG)when(p.name){
                "c"->{
                    if(column in listOf("A","B")){
                        val raw=value.toString()
                        val decoded=if(type=="s")shared.getOrNull(raw.toIntOrNull()?:-1)?:error("Geçersiz Excel metni")else raw
                        row[column]=Cell(decoded,if(type=="s")"inlineStr" else type)
                    };inCell=false
                }
                "row"->{require(result.size<MAX_ROWS){"Çok fazla Excel satırı"};result.add(row.toMap())}
            }
            p.next()
        }
        return result
    }
}
