package com.olgun.akillikamera

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A session is a set of names, in first appearance order. New sessions may repeat names. */
class NameHistory(context: Context) {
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
            file.appendText(new.joinToString("\n",postfix="\n"),Charsets.UTF_8)
            seen.addAll(new)
        }
        return new.isNotEmpty()
    }
    fun names():List<String> = if(file.exists()) file.readLines(Charsets.UTF_8).filter{it.isNotBlank()} else emptyList()
    fun clear(){ stop(); seen.clear(); file.delete(); old.delete() }
}

object ReportWriter {
    const val TITLE="Akıllı Kamera"
    private fun xml(s:String)=s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;")
    fun xlsx(out:OutputStream, names:List<String>) {
        ZipOutputStream(out).use { zip ->
            fun entry(path:String,body:String) { zip.putNextEntry(ZipEntry(path)); zip.write(body.toByteArray(Charsets.UTF_8)); zip.closeEntry() }
            entry("[Content_Types].xml","""<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/></Types>""")
            entry("_rels/.rels","""<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            entry("xl/workbook.xml","""<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Geçmiş" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            entry("xl/_rels/workbook.xml.rels","""<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""")
            entry("xl/styles.xml","""<?xml version="1.0" encoding="UTF-8"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font><sz val="12"/><name val="Arial"/><color rgb="FF1E293B"/></font><font><b/><sz val="20"/><name val="Arial"/><color rgb="FFFFFFFF"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF000000"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>""")
            val sheet=buildString {
                append("""<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><cols><col min="1" max="1" width="64" customWidth="1"/></cols><sheetData><row r="1" ht="34" customHeight="1"><c r="A1" s="1" t="inlineStr"><is><t>""")
                append(TITLE); append("</t></is></c></row>")
                names.forEachIndexed { i,n -> val row=i+2; append("<row r=\"$row\"><c r=\"A$row\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xml(n)}</t></is></c></row>") }
                append("</sheetData></worksheet>")
            }
            entry("xl/worksheets/sheet1.xml",sheet)
        }
    }
    fun pdf(out:OutputStream,names:List<String>) {
        val doc=PdfDocument()
        try {
            val pages=if(names.isEmpty()) listOf(emptyList()) else names.chunked(31)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            pages.forEachIndexed { index,items ->
                val page=doc.startPage(PdfDocument.PageInfo.Builder(595,842,index+1).create())
                val c=page.canvas
                c.drawColor(Color.WHITE)
                paint.color=Color.BLACK; paint.style=Paint.Style.FILL
                c.drawRect(32f,32f,563f,91f,paint)
                paint.color=Color.WHITE; paint.textSize=24f; paint.typeface=Typeface.create("sans-serif",Typeface.BOLD); paint.textAlign=Paint.Align.CENTER
                c.drawText(TITLE,297.5f,69f,paint)
                paint.textAlign=Paint.Align.LEFT; paint.typeface=Typeface.create("sans-serif",Typeface.NORMAL); paint.textSize=14f
                items.forEachIndexed { row,n ->
                    val y=118f+row*22f; paint.color=Color.rgb(30,41,59)
                    var size=14f; paint.textSize=size
                    while(paint.measureText(n)>510f && size>6f){ size-=.5f;paint.textSize=size }
                    c.drawText(n,42f,y,paint)
                    paint.color=Color.rgb(225,232,240);c.drawLine(32f,y+7,563f,y+7,paint)
                }
                doc.finishPage(page)
            }
            doc.writeTo(out)
        } finally {doc.close()}
    }
}
