# ByeDPI çekirdeği ve Android doğrulaması

Android istemcisinde `Mobile.openStrategyProbe` gerekli. Mevcut sabitlenmiş sürümün hazır AAR dosyasında bu metot bulunmuyor. Android derleme iş akışı bu nedenle ilk derlemede yamaları geçici bir kaynak kopyasına uygular. Önbellek anahtarı yamaların içeriğini kapsar.

## Yerel derleme

Proje kökünde Git Bash veya Bash ile çalıştırın. Android SDK, NDK, JDK, Go ve projenin kullandığı gomobile/gobind sürümleri gerekir. Sürümler için `.github/actions/v4war-core/action.yml` dosyasına bakın.

```bash
set -e
root="$PWD"
stage="$(mktemp -d)"
git clone --no-hardlinks core "$stage/core-src"
git -C "$stage/core-src" checkout --detach "$(git rev-parse HEAD:core)"
bash buildScript/byedpi/prepare.sh "$stage/core-src"
(cd "$stage/core-src" && DEST="$root/app/libs" bash script/build_android.sh)
./gradlew :app:testOssDebugUnitTest :app:assembleOssDebug
```

`prepare.sh` yalnızca ayrılmış derleme dizininde kullanılmalıdır. Go modül önbelleğini değiştirmez. Sabitlenmiş çekirdek ve sing-box kaynakları bu değişiklikleri yayımladığında yama adımını ve iki yamayı birlikte kaldırın. AAR içindeki `StrategyProbe.class` kontrolünü koruyun.

## Ölçüm kapsamı

- Aynı hedefleri önce doğrudan, ardından geçici ByeDPI çıkışlarıyla ölçün. Mevcut profil listesi teste göre değişmez.
- Yalnızca HTTPS ölçülür. Yönlendirmeler ve 4xx/5xx durumları başarısız sayılır. Her hedefe aynı denetim uygulanır. Uzunluğu belirtilen gövdelerde ilk 512 bayta kadar okuma kontrolü yapılır. Gecikme yanıt başlıklarına kadarki süredir.
- İlk ölçüt, isteklerin yarısından fazlasının başarılı olduğu hedef sayısıdır. Örneğin üç isteğin yalnızca biri başarılıysa o hedef kararsız sayılır. Eşitlikte başarılı istek sayısı ve ardından başarılı isteklerin medyan süresi kullanılır. Tek tur kararlılık ölçmez.
- VPN kapalıyken de desteklenen V4War DNS sunucusu varsayılan olarak seçilir. Kullanılamıyorsa Cloudflare DoH seçilir. Cihaz DNS’i elle seçilebilir. Bu seçim yalnızca ölçümde geçerlidir. Profilin DNS veya yönlendirme kurallarını değiştirmez.
- Test sonucu uygulamanın gerçek bağlantı zincirini, ses trafiğini veya UDP erişimini doğrulamaz.
- Dosya ve URL listeleri her satırda bir komut ya da `byedpi://` bağlantısı kabul eder. JSON yedekleri favorileri, kişisel hedefleri ve içe aktarılan listeleri içerir. Abonelik adresleri yerine en son alınan komutlar dışa aktarılır.
- Kısmi seçenekler `Strategy.partial` içinde tanımlıdır. Bu komutlar görsel düzenlemede korunur, otomatik sıralamaya katılmaz. Dosya yolları yerine satır içi alan adı ve IP listeleri kullanılmalıdır.
