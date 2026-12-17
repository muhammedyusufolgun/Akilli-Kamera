package com.olgun.akillikamera

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest

/** Copies signed model assets to native-code files and verifies cached bytes before use. */
object VerifiedAssets {
    private val hashes=mapOf(
        "efficientdet_nms.tflite" to "2e04c53bfeac0ac2a30c057c7e2a777594ce39baaac35a92f74fb1e8c4fc4e0b",
        "sface.onnx" to "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79",
        "yunet.onnx" to "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4")
    private fun digest(file:File):String {
        val hash=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input->val buffer=ByteArray(65536);while(true){val n=input.read(buffer);if(n<0)break;hash.update(buffer,0,n)}}
        return hash.digest().joinToString(""){"%02x".format(it)}
    }
    @Synchronized fun copy(context:Context,asset:String,dest:File):File{
        val expected=hashes.getValue(asset)
        if(dest.exists() && runCatching{digest(dest)==expected}.getOrDefault(false))return dest
        val atomic=AtomicFile(dest)
        val output=atomic.startWrite()
        try{
            val hash=MessageDigest.getInstance("SHA-256")
            context.assets.open(asset).use{input->val buffer=ByteArray(65536);while(true){val n=input.read(buffer);if(n<0)break;hash.update(buffer,0,n);output.write(buffer,0,n)}}
            check(hash.digest().joinToString(""){"%02x".format(it)}==expected){"Model bütünlüğü doğrulanamadı: $asset"}
            atomic.finishWrite(output)
        }catch(e:Exception){atomic.failWrite(output);throw e}
        return dest
    }
}
