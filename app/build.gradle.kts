import java.net.URI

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
        versionCode = 6
        versionName = "1.4"
        ndk { abiFilters += listOf("arm64-v8a","x86_64") }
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
    inputs.property("modelUrls",models)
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
