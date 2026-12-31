# AdBlock · 02 Analiz

Tasarım referansı `docs/adblock-ui-demos.html` içindeki ikinci demodur. Android uygulaması ortak tema renklerini ve gerçek sayaçları kullanır. Çalışma yerel `main` dalındadır.

## Davranış

- Analiz grafiği, oranlar ve sıralamalar seçili dönemde saklanan DNS kayıtlarını kullanır. Günlüğün saklama süresi ve 10.000 kayıt sınırı görünür geçmişi etkiler. Motor sayaçları ayrı tutulur.
- Grafiğe dokununca veya yatay sürükleyince seçilen aralığın değerleri kartlarda görünür. Seçimi kaldırmak için aynı noktaya veya zaman etiketine dokunun. Uygulama ve alan adı sıralamaları dönem genelini gösterir. Satıra dokununca aynı dönemin engellenen kayıtları açılır.
- Filtreler sekmesinde etkin listeler önce gelir. Aktif seçimi, metin araması ve kategori birlikte çalışır. Filtre sağlığında listelerin ham toplamı, motor sayaçlarında derlenmiş kural sayısı gösterilir.
- Kayıt ayrıntıları alttan açılır. Filtre kaynağı arka planda yüklenir. Kayıt satırına uzun basarak hızlı işlem yapılabilir. Uygulama, aşama, kural ve kaynak bilgileri kayıtta bulundukları ölçüde gösterilir.
- Ayarlar koruma, yönlendirme, DNS ve gizlilik, filtre güncellemeleri ve yedekleme gruplarına ayrılır. CNAME isteğe bağlıdır. HTTPS sertifikası gerekmez.

## Kontrol

PowerShell üzerinde proje kökünde çalıştırılır.

```powershell
$env:HOST_OS = "windows"
$env:PATH += ";C:\Program Files\Git\usr\bin"
.\gradlew.bat :app:assembleOssDebug :app:testOssDebugUnitTest
```

Dönem sınırları ve sıralamalar için `AdBlockAnalyticsTest`, etkin filtre sırası ve arama için `AdBlockCatalogTest`, kayıt eşleşmeleri için `AdBlockLogQueryTest` kullanılır. Görsel kontrolde açık ve koyu temada etkin liste seçimi, DNS ayrıntıları, uzun adlar ve dar ekranlar kontrol edilir. Kullanıcının telefonunda kayıt silme, istatistik sıfırlama ve kalıcı izin işlemlerini denemeyin.
