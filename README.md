# Akıllı Kamera — Android

Olgun UI renkleriyle tasarlanmış, internet izni istemeyen Kotlin kamera uygulaması. Android 9 (API 28) ve üzeri; hedef API 35. Samsung Galaxy Z Flip7 / Android 17 cihazında ayrıca gerçek cihaz testi gerekir.

## Kullanım
- **Nesne tanıma:** Canlı kamera, fotoğraf veya video üzerinde modelin tanıdığı türleri, kutularını, güven skorlarını ve adetlerini gösterir.
- **Küçük nesne sayma:** Düz, tek renkli zemindeki birbirine değmeyen parçaları renk kontrastıyla sayar. Ayarlar bölümünden "Boncuk", "Kalem" gibi bir etiket, kontrast eşiği ve asgari parça alanı belirlenir. Bu mod sınıfı otomatik tanımaz; kullanıcı etiketi seçer.
- **Hareket / geçiş:** Kamerayı sabitleyin; çizgiyi ekrana dokunarak taşıyın. Çizgiyi geçen modelle tanınmış nesneler sağa/sola ayrı sayılır. Yakın merkez eşleme ve çizgi çevresi tamponu aynı nesnenin dururken art arda sayılmasını önler. Yoğun, örtüşen veya hızlı nesneler takip hatalarına yol açabilir.
- Kamera dondurma/çevirme, dosya analizi, isteğe bağlı Türkçe çevrimdışı sesli okuma, kaydetme, geçmiş, Excel uyumlu UTF-8 CSV dışa aktarma.
- Video her 200 ms'de bir örneklenir: çok hızlı geçişler atlanabilir.
- Model düğmesi, metadata'lı uyumlu dışarıda eğitilmiş TFLite nesne algılama modellerini yerel olarak içe aktarır. Yeni modelin eğitimini telefon gerçekleştirmez.

## Model ve gizlilik
Google MediaPipe Tasks Vision ve EfficientDet-Lite0 int8 (COCO 80 sınıfı) kullanır. Model derleme sırasında Google'ın sürüm numaralı resmi dağıtımından alınır ve APK içine eklenir. Görüntü analizi cihaz üzerinde yapılır; INTERNET izni, sunucu veya reklam SDK'sı yoktur. Türkçe cihaz içi TTS sesi yüklü olmalıdır.
Standart model halı/terlik/kalem/boncuk sınıflarını otomatik tanımaz. Bunlar için özel model gereklidir.
Model kaynak ve şartları: https://ai.google.dev/edge/mediapipe/solutions/vision/object_detector
Model URL: https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/1/efficientdet_lite0.tflite

## Derleme
Java 17, Gradle 8.9, Android SDK 35. Yerel: `gradle testDebugUnitTest assembleDebug`. GitHub Actions, ana dal güncellemesinde veya manuel tetiklemeyle APK'yi oluşturur, birim testlerini ve imzayı kontrol eder. Actions çalışmasının Artifacts bölümünden **Akilli-Kamera** ZIP dosyasını indirin; içeriği `Akilli-Kamera.apk` ve SHA256 kontrol dosyasıdır.
Bu ilk prototip test/debug imzasıyla dağıtılır; üretim imzası ve fiziksel cihaz doğrulaması ayrıca yapılmalıdır.

## v1.1
Başlangıç ekranı kamera izni ve ses motoru olmadan güvenli açılır. Kamera düğmesiyle analiz başlatılır. Yapay zekâya görüntü kopyası verilir; ekrana çizilen asıl görüntü ayrı tutulur. Türkçe ses motoru ihtiyaç halinde başlatılır. Android emülatör açılış ve model çıkarımı regresyon testleri eklenmiştir.
