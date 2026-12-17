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

## v1.2 SmartCam
- Siyah zeminli ortalı beyaz Akıllı Kamera başlığına dokunmak görüntüyü temizler, kayıtlı veriyi silmez. Video ve Model menüleri kaldırıldı.
- Kaydet canlı kamera sırasında kayıt oturumu açar; Kaydı Bitir, Dondur, başlık veya uygulamanın arka plana alınması oturumu bitirir. Her farklı ad oturum başına bir satırdır. Dondurulmuş görüntü/fotoğrafta Kaydet tek seferlik kayıt yapar.
- Geçmişte isimler ayrı satırlar, Excel XLSX ve sayfalı PDF çıktısı alınabilir. İki formatta başlık siyah, beyaz ve kalın.
- Tanıt: kişi veya özel nesne için izinli tek fotoğraf, kayıtlı kamera karesi veya kamera çekimi. Düzelt ile ad değiştirme veya yeni örnek ekleme; Sil ve parola korumalı .smartcam dosyası içe/dışa aktarımı. Azami 250 kayıt, kayıt başına 5 örnek. Yalnızca özellik vektörleri ve kullanıcı adları saklanır. Görüntü kopyası saklanmaz.
- Dahili modeller: EfficientDet Lite0, EfficientNet Lite0 (tek görüntü sınıflandırma tahmini), MobileNet V3 Small görsel benzerlik, OpenCV Zoo YuNet ve SFace. Model değiştirme veya indirme kullanıcıya sorulmaz. COCO dışındaki nesneler için tek görüntü tahmini veya örnek eşleştirme kullanılır; tüm nesneleri kesin tanıma ve kimlik doğrulama garantisi yoktur.
- Tanıt benzerlik eşikleri deneysel; benzer yüzler veya nesneler yanlış eşleşebilir, ışık ve açı sonucu etkiler. İzinli kayıtlı kişiler dışında kimlik araması yapılmaz. Arşiv ve geçmiş yereldir; kişisel bilgiler dışarı aktarılırken kullanıcı sorumluluğunda parola veya dosya konumu seçilir.
- OpenCV 4.12.0, model kaynakları: https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet ve https://github.com/opencv/opencv_zoo/tree/main/models/face_recognition_sface. Model lisansları APK içine dahil edilir.
- Android cihaz testleri; x86_64 emülatöründe MediaPipe yerel ARM64 çıkarımı atlanır, arayüz/raporlama/yedek testlerine devam edilir.

### v1.2.1
Yedeklerde özellik vektörleri kompakt ikili kodlamayla saklanır; eski v1.2 vektör dizileri de içe aktarılabilir. 24 MB yedek sınırı doğrulanır. Tanıtılan kişiler sesli okunurken yalnızca kayıtlı adları söylenir. OpenCV yüz modelleri için boş fotoğrafın reddedilmesini denetleyen emülatör testi eklendi.

## v1.3
- Nesne/Kişi (varsayılan açık), Küçük nesne ve Hareket/Geçiş bağımsız olarak aynı sırada seçilebilir. Aktif buton açık mavidir.
- Kamera çevirme simgesi görüntü üzerindedir; çift dokunmayla tam görüntü ve normal görünüm arasında geçilir. Sonuç listesi kaydırılır, kontroller ve imza sabit kalır.
- Kamera ve fotoğraf açıldığında geçmiş otomatik kayda başlar; Kaydı Bitir ile durdurulabilir. Sesli okunan adlar da kayıt durduğunda dahi geçmişe eklenir. Aynı oturumda her ad bir kez; Geçmiş açıkken yeni satırlar güncellenir. Önceki arşiv ve Tanıt kayıt formatları korunmuştur.
- EfficientDet Lite0 NMS modeli LiteRT CPU ile bağımsız çalışır; önceki MediaPipe motoru alternatif olarak korunur. Varsayılan güven %30, nesne görünmezse yakınlaştırılmış merkez incelenir; nesne/kişi motorları birbirinden bağımsız, Tanıt nesne eşleştirmesi çoklu bölge ve daha esnek benzerlik eşiği kullanır. Tahminler kutulu kesin sayıdan ayrılır. COCO dışındaki nesneler için Tanıt örnekleri veya sınıflandırma tahmini gerekir; görüntü koşullarına göre yanlış eşleşebilir.
- Gerçek kedi fotoğrafı ile LiteRT çıkarım e2e testi, tarihçe ve bağımsız mod/çift dokunma testleri Android emülatöründe çalıştırılır.

## v1.4
- Sesli oku ana ekrandaki bağımsız açık/kapalı düğmedir; ayarlardaki tekrar eden ses seçeneği kaldırılmıştır. Etkin olduğu sürece değişen algılama sonuçlarını çevrimdışı Türkçe TTS seslendirir; aynı sonucu aralıksız tekrarlamaz. Kapatınca konuşma durur. Uygulama arka plandayken seslendirme duraklar.
- Fotoğraf galeriden tek kare analizi içindir; kendi düğmesi seçili olur. Dondur sadece canlı kamerayı durdurur, tekrar dokunma canlı kamerayı açar. Fotoğraftayken Dondur devre dışıdır.
- Sıfırla geçiş sayaç ve takiplerini sıfırlar; anlık nesne sonuçlarını, geçmişi ve Tanıt kayıtlarını silmez.
- Her yeni geçmiş kaydında cihazın yerel tarih-saati `dd.MM.yyyy HH:mm` biçiminde saklanır. Eski tarih içermeyen kayıtlar korunur, zamanları bilinmiyor olarak gösterilir. Geçmiş ve PDF iki sütunlu; XLSX gerçek tarih-saat hücreleri, birleştirilmiş siyah başlık ve Nesne/Kişi / Zaman sütunları içerir.

### v1.5
- ARM64 yayın APK; ağ izinleri derleme aşamasında denetlenir. Model SHA-256 bütünlük kontrolü sabittir.
- Ekonomi, Dengeli ve Yüksek hassasiyet modları; model hataları görünür.
- Tanıt kasası Android Keystore ile AES-GCM, cihaz dışı taşıma parola korumalı .smartcam yedeği.
- Geçmiş araması, tarih aralığı, sıralama, XLSX içe aktarma; ayrı adet/geçiş raporları XLSX/PDF.
- Yayın için tek, kalıcı PKCS12 anahtarı kullanılır. GitHub Actions gizli değişkenleri SMARTCAM_KEYSTORE_B64 ve SMARTCAM_KEYSTORE_PASSWORD yapılandırılabilir. Bunlar yoksa CI yalnızca imzasız APK üretir; ayrı olarak aynı özel yayın anahtarıyla imzalanmalıdır. Anahtarı depoya eklemeyin.
- Önceki debug imzalı sürümden geçerken Tanıt ve geçmiş yedeğini dışarı aktarın; farklı imza nedeniyle kaldırıp yeniden kurmak gerekebilir.
- İstatistikler kayıt açıkken ölçülen en yüksek eşzamanlı adet ve birikimli çizgi geçişleridir; tüm benzersiz nesnelerin kesin sayısı değildir.

### v1.6
- Geçmiş ve Dışarı aktar sadeleştirildi: yalnızca iki sütunlu Geçmiş Excel ve PDF raporları seçilebilir. İstatistik arayüzü/raporları ve arka planda istatistik biriktirme kaldırıldı; canlı adet ve çizgi geçiş sayaçları korunur. Mevcut geçmiş ve Tanıt kayıtları değişmeden kalır.
- Nesne tanıma: ikinci motor artık ilk algılanan nesne yüzünden atlanmaz; Dengeli mod dönüşümlü olarak görüntünün merkez ve köşelerini, Yüksek hassasiyet daha fazla bölgeyi tarar. Fotoğrafta tüm beş örtüşen bölge analiz edilir. Model girdisinde en-boy oranı korunur, çerçeveler gerçek konuma dönüştürülür; örtüşen yinelenen kutular birleştirilir.
- Varsayılan algılama güveni %25; ayarlar kalıcıdır. Görüntü sınıflandırma tahmini kesin nesne sayısı veya doğrulanmış geçmiş satırı değildir. Canlı görüntüde önceki bitmap güvenle serbest bırakılır.
- Önceki kalıcı yayın anahtarı ile imzalanınca v1.5 üzerine güncelleme kurulabilir. GitHub'dan indirilen IMZASIZ paketi Android'e kurmayın; doğrulanmış imzalı yayın APK'sını kullanın.
- Çok bölgeli fotoğraf testinde görülen kırpılmış yanlış etiketler için benzer boyutlu, güçlü örtüşen farklı sınıflar ayrıştırıldı; daha güçlü nesnenin içindeki kesik bölge parçaları ek sayı olarak alınmaz. Aynı görüntüde iki farklı konumdaki kedi için tam iki nesne regresyonu eklenmiştir.

### v1.7
- Performans modları kendi algılama önayarlarını taşır. Ekonomi: %40 güven, 65 kontrast, 24 piksel; Dengeli: %25, 50, 12; Yüksek hassasiyet: %20, 35, 6. Değerler deneysel başlangıç ayarlarıdır, doğruluk/pil tasarrufu garantisi değildir.
- Mod seçildiğinde üç çubuk anında güncellenir. Her mod ayrı özelleştirilebilir; Uygula ile saklanır, Vazgeç değişiklikleri iptal eder. Seçili modu varsayılanlarına döndürme düğmesi vardır. v1.6'daki özel ayarlar mevcut moda taşınır.
- Canlı kamera ve fotoğraf analizi seçili performans profiline göre çalışır; güven eşiği, kontrast ve minimum parça alanı bir kare için birlikte alınır.
- GitHub Secrets yapılandırılmadığında ham derleme 'IMZASIZ-KURULMAZ' adıyla .bin uzantısında sunulur; yanlışlıkla Android'e yüklenemez. İmzalı yayın APK'sı ayrıca kalıcı sertifikayla hazırlanır.

### v1.8
- Ayarlarda varsayılan açık "Otomatik ışık ve hassasiyet" seçeneği. Küçük görüntü örnekleminden ışık düzeyi, kontrast ve zemin kenar değişimi ölçülür; kamera ışık sensörüne veya internete gerek yoktur.
- Güven eşiği seçili modun taban değerinden en fazla birkaç puan (loş sahnede en çok 5 puan) azaltılır veya değişken zeminde 2 puan artırılır. Küçük nesne kontrastı tabandan en çok 10 azaltılır/18 artırılır. Çok tekdüze sahnede güven eşiği düşürülmez. Canlı analizde kademeli değişim, fotoğrafta anlık ölçüm yapılır. En küçük parça alanı taban ayar olarak kalır.
- Dengeli/Yüksek modda düşük ışık/kontrastta algılamanın boş kaldığı veya yalnız insan bulunduğu karelerde, orijinal görüntüye dokunmadan sınırlı bir ışık düzeltmeli algılama denenir (canlıda 1,2 saniyede en fazla bir). Ekonomi ek ışık düzeltmeli çıkarım yapmaz.
- Ekrandaki durum satırında etkin güven/kontrast ve görüntü ışık durumu gösterilir. Otomatik kip kapalıyken manuel değerler aynen uygulanır; çubuklar otomatik değişimlerden etkilenmez. Sonuçlar gerçek nesne doğruluğu veya ortam aydınlatmasının kesin ölçümü değildir.
