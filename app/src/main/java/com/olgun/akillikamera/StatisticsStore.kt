package com.olgun.akillikamera

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Statistics are separate from the requested name/time history. Max means the
 * largest simultaneous count in any recorded frame, not total unique objects. */
data class Statistic(val name:String,val max:Int,val forward:Int,val backward:Int)
class StatisticsStore(context:Context){
    private val file=AtomicFile(File(context.filesDir,"statistics.json"))
    private val rows=linkedMapOf<String,Statistic>()
    private var previous=emptyMap<String,Passage>()
    private var dirty=false
    private var lastFlush=0L
    var loadError:String?=null
        private set
    init{
        try{
            if(file.baseFile.exists()){
                val a=JSONArray(file.readFully().toString(Charsets.UTF_8))
                for(i in 0 until a.length()){
                    val o=a.getJSONObject(i);val n=o.getString("name")
                    rows[n]=Statistic(n,o.getInt("max"),o.getInt("forward"),o.getInt("backward"))
                }
            }
        }catch(e:Exception){loadError="İstatistik arşivi açılamadı"}
    }
    fun start(pass:Map<String,Passage>){previous=pass.toMap()}
    fun resetBaseline(){previous=emptyMap()}
    fun observe(found:List<Finding>,pass:Map<String,Passage>){
        if(loadError!=null)return
        val counts=found.filterNot{it.suggestion}.groupingBy{it.name}.eachCount()
        for(name in counts.keys+pass.keys){
            val old=rows[name]?:Statistic(name,0,0,0)
            val p=pass[name]?:Passage();val last=previous[name]?:Passage()
            val addF=if(p.forward>=last.forward)p.forward-last.forward else p.forward
            val addB=if(p.backward>=last.backward)p.backward-last.backward else p.backward
            val next=old.copy(max=maxOf(old.max,counts[name]?:0),forward=old.forward+addF,backward=old.backward+addB)
            if(next!=old){rows[name]=next;dirty=true}
        }
        previous=pass.toMap()
        if(dirty && SystemClock.elapsedRealtime()-lastFlush>1000L)flush()
    }
    fun list()=rows.values.sortedBy{it.name}
    fun flush(){
        if(!dirty || loadError!=null)return
        val a=JSONArray()
        rows.values.forEach{a.put(JSONObject().put("name",it.name).put("max",it.max).put("forward",it.forward).put("backward",it.backward))}
        val output=file.startWrite()
        try{output.write(a.toString().toByteArray(Charsets.UTF_8));file.finishWrite(output);dirty=false;lastFlush=SystemClock.elapsedRealtime()}
        catch(e:Exception){file.failWrite(output);throw e}
    }
    fun clear(){rows.clear();previous=emptyMap();dirty=false;loadError=null;file.delete()}
}
