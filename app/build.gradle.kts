import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.olgun.akillikamera"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.olgun.akillikamera"
        minSdk = 28
        targetSdk = 35
        versionCode = 10
        versionName = "1.8"
        ndk { abiFilters += if (providers.gradleProperty("armOnly").orNull=="true") listOf("arm64-v8a") else listOf("arm64-v8a","x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += listOf("tflite","onnx") }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/model"))
}
val prepareModel by tasks.registering {
    val folder = layout.buildDirectory.dir("generated/model")
    val models = mapOf(
        "efficientdet_nms.tflite" to "https://storage.googleapis.com/download.tensorflow.org/models/tflite/task_library/object_detection/android/lite-model_efficientdet_lite0_detection_metadata_1.tflite",
        "efficientdet_lite0.tflite" to "https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/1/efficientdet_lite0.tflite",
        "mobilenet_v3_small.tflite" to "https://storage.googleapis.com/mediapipe-models/image_embedder/mobilenet_v3_small/float32/1/mobilenet_v3_small.tflite",
        "efficientnet_lite0.tflite" to "https://storage.googleapis.com/mediapipe-models/image_classifier/efficientnet_lite0/float32/1/efficientnet_lite0.tflite",
        "yunet.onnx" to "https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/face_detection_yunet/face_detection_yunet_2023mar.onnx",
        "sface.onnx" to "https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/face_recognition_sface/face_recognition_sface_2021dec.onnx",
        "yunet_LICENSE.txt" to "https://raw.githubusercontent.com/opencv/opencv_zoo/main/models/face_detection_yunet/LICENSE",
        "sface_LICENSE.txt" to "https://raw.githubusercontent.com/opencv/opencv_zoo/main/models/face_recognition_sface/LICENSE"
    )
    val hashes = mapOf(
        "efficientdet_lite0.tflite" to "0720bf247bd76e6594ea28fa9c6f7c5242be774818997dbbeffc4da460c723bb",
        "efficientdet_nms.tflite" to "2e04c53bfeac0ac2a30c057c7e2a777594ce39baaac35a92f74fb1e8c4fc4e0b",
        "efficientnet_lite0.tflite" to "6c7ab0a6e5dcbf38a8c33b960996a55a3b4300b36a018c4545801de3a3c8bde0",
        "mobilenet_v3_small.tflite" to "bbbb4c51a55a53905af1daec995ca1aae355046f8839bb8c9f5ce9271394bc40",
        "sface.onnx" to "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79",
        "sface_LICENSE.txt" to "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30",
        "yunet.onnx" to "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4",
        "yunet_LICENSE.txt" to "c83b8120c50ccbd4c4f96edf53141bdd566ebb8f8e9227e415326aa1b1aba958"
    )
    inputs.property("modelUrls",models)
    inputs.property("modelHashes",hashes)
    outputs.dir(folder)
    doLast {
        val dir=folder.get().asFile;dir.mkdirs()
        models.forEach { (name, address) ->
            val file=dir.resolve(name);val temp=dir.resolve(name+".download")
            URI(address).toURL().openConnection().apply { connectTimeout=30000;readTimeout=120000 }.getInputStream().use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            check(temp.length() > if(name.endsWith(".onnx")) 10000 else if(name.endsWith(".tflite")) 1000000 else 100) {"Model veya lisans geçersiz: $name"}
            if(name.endsWith(".tflite")) check(temp.inputStream().use { it.readNBytes(8).copyOfRange(4,8).decodeToString() }=="TFL3")
            if(name.endsWith(".onnx")) check(!temp.inputStream().use { it.readNBytes(20).decodeToString() }.startsWith("version https://"))
            val digest=MessageDigest.getInstance("SHA-256")
            temp.inputStream().use { input ->
                val buffer=ByteArray(65536)
                while(true){val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n)}
            }
            val actual=digest.digest().joinToString(""){"%02x".format(it)}
            check(actual==hashes.getValue(name)) {"Model SHA-256 uyuşmuyor: $name"}
            check(temp.renameTo(file)) {"Dosya taşınamadı: $name"}
        }
    }
}
tasks.named("preBuild").configure { dependsOn(prepareModel) }
dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("com.google.mediapipe:tasks-vision:0.10.26")
    implementation("com.google.ai.edge.litert:litert:1.4.2")
    implementation("org.opencv:opencv:4.12.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
}
