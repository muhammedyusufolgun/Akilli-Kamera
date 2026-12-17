package com.olgun.akillikamera

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.SecureRandom
import java.security.KeyStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.sqrt

data class Enrollment(val id:String=UUID.randomUUID().toString(),val name:String,val type:String,val samples:List<FloatArray>) {
    companion object { const val FACE="person"; const val OBJECT="object" }
}

object Matching {
    fun cosine(a:FloatArray,b:FloatArray):Float {
        if(a.size!=b.size || a.isEmpty()) return -1f
        var ab=0.0; var aa=0.0; var bb=0.0
        for(i in a.indices) { if(!a[i].isFinite() || !b[i].isFinite()) return -1f; ab+=a[i]*b[i].toDouble();aa+=a[i]*a[i].toDouble();bb+=b[i]*b[i].toDouble() }
        if(aa<=0 || bb<=0) return -1f
        return (ab/sqrt(aa*bb)).toFloat().coerceIn(-1f,1f)
    }
    fun find(vector:FloatArray,entries:List<Enrollment>,type:String,min:Float,margin:Float):Pair<Enrollment,Float>? {
        val ranked=entries.filter{it.type==type}.map { e->e to (e.samples.maxOfOrNull{cosine(it,vector)} ?: -1f) }.sortedByDescending{it.second}
        val best=ranked.firstOrNull()?:return null
        if(best.second<min || (ranked.size>1 && best.second-ranked[1].second<margin))return null
        return best
    }
}

/** Private local templates. Only normalized feature vectors and user-supplied labels are kept, not photos. */
class EnrollmentStore(context: Context) {
    companion object { const val MAX_RECORDS=250; const val MAX_SAMPLES=5; const val MAX_BACKUP=24*1024*1024; private const val SCHEMA=1 }
    private val legacy=File(context.filesDir,"enrollments.json")
    private val file=AtomicFile(File(context.filesDir,"enrollments.enc"))
    private val diskMagic="SCLOCAL1".toByteArray(Charsets.US_ASCII)
    private val alias="smartcam-enrollment-aes-v1"
    @Volatile var loadError:String?=null
        private set
    @Volatile private var entries:List<Enrollment> = emptyList()
    init {
        try{
            if(file.baseFile.exists() || File(file.baseFile.path+".bak").exists()){
                entries=decode(decryptLocal(file.readFully()).toString(Charsets.UTF_8))
                if(legacy.exists())legacy.delete()
            }else if(legacy.exists()){
                val list=decode(legacy.readText())
                writeLocal(encode(list))
                entries=list
                // Delete plaintext only after the new authenticated file was written.
                legacy.delete()
            }
        }catch(e:Exception){
            loadError="Tanıt kasası açılamadı. Şifreli yedeğinizi kullanarak geri yükleyebilirsiniz."
            android.util.Log.e("AkilliKamera","Yerel Tanıt kasası",e)
        }
    }
    private fun localKey(create:Boolean):SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(alias,null) as? SecretKey)?.let{return it}
        check(create){"Tanıt kasasının anahtarı bulunamadı"}
        val generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
    private fun decryptLocal(data:ByteArray):ByteArray {
        require(data.size in 36..MAX_BACKUP && data.copyOfRange(0,8).contentEquals(diskMagic))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,localKey(false),GCMParameterSpec(128,data.copyOfRange(8,20)))
        cipher.updateAAD(diskMagic);return cipher.doFinal(data.copyOfRange(20,data.size))
    }
    private fun writeLocal(encoded:String){
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.ENCRYPT_MODE,localKey(true));updateAAD(diskMagic)}
        val bytes=diskMagic+cipher.iv+cipher.doFinal(encoded.toByteArray(Charsets.UTF_8))
        val output=file.startWrite()
        try{output.write(bytes);file.finishWrite(output)}catch(e:Exception){file.failWrite(output);throw e}
    }
    fun all():List<Enrollment> = entries
    @Synchronized fun save(list:List<Enrollment>,restoreAfterFailure:Boolean=false) {
        check(loadError==null || restoreAfterFailure){loadError.orEmpty()}
        require(list.size<=MAX_RECORDS){"En fazla $MAX_RECORDS tanıt kaydı oluşturabilirsiniz."}
        val encoded=encode(list)
        require(encoded.toByteArray(Charsets.UTF_8).size<MAX_BACKUP-64){"Tanıt yedek boyutu sınırına ulaşıldı"}
        writeLocal(encoded)
        if(legacy.exists())legacy.delete()
        entries=list;loadError=null
    }
    fun encode(list:List<Enrollment> = entries):String {
        val a=JSONArray()
        list.forEach { e ->
            val vs=JSONArray()
            e.samples.forEach { f ->
                val buffer=java.nio.ByteBuffer.allocate(f.size*4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                f.forEach{buffer.putFloat(it)}
                vs.put(java.util.Base64.getEncoder().encodeToString(buffer.array()))
            }
            a.put(JSONObject().put("id",e.id).put("name",e.name).put("type",e.type).put("samples",vs))
        }
        return JSONObject().put("schema",SCHEMA).put("modelId","sface2021-mobilenetv3small-v1").put("records",a).toString()
    }
    fun decode(raw:String):List<Enrollment> {
        require(raw.length<=MAX_BACKUP)
        val obj=JSONObject(raw);require(obj.getInt("schema")==SCHEMA && obj.getString("modelId")=="sface2021-mobilenetv3small-v1"){"Uyumlu olmayan yedek"}
        val a=obj.getJSONArray("records");require(a.length()<=MAX_RECORDS)
        val records=(0 until a.length()).map{ i ->
            val e=a.getJSONObject(i);val id=e.getString("id");val name=e.getString("name").trim();val type=e.getString("type")
            require(id.length<=64 && name.isNotBlank() && name.length<=80 && name.none{it.isISOControl()} && type in listOf(Enrollment.FACE,Enrollment.OBJECT))
            val vs=e.getJSONArray("samples");require(vs.length() in 1..MAX_SAMPLES)
            val samples=(0 until vs.length()).map { j ->
                val v=vs.get(j)
                val sample=if(v is String){
                    val data=java.util.Base64.getDecoder().decode(v);require(data.size in 64..8192 && data.size%4==0)
                    val buffer=java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    FloatArray(data.size/4){buffer.float}
                }else{
                    val a=v as JSONArray;require(a.length() in 16..2048)
                    FloatArray(a.length()){k->a.getDouble(k).toFloat()}
                }
                require(sample.all{it.isFinite() && kotlin.math.abs(it)<=1000f})
                sample
            }
            Enrollment(id,name,type,samples)
        }
        require(records.map{it.id}.distinct().size==records.size){"Tekrarlı kayıt kimliği"}
        return records
    }
    fun encrypt(pass:CharArray):ByteArray {
        require(pass.size>=8){"En az 8 karakterli parola kullanın."}
        val salt=ByteArray(16).also{SecureRandom().nextBytes(it)};val iv=ByteArray(12).also{SecureRandom().nextBytes(it)}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key(pass,salt),GCMParameterSpec(128,iv))
        val magic="SMARTCAM1".toByteArray(Charsets.US_ASCII);cipher.updateAAD(magic)
        return magic+salt+iv+cipher.doFinal(encode().toByteArray(Charsets.UTF_8))
    }
    fun decrypt(input:InputStream,pass:CharArray):List<Enrollment> {
        val out=java.io.ByteArrayOutputStream();val chunk=ByteArray(8192);while(true){val n=input.read(chunk);if(n<0)break;require(out.size()+n<=MAX_BACKUP){"Yedek boyutu geçersiz"};out.write(chunk,0,n)};val data=out.toByteArray();require(data.size in 54..MAX_BACKUP){"Yedek boyutu geçersiz"}
        val magic="SMARTCAM1".toByteArray(Charsets.US_ASCII);require(data.copyOfRange(0,9).contentEquals(magic)){"SmartCam yedeği değil"}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(pass,data.copyOfRange(9,25)),GCMParameterSpec(128,data.copyOfRange(25,37)));cipher.updateAAD(magic)
        return decode(cipher.doFinal(data.copyOfRange(37,data.size)).toString(Charsets.UTF_8))
    }
    private fun key(pass:CharArray,salt:ByteArray):SecretKeySpec {
        val spec=PBEKeySpec(pass,salt,210_000,256)
        return try{SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded,"AES")}finally{spec.clearPassword()}
    }
}
