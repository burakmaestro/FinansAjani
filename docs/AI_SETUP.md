# Finans Ajanı AI – Firebase kurulumu

AI sohbetinin gerçek cihazda çalışması için Firebase yapılandırması gerekir.

1. Firebase Console'da bu Android uygulamasını şu paket adıyla kaydet: `com.aistudio.finansajani.kpvqzm`.
2. Firebase Console > AI Services > AI Logic > Get started bölümünden **Gemini Developer API** sağlayıcısını etkinleştir.
3. Android uygulamasına ait `google-services.json` dosyasını indir.
4. GitHub deposunda Settings > Secrets and variables > Actions > New repository secret yolunu aç. Secret adı `GOOGLE_SERVICES_JSON`, değeri dosyanın tüm JSON içeriği olmalı. Dosyayı herkese açık depoya yükleme.
5. Yeni Actions çalışması bu secret'ı geçici olarak `app/google-services.json` dosyasına yazar ve APK'ya dahil eder.
6. Firebase AI Logic için App Check etkinse debug APK'nın ilk açılışında üretilen debug token Firebase Console > App Check bölümünde kayıt edilmelidir. Yayın sürümünde Play Integrity sağlayıcısı kullanılır.

Secret eklenmeden CI derlemesi devam edebilir; ancak Firebase varsayılan uygulaması oluşturulamayacağından AI istekleri çalışmaz. Bu durum temel uygulamanın diğer ekranlarını etkilemez.
