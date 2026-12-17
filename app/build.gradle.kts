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
        versionCode = 2
        versionName = "1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += "tflite" }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/model"))
}
val prepareModel by tasks.registering {
    val out = layout.buildDirectory.file("generated/model/efficientdet_lite0.tflite")
    outputs.file(out)
    doLast {
        val file = out.get().asFile
        file.parentFile.mkdirs()
        val temp = file.resolveSibling("model.download")
        val url = URI("https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/1/efficientdet_lite0.tflite").toURL()
        url.openConnection().apply { connectTimeout = 30000; readTimeout = 120000 }.getInputStream().use { input ->
            temp.outputStream().use { output -> input.copyTo(output) }
        }
        check(temp.length() > 1000000 && temp.inputStream().use { it.readNBytes(8).copyOfRange(4, 8).decodeToString() } == "TFL3") { "Model dosyası geçersiz" }
        check(temp.renameTo(file)) { "Model dosyası taşınamadı" }
    }
}
tasks.named("preBuild").configure { dependsOn(prepareModel) }
dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("com.google.mediapipe:tasks-vision:0.10.26")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
}
