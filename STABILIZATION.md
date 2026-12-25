# V4War stabilizasyon kaydı

## Yerel geliştirme durumu

| İş | Durum | Kanıt ve değişiklik |
|---|---|---|
| S1-P0 Xray cooldown | UNIT_TESTED | `internal/xray/stack.go` içinde ikinci ağ bildirimi cooldown sırasında atılıyordu. Düzeltme öncesinde sanal saat bir saniye ilerlediğinde son recycle zamanı değişmedi. Artık Stack bir bekleyen zamanlayıcı tutuyor. Sekiz eşzamanlı bildirim tek ek eager restart üretiyor. Close bekleyen işi iptal ediyor. `internal/xray/stack_test.go` ve hedefli race testi geçti. |
| S1-P1 Uçuşta olan DNS yanıtı | UNIT_TESTED | Fork içinde `dns/client_fresh_lx_test.go` önce beklenen 4 yerine 3 upstream sorgusu gördü. ClearCache sonrası eski işlem kaydı tekrar dolduruyordu. `dns/client.go` sorgu anahtarında yerel nesil taşıyor ve yazmayı temizleme ile eşzamanlıyor. Kalıcı kayıt adları aynı. Bellek testi ve race testi geçti. |
| S1-P1 Manuel reset | IMPLEMENTED | `BaseService.kt` kullanıcı komutunu `mobile/instance.go` içindeki ResetNetworkManually metoduna gönderiyor. Uyanma ve ağ callback'leri eski metodu kullanıyor. İki JNI metodu AAR içinde doğrulandı. Manuel resetin uçtan uca davranış testi bekliyor. |
| S5-P0 Kaynak sabitleme | OPEN | Test sırasındaki tabanlar Android 98a90b31, core d392486 ve fork fc67c7b08 idi. go.mod içindeki 13e3f73ad545 ile test sırasındaki fork tabanı arasında 366 commit bulunuyor (rev-list aralığı). go list ve arm64 native build bilgisi yerel workspace seçimini doğruladı. |

**Derleme ve regresyon.** Go 1.27.4 ve yerel RC11 workspace ile tam core regresyonu geçti. Fork DNS, route ve option paketleri ile hedefli DNS ve Fast Fail race testleri geçti. Projenin build_android.sh betiği üç ABI için AAR üretti. AAR SHA-256 değeri `9c67eb620145ab1f850a955e3d2d0d8fea8d5a3c208320c2d3ec61fc5973ce02`. Android derlemesi ilk çalıştırmada NDK host tespitinde durdu. Sürece Windows_NT ve AMD64 ortam değerleri verildiğinde OSS ve F-Droid debug derlemeleri geçti. Her varyantta 643 test, 0 hata, 0 atlama. Sekiz APK ZIP 16 KB hizalama kontrolünden geçti. Her iki universal APK'da lib/ altındaki altışar ELF'in LOAD hizalaması en az 16 KB. Performans ölçümü ve cihaz kurulumu yapılmadı.

## Yapılacak testler

Kullanıcı kalan testleri erteledi. Yeniden başlarken aşağıdaki sırayı kullan.

- [ ] **S1 mobil reset.** Yerel hosts kaydıyla ters eşlemeyi oluştur. Uyanmanın hemen ardından manuel resetin eşlemeyi temizlediğini, aynı ağdaki otomatik uyanmanın hafif yolu kullandığını doğrula. Geçerli isteğin normal şekilde yeniden cache'lendiğini ölç.
- [ ] **S1 DNS.** Gerçek kalıcı cache ile temizleme sırasında bekleyen disk yazısı, optimistic refresh, doğrudan ve uzak DNS, sync/async reverse mapping ve FakeIP sürekliliğini ayrı ayrı doğrula. Router tarafında temizlemeden sonra tamamlanan bir sorgunun eski ters eşlemeyi yeniden ekleme ihtimali açık.
- [ ] **S1 lifecycle.** Açık lazy/full gate bağlantısı, başarısız eager restart, aynı Android Network üzerinde IP değişimi, Go ByIndex hatası ve ardından recovery, offline → aynı ağa dönüş ve reset ayarı kapalı senaryolarını çalıştır.
- [ ] **S2 Adaptive Direct IPv6.** Fiziksel link adresi, IPv6 default route ve ağ nesli için IPv4-only, dual-stack, unknown, IPv6-only ve NAT64/DNS64 matrisi. Direct DNS, remote DNS, FakeIP, explicit family, TCP fallback, UDP/QUIC, iptal ve eşzamanlı geçişleri doğrula. Adaptif politika bu değişiklik grubunda uygulanmadı.
- [ ] **S3 C10 Test 8.** Emülatörde varsayılan VLESS + domain Direct ile varsayılan Direct'i karşılaştır. Fast Fail, AAAA suppression, Chrome QUIC ve FakeIP değişkenlerini tek tek değiştir. Üretilen JSON, seçili outbound ve TCP/UDP gözlemlerini aynı deneme ile ilişkilendir. Önceki raporda Fast Fail'in her iki konumunda da Chrome QUIC hatası var. Kök neden açık.
- [ ] **S3 routing ve sızıntılar.** DNS ve IPv6 sızıntısı, uygulama routing, Chrome/Brave AdBlock istisnaları, kill switch, FakeIP, ECH/HTTPS/SVCB ve ağ geçişindeki çıkış IP'sini denetle.
- [ ] **S4 fiziksel cihaz ve performans.** POCO F5 Pro üzerinde gerçek IPv4-only Wi-Fi, IPv6 destekli Wi-Fi ve mobil veri geçişleri, Doze, ekran kapanması ve uzun süreli VPN. Erişimi olan Direct, ByeDPI, VLESS/Xray, WireGuard/AWG, WARP MASQUE, Hysteria2, TUIC ve selector/LB profilleriyle recovery süresi, bellek, CPU, batarya, goroutine ve FD baseline kaydet.
- [ ] **S5 release.** Onaylı sabit fork revizyonunu go.mod, core referansı ve CI ile hizala. GOWORK=off temiz checkout'tan AAR/APK üret ve kaynak kimliğiyle karşılaştır. Mevcut profil yükseltmesini, JNI'yi ve 16 KB sayfa boyutlu Android üzerinde uygulama açılışı/VPN bağlantısını doğrula. Cihaz kurulumu için ayrıca onay gerekiyor.

**Yayın durumu.** Yerel debug çıktıları hazır. Fiziksel ağ, protokol kapsamı ve temiz checkout doğrulaması açık. Stable RC doğrulaması açık.

## Yerel geri dönüş noktaları

| Depo | Commit | Kapsam |
|---|---|---|
| sing-box | d896d7ec3 | IPv6 Fast Fail ve probe doğrulaması |
| sing-box | 0116980ab | Reset öncesi DNS yanıtlarının cache yazmasını engelleme |
| Lite Core | 05fbd6b | Xray cooldown ve eager restart |
| Lite Core | 15ab7d2 | Arayüz kimliği, adres değişikliği ve yeniden bağlanma |
| Lite Core | c5bc29f | Tam resette DNS temizliği ve manuel reset API |
| Android | f30c9228 | Fast Fail varsayılanı ve TCP lookahead koşulları |
| Android | cc7428c1 | Manuel reset komutu ve Lite Core alt modül referansı |

Bu kod durumunu üç depoda birlikte açmak için Android cc7428c1, onun işaret ettiği Lite Core c5bc29f ve yerel Go workspace içindeki sing-box 0116980ab kullanılır. AAR ve APK yerel build çıktılarıdır. go.mod üzerindeki uzak fork sürümünü hizalama işi açıktır.
