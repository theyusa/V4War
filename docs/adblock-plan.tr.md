# V4War reklam engelleme geliştirme planı

Durum: Tasarım ve uygulama sırası hazır. Ürün kodu değişmedi. Her aşama kendi testleriyle ayrı bir commit olarak ilerler. İlk hedef güvenilir karar ve geri alınabilir güncelleme. Yeni özellikler bu temel doğrulandıktan sonra açılır.

## Başlangıç ve sınırlar

- Android dalı `feature/adblock-policy`, başlangıç `39f0c8a8`. Çalışma ağacında önceden bulunan TLS, protokol, test ekranı ve çeviri değişiklikleri korunacak. Yalnız ilgili satırlar commit edilecek.
- Ana deponun kayıtlı `core` işaretçisi `cf6017e0`, açık alt modül `bbd5433a`. Önce farkı kontrol et. Açık çekirdeği geri alma veya işaretçiyi yanlışlıkla commit etme. Çekirdek çalışmasına başlarken açık sürümden ayrı özellik dalı oluştur. Temiz ana depo kurulumunda da hangi sürümün kullanıldığını doğrula.
- `core/core/go.mod` sing-box için `761f5dc9cb86` kullanıyor. Yerel `../v4war-cores/sing-box-115` daha ileri bir sürümde. DNS değişikliklerini sabitlenmiş revizyondan ayrı worktree ve özellik dalında geliştir. Yerel denemelerde geçici modfile kullan. Yayın için bağımlılık sırası sing-box, mobil çekirdek, AAR, Android olmalı. Makineye özgü replace veya geçici dosya commit etme.
- CA, sertifika yükleme, TLS sonlandırma, HTTPS içerik inceleme, sayfaya kod ekleme, kozmetik kurallar, HTTP gövde ve URL filtreleme kapsam dışı. DNS ve bağlantıda zaten görülebilen alan adı bilgisi kullanılacak. Alan adı bilinmeyen ortak IP adresine reklam etiketi verme.
- Mevcut kullanıcıların listeleri, özel kuralları, uygulama muafiyetleri ve yönlendirmeleri korunacak. DNS dışındaki trafiği zorla başka çıkışa taşıma. Yeni kapsam seçenekleri ve CNAME ilk sürümde isteğe bağlı.

## 0. Mevcut davranışı sabitle

1. `core/core/mobile/instance.go` canlı oturumda DNS hook ve ConnectionTracker kuruyor. `adblock/tracker.go` TCP, UDP ve RejectFlow yollarını denetliyor. Bunların hangi inbound ve platformlarda gerçekten çalıştığını işaretle. Profil gecikme testleri ve bağlantı denemeleri filtrelenmemeli.
2. Android tarafında `adblock/`, `ui/adblock/`, `route/RouteRule.kt`, `outbound/config/ConfigGenerator.kt`, Route Tester ve yedekleme yollarını izle. UI ile VPN sürecinin aynı dosyalara ne zaman yazdığını kaydet.
3. Sabit örnek listeler, sahte HTTP sunucusu, yerel DNS yanıtları ve sentetik paket kimlikleri hazırla. Gerçek kullanıcı DNS kayıtlarını test verisine ekleme.
4. Başlangıç ölçümleri al. Aynı cihazda 50 bin, 250 bin ve 1 milyon alan adı için derleme süresi, yükleme sırasındaki en yüksek bellek, karar p50/p95, sorgu başına tahsis, soğuk başlangıç ve güncelleme trafiğini kaydet. Küçük listelerde de ölç.

Çıkış ölçütü: Mevcut testler ve önceki hatalar kayıtlı. Başlangıçta başarısız testler yeni değişikliklerden ayrılmış.

## 1. Tek karar motoru ve doğru öncelik

Önce başarısız regresyon testlerini yaz. Sonra `blocker.go`, `engine.go`, `mobile/adblock.go`, `FilterListUpdater.kt` ve `AdBlockController.kt` değişikliklerini bağla.

| Sıra | Karar | Kapsam |
|---|---|---|
| 1 | Ana anahtar kapalı veya uygulama açıkça muaf | Adblock işlemini atla. Normal routing engelleri geçerli kalır |
| 2 | Kapsam politikası | Bu sorgu ya da bağlantı filtrelenecek mi? |
| 3 | Kullanıcının kalıcı özel izni, ardından özel engeli | Eski özel kural sırası korunur. Çelişki arayüzde görünür |
| 4 | Kullanıcının beyaz listesi | Açık kullanıcı tercihi korunur |
| 5 | Güvenlik engeli | İndirilen reklam istisnası, geçici izin ve hazır istisnalar bunu geçemez |
| 6 | Geçici izin ve etkin hazır istisnalar | Uygulama, alan adı ve süre sınırları uygulanır |
| 7 | Desteklenen önemli reklam engeli, normal liste istisnası, normal reklam engeli | Uzak istisnalar yalnız reklam katmanında etkili |

- Hazır banka ve kamu istisnalarını elle eklenenlerden ayır. Güvenlik önceliğindeki değişikliği sürüm notuna yaz. Kaynağı saptanamayan eski kayıtları sessizce silme. Güvenlik listesi içindeki istisnaları yalnız kendi listesinin kapsamında değerlendir.
- Tek bir salt okunur karar işlevi oluştur. Sonuçta karar, neden, eşleşen alan adı, politika, kural sürümü ve varsa kaynak kimliği olsun. Normal sorgularda gereksiz metin üretme. Testler sayaç ve günlük yazmasın.
- Canlı test VPN sürecindeki aktif motoru kullansın. VPN kapalıysa son geçerli derleme ile çevrimdışı test yap ve bu durumu belirt. Uygulama veya rota seçilmediyse sonucu yalnız alan adı testi olarak göster.
- Hızlı engelleme üst alan adı izniyle çakışırsa kullanıcıya hangi kuralın baskın olduğunu göster. Üst alan adı iznini otomatik silme.

Kabul: Beyaz listedeki üst alanın özel engelli alt alanı testte ve canlı motorda engellenir. Uzak izin güvenlik engelini aşamaz. Özel izin çalışır. Aynı girdinin test ve çalışma zamanı sonuçları aynıdır.

## 2. Güvenilir güncelleme ve atomik yükleme

1. El ile güncelleme, WorkManager, liste açma/kapama, özel kural ve sıfırlama işlemlerini tek yazıcı üzerinden sırala. Birden fazla süreç yazabiliyorsa süreçler arası kilit kullan. İndirme bitince liste kimliği, adresi ve etkinlik durumunu tekrar kontrol et.
2. HTTP 200 içeriğini geçici dosyaya al. Açılmış akışta mevcut 50 MiB sınırını karakter sayısıyla değil baytlarla uygula. Satır uzunluğunu belleğe almadan sınırla. Boş, HTML, eksik ve sıfır geçerli kurallı yanıtı reddet. Şüpheli düşüşte eski sürümü koru. Başlangıç önerisi en az 1000 kuralı olan listelerde %70 düşüş. Gerçek örneklerle ayarla ve elle inceleme sun.
3. Her liste için son geçerli veri, ETag, Last-Modified, içerik özeti, son kontrol, son başarı ve son hata sakla. 304 yanıtını proxy fallback öncesinde başarı say. Yerel veri yoksa koşulsuz bir kez yeniden dene. URL değişince doğrulayıcıları sıfırla. Aynı içerik ve aynı politika için derlemeyi atla. 429 ve geçici hatalarda sınırlı artan bekleme uygula. Proxy zorunluysa doğrudan çıkma. Loglarda özel URL parametrelerini gizle.
4. Tüm derlenmiş dosyaları sürüm klasörüne yaz. Manifestte şema, dosya boyutları, özet ve sayılar olsun. Go tarafında eksiksiz yeni kural kümesini oluştur, doğrula ve tek referans değişimiyle yayınla. Sayaç, günlük callback'i ve muafiyetler korunmalı. Yeni sürümü VPN süreci kabul etmeden başarı gösterme. Boşaltma yalnız bilinçli kullanıcı işleminde geçerli.
5. Diskte son geçerli sürümü ve bir öncekini tut. Yarım kalan yayın, bozuk manifest, yetersiz disk veya işlem ölümü sonrası güvenilir sürümü seç. Bellek eşlemeleri son okuyucu bitmeden kapatılmamalı. Tüm reklam listeleri bilinçli kapatıldıysa başlangıç listesi kendiliğinden geri gelmemeli. DoH seçeneğini bağımsız tut.

Kabul: Her dosya konumunda hata enjekte et. Tek sorgu iki sürümü birden göremez. Güncelleme başarısız olduğunda eski kararlar sürer. 304 ikinci ağ isteği oluşturmaz. Silinmiş liste gecikmiş yanıtla geri dönmez.

## 3. DNS kural uyumluluğu ve liste kalitesi

- `FilterParser.kt` çıktısında kaynak, izin/engel, desteklenen önem ve atlama nedeni korunur. Hosts, düz alan adı, ABP alan adı, yorum, BOM, IDN, sondaki nokta ve alt alan sınırları ortak örneklerle sınanır.
- URL, kaynak site, belge türü veya istek bağlamı gerektiren kuralları geniş bir DNS iznine ya da engeline dönüştürme. Özellikle $document ve bağlam gerektiren bileşimleri atla. $important yalnız anlamını uygulayabildiğimiz biçimlerde desteklenir. $all için açık uyumluluk testi ekle. Tam ABP uyumu iddia etme.
- Eski normalize dosyalardan kaybolmuş bilgiyi tahmin etme. Geçerli sürümü koruyarak kaynakları yeniden indir. Başarısız kaynakları eski biçim olarak göster. Yeni şemada Room geçişi, dışa aktarma ve geri yükleme testleri zorunlu.
- Liste ekranında toplam veri satırı, desteklenen, atlanan ve nedenleri, tekrarlar ve yalnız o listenin sağladığı kuralları göster. Sayım birimlerini ayır. Bir hosts satırı birden fazla alan adı üretebilir. Benzersiz katkıyı liste sırasından bağımsız hesapla.
- Kaynak bilgisini diskte sürümle birlikte sakla. Ayrıntı açıldığında eşleşen alan adının tüm kaynaklarını getir. Sürüm artık yoksa yeni listeyi eski olayın kaynağı olarak gösterme.

Kabul: Aynı içerik aynı derlemeyi üretir. Test verisinde her sayacın değeri bilinir. Yeni bir liste başka bir listenin güvenlik kuralını kaldıramaz.

## 4. Yönlendirme üzerinden Adblock

İki çalışma biçimi sun. Varsayılan genel koruma mevcut davranışı korur. Seçili kurallarda koruma modunda yalnız açıkça seçilen kapsam filtrelenir. Ana anahtar kapalıyken hiçbir rota motoru etkinleştiremez.

| Arayüz | Davranış |
|---|---|
| Yönlendirme kuralı → Reklam engelleme → Devral | Sonraki açık tercihe, yoksa mod varsayılanına geç |
| Uygula | Bu kapsama etkin listeleri uygula. Çıkışı değiştirme |
| Muaf tut | Yalnız adblock kontrolünü atla. Normal reject ve VPN kuralları aynen işler |
| Adblock → Yönlendirme | İlgili kuralları, sıralarını ve etkili oldukları aşamayı göster |

1. Mevcut rota koşullarını yeniden kullan. Sıralamada ilk eşleşen açık adblock tercihi kazanır. Normal rota değerlendirmesinin erişemeyeceği kuralı uygulanmış gösterme. Çakışma ve gölgelenme uyarısı ekle. Eski profillerde değer Devral. Kalıcı kural kimliği kullan.
2. İlk sürümde DNS ve bağlantı aşamalarında ortak değerlendirilebilen alan adı, uygulama ve uygun inbound koşullarını destekle. Paket kimliği bulunamadığında uygulamaya özel bir izin uygulama. Genel mod genel korumayı, seçili mod eşleşmeyen trafik için kapalı durumunu korur. Bilinmeyen kimliği tanı ekranında göster.
3. DNS sorgusu sırasında hedef port, kesin outbound veya hedef IP henüz bilinmeyebilir. Bu koşulları DNS kuralı gibi değerlendirme. İlk sürümde belirsiz kombinasyonları arayüzde engelle ve gerekçesini yaz. Sonraki adımda yalnız bağlantıda uygulanabilen seçenekleri ayrı etiketle. DNS'te önceden reddedilen isteği bir çıkış muafiyetinin kurtarabileceğini varsayma.
4. `RoutedConnection`, `RoutedPacketConnection` ve `RejectFlow` aynı politikayı kullanmalı. RejectFlow çıkış seçilmeden çağrılıyorsa çıkış gerektiren kararı ertele. Alan adı olmayan IP bağlantısına tahmini engel koyma. DNS ve bağlantı olaylarını ayrı say. Aynı akışın iki callback ile iki kez yazılmasını önle.
5. DNS önbelleğinde filtrelenmiş sonuç başka uygulamaya taşınmamalı. Ham yanıtı değişmeden saklayıp her istekte politikayı uygula veya gerekli ayrımı önbellek anahtarına ekle. Android sistem DNS önbelleğini ayrıca gerçek cihazda dene.
6. Route Tester ve alan adı ekranında seçilen uygulama, eşleşen kural, çıkış ve adblock kararını ayrı göster. Ayarlar etkin oturuma uygulanamıyorsa yeniden başlatma gerektiğini bildir.

Kabul: Aynı alan adına iki uygulamadan biri izinli, diğeri engelli. Ters sorgu sırası ve sıcak önbellekte sonuç değişmez. Direct, proxy, reject, TUN, SOCKS, HTTP CONNECT ve bilinen alan adlı UDP yollarını doğrula. Adblock kapalıyken eski rota çıktısı değişmez.

## 5. İsteğe bağlı CNAME kontrolü

- Sabitlenmiş sing-box sürümünde Exchange, asenkron Exchange, Lookup ve cache hit yollarını izle. Cevap erişimi olan ortak noktada sorgu adıyla başlayan gerçek CNAME zincirini değerlendir. İlgisiz Answer ve Additional kayıtlarını dikkate alma. Ek DNS isteği üretme.
- Döngü ve derinlik sınırı koy. Başlangıç üst sınırı 16 bağlantı. A ve AAAA, farklı harf büyüklüğü, nokta, çoklu cevap, eksik zincir, FakeIP ve cache hit testlerini ekle. Eksik veriye dayanarak engel üretme.
- Kullanıcının açık izni ve paket muafiyeti korunur. Bir uzak reklam istisnası zincirdeki güvenlik engelini kaldıramaz. Ortak CDN ve banka senaryolarında yanlış engellemeyi ölç. Engellenirse mevcut DNS engel cevabını kullan. İlk sorguyla nihai kararı tek DNS olayı olarak kaydet.
- Günlükte sorgu ve eşleşen takma adı ayır. Günlük kapalıysa zincir saklama. Desteklenmeyen DNS yollarını belirt.

Kabul: Gizlenen izleyici engellenir, ilgisiz cevap engellenmez. Özellik kapalıyken yanıt ve sorgu sayısı öncekiyle aynı kalır.

## 6. Geçici izin ve günlük

- Günlükten 5 dakika, 30 dakika, VPN oturumu sonuna kadar veya kalıcı izin sun. Geçici izin varsayılan olarak yalnız tam alan adına uygulanır. Uygulama kimliği güvenilir olduğunda uygulamayla sınırlandırma sun. Kimlik belirsizse izni sessizce herkese genişletme.
- Geçici kararları çekirdekte monoton süreyle yönet. Süre bitiminde, oturum kapanınca veya elle iptalde kaldır. Geçici izinler yedeklere girmez. Kalıcı izin mevcut özel kural yolunu kullanır. Güvenlik engelinin geçici izinle kaldırılamadığını açıkla.
- Günlükte karar nedeni, liste, eşleşen kural, DNS veya bağlantı aşaması, uygulama ve rota ayrıntısı göster. Kayıt kapalıyken tanılama amacıyla kalıcı veri oluşturma. Özel URL, sorgu parametresi ve tüm trafik içeriği kaydetme.

Kabul: Sahte saat ile süre, iptal, uyku sonrası dönüş ve yeniden bağlanma testleri geçer. Arayüz kalan süreyi ve yeniden deneme gereğini gösterir.

## 7. Yayın öncesi kontroller

- Her aşamada ilgili Go paketleri ve Android birim testleri çalışır. Go yarış denetimini destekleyen ortamda eşzamanlı reload, okuyucu, bypass ve sayaç testleri çalıştır. Ayrıştırıcı ve CNAME için bozuk girdi testleri ekle.
- Android derleme varyantlarını mevcut Gradle görevlerinden doğrula. Room geçişi, eski yedek, servis yeniden başlatma, iki süreç, eski AAR ve eksik çekirdek yeteneği senaryolarını dene. Desteklenmeyen özellik açık görünmemeli.
- Fiziksel cihazda Wi-Fi/mobil geçişi, uyku, VPN yeniden bağlanması, liste güncellemesi sırasında trafik ve uzun süreli bellek davranışını ölç. Uygulama kimliğinin bulunamadığı yolları yayın notunda belirt.
- Başlangıçla aynı veri ve cihazda karşılaştır. Önerilen inceleme eşiği p95 sürede %10 artış. Bellek tepesini ayrıca raporla. Ölçülmeyen sonuçları başarılı sayma. Tüm yeni seçenekler kapalıyken gereksiz DNS veya HTTP isteği oluşmamalı.
- Önce iç test sürümü, sonra sınırlı dağıtım. CNAME ve yeni routing kapsamı bağımsız kapatılabilir. Hatalı kural sürümünde önceki geçerli derlemeye dön. Veritabanı değişikliklerini geri dönüşe uygun tut. Kullanıcı kurallarını sıfırlama.

## Sonraki oturum için başlangıç

Önce aşama 0 ve 1. Çalışma ağacını tekrar kontrol et. Geçici dizinlerin varlığına bağımlı olma. Her aşama sonunda bu belgeye commit, çalıştırılan testler, sonuç, açık risk ve sonraki adımı ekle. Bir aşama için cihaz doğrulaması eksikse bunu ayrı işaretle. Kullanıcı istemedikçe uzak depoya gönderme veya yayın yapma.

Karşılaştırma için incelenen NekoBoxPlus sürümünde [CNAME kontrolü](https://github.com/eleutherifer/NekoBoxPlus/blob/e2f3418758e95409c70b6f0a74b68c9016000b0a/workspace/sing-box/experimental/adblock/dns.go) ve [koşullu liste güncellemesi](https://github.com/eleutherifer/NekoBoxPlus/blob/e2f3418758e95409c70b6f0a74b68c9016000b0a/workspace/sing-box/experimental/adblock/service_filter_management.go) davranış örnekleridir. Karar öncelikleri ve kapsam V4War için tasarlanmıştır.

## Uygulama kaydı

- İlk dilim: çekirdek `feature/adblock-policy` dalında `5ed7d32`. Uzak ve hazır izinler derlenmiş whitelist dosyasında etiketlendi, güvenlikten sonra değerlendirilir. Android derleyici v2 klasöründe yeniden derler, manuel izinleri korur. Alan adı testinde öncelik sırası düzeltildi; canlı Go sorgu API'si ve sürüm bilgisi henüz eksik.
- Go motoru yeni kural kümesini ve sayaçlarını tek atomik referansla yayımlar. Hatalı reload ve güvenlik/uzak izin çakışması testleri dahil Go adblock testleri sabitlenmiş sing-box revizyonuyla geçti. Disk manifesti, süreçler arası yazıcı koordinasyonu ve cihaz testleri sonraki dilimde.
- Boş ve %70 üzeri şüpheli kural kaybı olan güncellemeler eski liste korunarak reddedilir. HTTP koşullu güncelleme, bayt sınırı ve kullanıcıya yeniden deneme seçenekleri henüz eksik.
- Güvenlik listesindeki istisna yalnız aynı listenin eşleşen engel kaydını derleme sırasında çıkarabilir. Üst alan engeli içindeki yalnız alt alan istisnasını doğru temsil etmek için liste bazlı karar verisi gerekir.
- Yeni Android davranışı için eşleşen core AAR derlenmeli. Eski AAR etiketli izinleri tanımaz. Alt modülün başlangıçtaki kullanıcı değişikliği nedeniyle gitlink bu aşamada ayrı tutuldu; yayın öncesinde çekirdek commit ve AAR bağlantısı doğrulanacak.

## Aşama 2 ve 3 uygulama kaydı

- Core özellik dalı: `f06d78c` (önemli kurallar ve listeye özel güvenlik istisnaları), `4afb9f4` (derlenmiş kural formatı sürümü 4). Ana depo gitlink bu yerel commit'e bağlanıyor. Uzak depolara gönderim yapılmadı.
- İndirme: ETag ve Last-Modified doğrulayıcıları, URL ve SHA-256 ile bağlanan ham içerik, 304'te yeniden indirmeme, geçerli cache yoksa tek koşulsuz istek, açılmış akışta 50 MiB ve satırda 64 KiB sınırı. Boş/HTML yanıtları reddedilir. Şüpheli %70 kayıp için liste ayrıntısından kullanıcı tarafından incelenen kural sayısı bir defaya mahsus kabul edilebilir. Zorunlu proxy geçerli değilken doğrudan istek gönderilmez. Geçici HTTP/ağ hataları WorkManager ile sınırlı artan bekleme kullanır. Retry-After başlığına özel zamanlama henüz yok.
- Yayın: işlem ve JVM kilidi, değişmez derleme klasörü, SHA-256, boyut ve sayaç manifesti, atomik current işaretçisi, önceki geçerli sürüm ve başarısız core yükleme durumunda geri dönüş. Girdi özeti sayesinde aynı içerik ve politika yeniden derlenmez. Motor onaylanan sürüm bilgisini UI'ya aktarır. Eski AAR güvenlik engellerini korur fakat yeni izin semantiğini tam uygulayamaz. UI bu durumun farkını gösterir.
- Kural kalitesi: IDN, BOM, önemli izin/engel, $all ve aynı liste içinde desteklenen $badfilter. $document ve bağlama bağlı diğer değiştiriciler atlanır. Güvenlik istisnaları aynı kaynakta değerlendirilir. Room 1→2 geçişi mevcut kullanıcı verisini korur. Liste kartında uyumlu satırlar, tekrarlar, benzersiz katkı, son kontrol, hata ve atlama nedenleri bulunur. Alan adı testinde eşleşen kaynak adları sürümle birlikte okunur. Canlı DNS olayına sürüm kimliği eklemek aşama 6'da kalır.
- Yerel testler: adblock Go birim/race testleri ve mobil adblock testleri sabitlenmiş sing-box `761f5dc9cb86` ile başarılı; Android OSS birim test grubunda 24 test. Yerel HTTP sunucusu 304 ve eksik cache retry senaryolarını, ek testler bozuk derlemeyi, scoped güvenlik ve önemli kural önceliğini kapsıyor.
- Yerel AAR üretildi: TEMP/v4check261919397/V4WarCore-adblock-v4.aar. ARM64, ARMv7 ve x86_64 kütüphaneleri ile Java policyVersion API'si doğrulandı. Ortak app/libs klasörü değiştirilmedi. Gradle'da `-Pv4warCoreAar=<mutlak AAR yolu>` seçeneğiyle yeni AAR kullanılabilir. AAR yayınlanmadan önce cihaz üzerinde Room migration, işlem ölümü, ağ kesintisi ve gerçek trafik testleri gerekir; yeni disk/bellek kullanımı için cihaz ölçümü aşama 7'de.
- Sıradaki geliştirme aşama 4 routing politikaları ve ardından aşama 5 CNAME. Önce policy-aware DNS önbelleği ve mevcut bağlantı callback'leri doğrulanmalı.

## Aşama 4 uygulama kaydı

- Routing kuralında Devral, Uygula ve Muaf tut seçenekleri ile Adblock ayarlarında Yalnızca seçili routing kuralları modu var. Eski profiller Devral değerini alır. Room 22→23 şeması, kural kimliği, profil paylaşımı ve Android yedeği alanları taşır.
- Alan adı, uygulama ve tun-in/mixed-in koşulları desteklenir. IP, port, ağ/protokol, rule-set, ters koşul ve hedef değiştirme içeren açık politikalar editörde reddedilir. Daha önceki sonlandırıcı rotanın erişilebilirliği DNS aşamasında kesinleşmiyorsa politika varsayılanına dönülür. Başlangıçtaki VPN yapılandırması değiştiğinde tekrar bağlanmak gerekir.
- DNS Exchange, ExchangeAsync ve Lookup filtre kararını ortak önbellek erişiminden önce verir. TCP, UDP ve hızlı akış yolu aynı kapsam motorunu kullanır. Route Tester çıkış, kapsam kuralı ve Adblock kararını ayrı gösterir. Android sistem DNS önbelleği ve paket kimliği bulunmayan gerçek cihaz yolları için cihaz testi bekliyor. Ayrı DNS/bağlantı günlük sınıflandırması aşama 6'da kalıyor.
- Android çalışma dalı `feature/adblock-policy`. DNS değişikliği `../v4war-cores/sing-box-adblock-policy` worktree'sinde `feature/adblock-routing` dalında. Üç depo için yerel commit kullanıldı. Varsayılan yayın bağımlılığı henüz değiştirilmedi, çünkü DNS commit'i uzak modül deposunda yok.
- Routing destekli AAR, TEMP/v4check261919397/V4WarCore-routing.aar. Yerel sing-box worktree ile geçici Go modül kopyası ve `with_adblock_routing` etiketi kullanıldı. Alternatif olarak geçici modül kopyasında sing-box replace ayarlandıktan sonra `WITH_ADBLOCK_ROUTING=1` ile `core/script/build_android.sh` kullanılabilir. Android Gradle'da `-Pv4warCoreAar=<mutlak AAR yolu>` bu AAR'ı seçer.

## Aşama 5 uygulama kaydı

- AdBlock → Ayarlar → CNAME Uncloaking varsayılan olarak kapalıdır. Destekleyen çekirdekte ayar canlı oturuma aktarılır. Eski çekirdekte denetim pasif görünür. CA veya TLS ayarı gerekmez.
- Exchange, ExchangeAsync ve Lookup ham DNS cevabındaki sorguya bağlı zinciri inceler. A, AAAA ve HTTPS sorgularında uygun terminal kaydı olan, en fazla 16 bağlantılı CNAME zincirleri desteklenir. Döngüler, çelişkili ve eksik zincirler, ilgisiz kayıtlar, Additional verisi ve FakeIP cevapları kapsam dışıdır. Açıkça belirlenmiş DNS transportu kullanan iç sorgular mevcut muafiyeti korur.
- Takma ad ilk sorgunun routing kapsamını kullanır. Kalıcı kullanıcı izinleri ve uygulama muafiyetleri korunur. Bir reklam listesinden gelen izin güvenlik hedefini geçersiz kılamaz. Bir DNS sorgusu tek AdBlock kararı üretir. Günlükte sorgulanan alan adı ve eşleşen CNAME hedefi gösterilir.
- Ortak önbelleğe ham DNS cevabı yazılır. Politika sonucu önbelleğe yazılmaz. Go yarış denetiminde modern ve eski DNS yolu, senkron/asenkron ve IPv4/IPv6/çift yığın Lookup, soğuk/sıcak bellek önbelleği ve ayar geçişleri doğrulandı. Testlerde takma ad için ek upstream sorgusu oluşmadı.
- Mobil core `d3f0dcc`, yerel sing-box `1a71dd273`. Derleme önceki aşamadaki yerel modül değiştirme ve `with_adblock_routing` yöntemini kullanır. Uzak depoya gönderim ve fiziksel cihazda canlı VPN testi yapılmadı.

## Aşama 6 uygulama kaydı

- Günlükte reklam engeline dokununca 5 dakika, 30 dakika, VPN oturumu veya kalıcı izin seçilebilir. Geçici izin tam alan adı için geçerlidir. Günlükte tek paket kimliği varsa yalnız o uygulama seçilebilir. Kimlik yoksa bütün uygulamalara izin vermek ayrı onay ister. Güvenlik ve kullanıcı engelleri geçici iznin üstündedir.
- İzinler çalışan sing-box örneğinin belleğinde tutulur. Süre Android'de cihaz uykusunda da ilerleyen monoton BOOTTIME üzerinden hesaplanır. Ayarlardaki Geçici izinler ekranında kalan süre ve kaldırma seçeneği var. VPN yeniden başlatıldığında izinler silinir.
- DNS, TCP ve UDP olayları ayrı görünür. Günlük ayrıntısı bulunan alanlarda eşleşen kural, paket, routing politikası, çıkış, CNAME hedefi ve filtre kaynağını gösterir. Kaynak adı olayın kural sürümünden okunur. Sürüm silinmişse eski olaya yeni listenin adı verilmez. Eski günlükler Room 2→3 geçişinde korunur.
- Ayrıntılı alanlar günlüğün açık olduğu durumda üretilir. Adblock kararları ham DNS önbelleğini değiştirmez. Bir CNAME isteği tek günlük olayı üretir. Android sistem DNS önbelleği ve ayrı bir Xray dahili çözümleme yolu cihaz testlerinde ayrıca değerlendirilmelidir.
- Mobil core `a03164a`, yerel sing-box `4d2e91ff3`. Masaüstü Go yarış denetimi, süre/iptal/yeni oturum, uygulama/CNAME kapsamı ve sıcak önbellek testleri başarılı. Cihazda canlı VPN, uyku, bellek ve uzun süreli kullanım ölçümleri aşama 7'de.

## Aşama 7 uygulama ve ölçüm kaydı

- Sıralı listelerde Go kural deposu aynı bayt dizisini kullanır. Sırasız giriş, tekrarlar, alt alan ve güvenlik istisnaları regresyon testinde korunur. Varsayılan politikada metadata kopyası kaldırıldı. DNS CNAME kontrolü güncel muafiyeti korur. Xray içindeki yönlendirilmemiş DNS çözümü aynı sorguyu ikinci kez global engel motoruna göndermiyor. Açıkça seçilen sunucu bootstrap çözümleyicisi mevcut muafiyeti koruyor.
- Android günlük yazımları 128 kayıtlık gruplar ve 2048 kayıtlık bekleme kuyruğu kullanır. Yoğunlukta en eski bekleyen kayıt düşer, sayaç korunur. Temizleme, VPN sürecinde bekleyen kayıtları da geçersiz kılar. Sayaç dosyası yazma sıklığı iş parçacığı oluşturmadan önce sınırlandırılır. VPN aynı kural sürümünü yeniden yüklemez.
- Android VPN sürecindeki köprünün CNAME, ayrıntılı günlük ve sürüm bilgisini gerçekten destekleyen çekirdek yöntemlerine iletmesi düzeltildi. Sorun emülatörde canlı sorgu sırasında görüldü.
- 50 bin, 250 bin ve 1 milyon sentetik sıralı reklam kuralı. Karar girdileri eşit sayıda engelli alt alan ve temiz alan içerir. Windows sayıları iki 250 ms koşusunun ortalamasıdır. Android sayıları tek 200 ms koşusudur. Süreler ortalama, bellek ise işlem başına toplam Go tahsisidir. Bunlar P95, en yüksek RSS veya pil ölçümü değildir.

| Kural | Windows karar önce → sonra | Windows yükleme önce → sonra | Windows yükleme tahsisi önce → sonra | Android ARM64 karar | Android ARM64 yükleme |
|---|---:|---:|---:|---:|---:|
| 50.000 | 530 → 201 ns | 1,75 → 1,54 ms | 4,59 → 3,43 MB | 615 ns | 17,0 ms |
| 250.000 | 420 → 219 ns | 10,29 → 7,85 ms | 23,40 → 17,65 MB | 635 ns | 45,5 ms |
| 1.000.000 | 427 → 241 ns | 43,90 → 33,46 ms | 92,76 → 69,76 MB | 782 ns | 87,4 ms |

- Varsayılan kararlar Windows ve ARM64 ölçümünde 0 bayt/0 tahsis. Alan adı ve paket koşulu içeren örnek routing kararı Android'de 32 bayt ve 1 tahsis. Fiziksel Android 13 cihazındaki test tek çalıştırılabilir Go paketiyle yapıldı. Kurulu V4War uygulamaları ve cihazın VPN ayarları değiştirilmedi.
- Go yarış testleri, sıcak DNS önbelleği testleri ve 51 Android birim testi başarılı. Yerel debug APK'nın üç ABI kütüphanesi doğrulandı. Uzun süreli pil, canlı mobil ağ geçişi, cihaz uykusunda VPN ve fiziksel cihazda canlı VPN ölçümleri açık. Yayın dar kapsamda cihaz doğrulamasından sonra yapılmalı. DNS bağımlılığı yerel worktree kullanıyor, uzak depoya gönderilmedi.

Android 13 emülatöründe son APK ile Direct profili ve canlı VPN doğrulandı. Engellenen alan adı günlükte DNS aşaması, uygulama ve liste kaynağıyla görüldü. Uygulamaya özel beş dakikalık izin verildiğinde DNS çözümü çalıştı. Kalan süre, iptal ve günlük temizleme ekranda doğrulandı. Emülatörde Wi-Fi → LTE → Wi-Fi geçişinde VPN bağlı kaldı. Yeni DNS sorgusu engellenmeye devam etti. Uygulama işlemi kapatılıp yeniden bağlanınca geçerli kural sürümü yüklendi ve yeni sorgu engellendi. Fiziksel cihazdaki uzun süreli VPN ve pil testi için bu emülatör sonuçları kullanılmamalı.

## Otomatik Tanılama ve geniş regresyon kontrolü

Hızlı test seçimi VPN açık ve kapalıyken iki AdBlock senaryosunu da içerir. İki senaryo da bağımsız seçilebilir.

- `adblock-config` filtre biçimlerini, genel modu, boş seçim kapsamını, DNS önbelleği açık ve kapalı VPN yapılandırmalarını ve proxy modunu sınar. Üretilen politikada devre dışı kuralların dışarıda kalması, uygulama kimliği ve kural sırası kontrol edilir.
- `adblock-engine` geçici bir listeyi ayrı bir Go motorunda değerlendirir. Engellenen ve temiz alan adları, yönlendirme istisnası, kimliği bilinmeyen uygulama, muaf uygulama ve kapalı motor sınanır. Etkin listelere yazmaz ve ağ isteği yapmaz. Önizleme için en az sürüm 5 politika desteği gerekir.
- Canlı DNS önbelleği ve CNAME davranışını ayrıca sing-box DNS testleri doğrular. Otomatik Tanılama'nın sentetik testleri cihazdaki canlı DNS trafiğini ölçmez.
- Yerel tam Android koşusunda 893 testten 892'si geçti. Eksik yerelleştirmeler nedeniyle `UiResourcesTest.translationsCoverUiAndKeepFormatArguments` açık kaldı. Şema testleri için ana çalışma ağacındaki `app/src/main/assets/schema/sing-box.json` kullanıldı.
