# ByeDPI çekirdeği ve Android doğrulaması

Android istemcisi strateji testleri için `Mobile.openStrategyProbe` kullanır. `core` alt modülünün sürümü ile `nb4a.properties` içindeki `V4WAR_CORE_REF` aynı olmalıdır. Derleme iş akışı bu sürümün hazır AAR dosyasını indirir veya kaynak koddan derler.

## Yerel derleme

Proje kökünde Git Bash veya Bash ile çalıştırın. Android SDK, NDK, JDK, Go ve projenin kullandığı gomobile/gobind sürümleri gerekir. Sürümler için `.github/actions/v4war-core/action.yml` dosyasına bakın.

```bash
set -e
root="$PWD"
git submodule update --init core
(cd core && DEST="$root/app/libs" bash script/build_android.sh)
./gradlew :app:testOssDebugUnitTest :app:assembleOssDebug
```

## Ölçüm kapsamı

- Aynı hedefleri önce doğrudan, ardından geçici ByeDPI çıkışlarıyla ölçün. Mevcut profil listesi teste göre değişmez.
- Yalnızca HTTPS ölçülür. Yönlendirmeler ve 4xx/5xx durumları başarısız sayılır. Her hedefe aynı denetim uygulanır. Uzunluğu belirtilen gövdelerde ilk 512 bayta kadar okuma kontrolü yapılır. Gecikme yanıt başlıklarına kadarki süredir.
- İlk ölçüt, isteklerin yarısından fazlasının başarılı olduğu hedef sayısıdır. Örneğin üç isteğin yalnızca biri başarılıysa o hedef kararsız sayılır. Eşitlikte başarılı istek sayısı ve ardından başarılı isteklerin medyan süresi kullanılır. Tek tur kararlılık ölçmez.
- VPN kapalıyken de desteklenen V4War DNS sunucusu varsayılan olarak seçilir. Kullanılamıyorsa Cloudflare DoH seçilir. Cihaz DNS’i elle seçilebilir. Bu seçim yalnızca ölçümde geçerlidir. Profilin DNS veya yönlendirme kurallarını değiştirmez.
- Test sonucu uygulamanın gerçek bağlantı zincirini, ses trafiğini veya UDP erişimini doğrulamaz.
- Dosya ve URL listeleri her satırda bir komut ya da `byedpi://` bağlantısı kabul eder. JSON yedekleri favorileri, kişisel hedefleri ve içe aktarılan listeleri içerir. Abonelik adresleri yerine en son alınan komutlar dışa aktarılır.
- Kısmi seçenekler `Strategy.partial` içinde tanımlıdır. Bu komutlar görsel düzenlemede korunur, otomatik sıralamaya katılmaz. Dosya yolları yerine satır içi alan adı ve IP listeleri kullanılmalıdır.
