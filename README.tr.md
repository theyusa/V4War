<div align="center">

<img src=".github/images/logo.png" alt="V4War Logo" width="132" />

# V4War for Android

**Yeni Nesil Android VPN, Çift Çekirdekli Proxy ve Ağ Tanılama Paketi · Sing-box & Xray**

[🇬🇧 English](README.md) · [🇹🇷 Türkçe](README.tr.md)

<p>
  <a href="https://github.com/theyusa/V4War/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/theyusa/V4War/ci.yml?branch=main&style=for-the-badge&logo=githubactions&logoColor=white&label=CI"></a>
  <a href="https://github.com/theyusa/V4War/releases"><img alt="Son Sürüm" src="https://img.shields.io/github/v/release/theyusa/V4War?include_prereleases&style=for-the-badge&logo=github&color=2088FF"></a>
  <a href="https://github.com/theyusa/V4War/releases"><img alt="İndirmeler" src="https://img.shields.io/github/downloads/theyusa/V4War/total?style=for-the-badge&logo=android&logoColor=white&color=3DDC84"></a>
  <a href="LICENSE"><img alt="Lisans" src="https://img.shields.io/badge/Lisans-GPL--3.0-blue?logo=gnu&logoColor=white&style=for-the-badge"></a>
</p>

<p>
  <img alt="Android 7.0+" src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024--35)-3DDC84?logo=android&logoColor=white&style=flat-square">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white&style=flat-square">
  <a href="https://github.com/theyusa/v4war-plugins"><img alt="Protokol Eklentileri" src="https://img.shields.io/badge/Eklentiler-7%20Multi--ABI%20Motor-8957e5?logo=android&logoColor=white&style=flat-square"></a>
  <a href="https://github.com/throneproj/ThroneForAndroid"><img alt="Upstream" src="https://img.shields.io/badge/Upstream-throneproj%2FThroneForAndroid-1f6feb?logo=github&logoColor=white&style=flat-square"></a>
  <a href="#-g%C3%BCnl%C3%BCk-upstream-senkronizasyonu"><img alt="Günlük Senkronizasyon" src="https://img.shields.io/badge/Upstream%20Sync-G%C3%BCnl%C3%BCk-0969da?logo=githubactions&logoColor=white&style=flat-square"></a>
</p>

<p>
  <a href="https://v4war.theyusa.tr/">
    <img alt="Web Sitesi ve Dokümantasyon" src="https://img.shields.io/badge/Web%20Sitesi%20%26%20Rehber-v4war.theyusa.tr-BC0000?logo=googlechrome&logoColor=white&style=for-the-badge" />
  </a>
  <a href="https://github.com/theyusa/V4War/releases">
    <img alt="APK İndir" src="https://img.shields.io/badge/%E2%AC%87%EF%B8%8F%20Son%20APK'y%C4%B1%20%C4%B0ndir-GitHub%20Releases-2088FF?logo=github&logoColor=white&style=for-the-badge" />
  </a>
  <a href="https://github.com/theyusa/v4war-plugins/releases">
    <img alt="Protokol Eklentileri" src="https://img.shields.io/badge/%F0%9F%A7%A9%20Protokol%20Eklentileri-theyusa%2Fv4war--plugins-8957e5?logo=github&logoColor=white&style=for-the-badge" />
  </a>
</p>

</div>

> **V4War**, [throneproj/ThroneForAndroid](https://github.com/throneproj/ThroneForAndroid) projesinin aktif olarak geliştirilen, F-Droid uyumlu kapsamlı bir çatalıdır (fork).
> Birleşik **Sing-box + Xray çift çekirdeği (`V4WarCore.aar`)** üzerine; geniş yerel protokol desteği (**Tailscale/Headscale, MASQUE & WARP MASQUE, Snell v4/v6, TrustTunnel, OpenVPN, OpenConnect, Xray XHTTP/mKCP/FinalMask**), modüler [**Harici Protokol Eklentileri**](https://github.com/theyusa/v4war-plugins) ekosistemi (**Tor, DNSTT, Juicity, Mieru, NaiveProxy, MasterDNS, SlipNet**), **16'sı 1 Arada Ağ Araç Kutusu**, **Root & Rootsuz Shizuku Hotspot/Proxy Paylaşımı**, **Theme Studio (Pure AMOLED)** ve **akıllı Otomatik Seçici / Proxy Zinciri yönlendirmesi** sunar.

<p align="center">
  <table>
    <tr>
      <th width="25%" align="center">Bento Ana Ekran</th>
      <th width="25%" align="center">Profiller ve Gecikme</th>
      <th width="25%" align="center">Protokol Eklentileri (7 Motor)</th>
      <th width="25%" align="center">AdBlock ve DNS Koruması</th>
    </tr>
    <tr>
      <td width="25%" align="center"><img src=".github/assets/home-screen.png" alt="V4War Ana Ekran" width="200" /></td>
      <td width="25%" align="center"><img src=".github/assets/profiles-list.png" alt="V4War Profiller Listesi" width="200" /></td>
      <td width="25%" align="center"><img src=".github/assets/protocol-plugins.png" alt="V4War Protokol Eklentileri" width="200" /></td>
      <td width="25%" align="center"><img src=".github/assets/adblock-overview.png" alt="V4War AdBlock ve DNS Koruması" width="200" /></td>
    </tr>
  </table>
</p>

---

## 📑 İçindekiler

- [Mimari ve Çift Çekirdek Motoru](#-mimari-ve-%C3%A7ift-%C3%A7ekirdek-motoru)
- [Desteklenen Protokoller ve Akıllı Yönlendirme](#-desteklenen-protokoller-ve-ak%C4%B1ll%C4%B1-y%C3%B6nlendirme)
- [Harici Protokol Eklentileri Ekosistemi](#-harici-protokol-eklentileri-ekosistemi)
- [16'sı 1 Arada Ağ Araç Kutusu ve Tanılama](#-16s%C4%B1-1-arada-a%C4%9F-ara%C3%A7-kutusu-ve-tan%C4%B1lama)
- [Hotspot ve Proxy Paylaşım Paketi](#-hotspot-ve-proxy-payla%C5%9F%C4%B1m-paketi)
- [Material 3 Expressive Arayüz, Theme Studio ve Araçlar](#-material-3-expressive-aray%C3%BCz-theme-studio-ve-ara%C3%A7lar)
- [Kurulum, Varyantlar ve Derleme](#-kurulum-varyantlar-ve-derleme)
- [Günlük Upstream Senkronizasyonu](#-g%C3%BCnl%C3%BCk-upstream-senkronizasyonu)
- [Teşekkürler, SSS ve Lisans](#-te%C5%9Fekk%C3%BCrler)

---

## ⚙️ Mimari ve Çift Çekirdek Motoru

V4War, senkronize şema doğrulaması (`sing-box.json`) ile **sing-box** ve **Xray-core** motorlarını tek bir çalışma zamanında birleştiren **`V4WarCore.aar`** üzerine inşa edilmiştir:

- **Birleşik Çift Çekirdek Yönlendirmesi:** Modern TUN ve gelen ağ yönlendirmesi için `sing-box`, `XHTTP` (`splithttp`), `mKCP`, `FinalMask`, `VLESS REALITY` ve özel Xray yapılandırmaları için ihtiyaç anında **Xray-core** çalıştırır. Ayrıca **VPN bağlandıktan sonra `.srs` kural seti indirme** ve otomatik **`geoip.dat` / `geosite.dat`** indirme desteği içerir.
- **Sansür Aşma ve `lx` İnce Ayarları:**
  - Varsayılan olarak etkinleştirilen **TLS Kayıt Parçalama (Fragment)** ve özel dialer seviyesinde **TLS tricks** (karma büyük/küçük harf SNI / ClientHello parçalama).
  - Gelişmiş **`lx` motor uzantıları**: `idle_suspend`, `command`, `chain`, sniff korumaları ve ayrıntılı aktarım ayarları.
  - **Cloudflare WARP & WARP MASQUE:** Uygulama içi kimlik kaydı ve **WireGuard**, **AmneziaWG** veya **MASQUE** (`HTTP/3` / `HTTP/2`) üzerinden çıkış zincirleme.
- **Root Gelen Ağları (`TProxy` / `Redirect`):** Standart `Android VpnService` TUN ve yalnızca Proxy modlarına ek olarak şeffaf root `TProxy` / `Redirect` inbound seçenekleri.
- **Akıllı Grup Seçerek İçe Aktarma (`ImportGroupPicker`):** Hem yerel paylaşım bağlantıları (`vless://`, `masque://`, `tailscale://`) hem de harici eklenti bağlantıları (`dnstt://`, `juicity://`, `tor://`) eklenirken profilleri Varsayılan gruba, Mevcut gruba veya **yeni oluşturulan bir gruba** yerleştirmenize olanak tanır.

---

## 🔌 Desteklenen Protokoller ve Akıllı Yönlendirme

### Yerleşik Çekirdek Protokolleri (Ek APK Gerektirmez)

| Kategori | Protokoller | Öne Çıkan Yetenekler |
|---|---|---|
| **Modern Proxy'ler** | `VLESS`, `VMess`, `Trojan`, `Shadowsocks`, `AnyTLS`, `Snell (v4 / v6)` | XTLS Vision, Xray `XHTTP` (`splithttp`), `mKCP`, `FinalMask`, `REALITY`, uTLS, ECH, Clash/sing-box içe aktarma |
| **QUIC ve Yeni Nesil** | `Hysteria 1/2`, `TUIC`, `MASQUE`, `TrustTunnel` | Tıkanıklık kontrolü, UDP aktarım modları, port atlama, Cloudflare **WARP MASQUE** kimlik üreticisi |
| **Mesh ve VPN Tünelleri** | `WireGuard`, `AmneziaWG`, `Tailscale / Headscale`, `OpenVPN`, `OpenConnect`, `SSH` | Yerel Tailscale uç noktası (`auth_key`, Headscale için `control_url`, exit node, alt ağ rotaları, Taildrop anahtarı), `.ovpn` içe aktarma, özel WireGuard reserved/MTU |
| **Temel ve Yardımcılar** | `SOCKS4/4a/5`, `HTTP(S)`, `ShadowTLS`, `Direct`, `Özel JSON` | Şema doğrulamalı yerleşik JSON düzenleyici (`sing-box.json`) |

### Akıllı Yönlendirme: Otomatik Seçici ve Proxy Zinciri

- **Otomatik Seçici (`AutoSelectorPlanner`):** Çoklu grup aktif URL testi, jitter/gecikme/katman önceliklendirme stratejileri, site bazlı pasif gerçek trafik belleği, kurulu olmayan eklentileri otomatik eleme ve `Tor` gibi dinamik anonimlik profilleri ile ön proxy arkasındaki yerel eklentileri akıllı şekilde ayıklama.
- **Proxy Zinciri (`ChainBuilder`):** Yerel protokoller, `Otomatik Seçici` ve **harici protokol eklentileri** (`PluginOutbound`) arasında çoklu atlama desteği; yerel SOCKS5 eklentileri için yalnızca giriş adımı kuralını zorlar ve **Adımları Test Et (`Test Hops`)** ile adım adım tanılama sunar.

**Desteklenen İçe Aktarma Biçimleri:** Standart paylaşım bağlantıları, `sing-box` JSON, `v2rayN`, `Shadowsocks` SIP002/008, Clash YAML outbound'ları, `.ovpn` profilleri ve deeplink bağlantıları.

---

## 🧩 Harici Protokol Eklentileri Ekosistemi

Ana APK'yı hafif ve **%100 F-Droid uyumlu** tutmak için özel ve üçüncü taraf protokol motorları **[`theyusa/v4war-plugins`](https://github.com/theyusa/v4war-plugins)** deposunda modüler APK'lar olarak sunulur:

| Eklenti | Paket Kimliği | Kategori | URI Şemaları | Gerçek Yerel Motor (`arm64-v8a`, `armeabi-v7a`, `x86_64`) |
|---|---|---|---|---|
| **DNSTT** | `tr.theyusa.v4war.plugin.dnstt` | DNS Tüneli | `dnst://`, `dnstt://` | `dnstt-client` (Go DoH / DoT / UDP DNS tüneli) |
| **Juicity** | `tr.theyusa.v4war.plugin.juicity` | QUIC | `juicity://` | `juicity/juicity` `v0.5.0` |
| **Mieru** | `tr.theyusa.v4war.plugin.mieru` | TCP / UDP | `mieru://`, `mierus://` | `enfein/mieru/v3` `v3.41.0` |
| **NaiveProxy** | `tr.theyusa.v4war.plugin.naive` | HTTP/2 · HTTP/3 | `naive://`, `naive+https://`, `naive+quic://` | `klzgrad/naiveproxy` `v154.0.8037.49-5` |
| **MasterDNS** | `tr.theyusa.v4war.plugin.masterdns` | DNS Tüneli | `masterdns://`, `stormdns://` | `masterking32/MasterDnsVPN` `v2026.11.18` |
| **SlipNet** | `tr.theyusa.v4war.plugin.slipnet` | DNS Tüneli | `slipnet://`, `slipnet-enc://`, `slipnet-bundle-enc://` | `slipstream-rust` `v0.1.1` |
| **Tor** | `tr.theyusa.v4war.plugin.tor` | Anonimlik Ağı | `tor://` | GuardianProject `tor-android` `0.4.9.18.1` (`Tor 0.4.9.18`) |

### Öne Çıkan Eklenti Özellikleri

- **İhtiyaç Anında Süreç Yönetimi (`PluginProcessGuard`):** Bağlanırken, URL testi, hız testi veya zincir adım testi yaparken ilgili eklenti motorunu otomatik başlatır; referans sayımlı kapatma ve çakışmasız loopback port yönetimi (`127.0.0.1:<port>`) uygular.
- **Uygulama İçi İndirici, SHA-256 Doğrulama ve Sabit İmza OTA (`oss` varyantı):**
  - **Ayarlar → Protokol Eklentileri** ekranından (veya eklenti ayarları ekranından) **Eklentiyi İndir / Güncelle** düğmesine dokunmanız yeterlidir.
  - APK'yı canlı ilerleme çubuğuyla indirir, **`plugins-manifest.json` içindeki boyut, SHA-256 özeti ve paket kimliğini** doğrular; ardından **Shizuku ile sessizce** veya Android **Sistem Yükleyicisi (`PackageInstaller`)** ile kurar.
  - Tüm eklentiler **sabit sürüm imza anahtarıyla** imzalandığından kaldırıp kurmaya gerek kalmadan doğrudan yerinde güncellenir.
  - **F-Droid varyantında** (`BuildConfig.IN_APP_UPDATER = false`), düğmeler tarayıcıda GitHub Releases sayfasını açar.
- **Tam Ekran M3 Expressive Varsayılanları ve Profil İçi Geçersiz Kılmalar:** Protokole özel ayarları (aktarım modu, çözümleyiciler, uTLS, MTU, tıkanıklık kontrolü, çoklama, Tor köprüleri/takılabilir aktarımlar, başlatma zaman aşımı) **Protokol Eklentileri → Ayarlar** ekranında genel varsayılan olarak veya doğrudan **Profil Yapılandırma** ekranında profil bazlı olarak düzenleyin.
- **Eksik Eklenti Akıllı Yönlendirmesi:** Kurulu olmayan bir eklentinin URI'sini içe aktardığınızda V4War otomatik olarak **Protokol Eklentileri** ekranını açar, `Tümü` sekmesine geçer ve ilgili eklenti kartına kaydırıp vurgular.

<details>
<summary>📸 Önizleme: Harici Protokol Eklentileri ve Profiller Ekranı</summary>

<table>
  <tr>
    <th width="50%" align="center">Protokol Eklentileri Merkezi</th>
    <th width="50%" align="center">Profiller ve Servis Rozetleri</th>
  </tr>
  <tr>
    <td width="50%" align="center"><img src=".github/assets/protocol-plugins.png" alt="V4War Protokol Eklentileri Merkezi" width="240" /></td>
    <td width="50%" align="center"><img src=".github/assets/profiles-list.png" alt="V4War Profiller Ekranı" width="240" /></td>
  </tr>
</table>

</details>

---

## 🧰 16'sı 1 Arada Ağ Araç Kutusu ve Tanılama

**Araçlar → Ağ** bölümünde Material 3 Expressive tasarımla dört kategoride **16 yerleşik araç** bulunur:

### Paylaşım ve İzleme
| Araç | Özellikler |
|---|---|
| **Hotspot ve Proxy Paylaşımı** | Wi-Fi Hotspot, USB RNDIS ve Bluetooth PAN üzerinden Auto / Shizuku TUN / Root `iptables` / LAN Proxy yönetimi, bağlı cihaz listesi ve canlı log çekmecesi |
| **Trafik Kullanımı** | Anlık proxy ve doğrudan yükleme/indirme hızı, oturum / uygulama UID / cihaz toplamları, görsel trafik çubukları ve profil/grup bazlı kullanım geçmişi |

### Tanılama ve Testler
| Araç | Özellikler |
|---|---|
| **DNS Sızıntı Testi** | İstemci genel çıkış IP'si ile DNS çözücü çıkış IP'sini karşılaştırır, Fake-IP / Strict Route yalıtımını ve Sistem Özel DNS (DoT) durumunu denetler |
| **STUN NAT Davranış Keşfi** | Saf Kotlin **RFC 5389 / 5780** NAT sınıflandırıcısı (Open, Full-Cone, Restricted-Cone, Port-Restricted-Cone, Symmetric), RTT/jitter/kayıp metrikleri, özel sunucu profilleri ve **fiziksel ağ VPN bypass testi** |
| **Yerel Ping** | Canlı RTT zaman çizelgesi grafiği, min/ort/maks, jitter, paket kaybı ve doğrudan fiziksel arayüz seçeneğiyle `TCP`, `UDP` ve `ICMP` gecikme ölçümü |
| **Bağlantı Testi** | **Yapay Zeka** (ChatGPT, Claude, Gemini, Grok, Perplexity, OpenRouter), **Yayın** (Netflix, YouTube, Disney+, Spotify, Twitch, TikTok), **Sosyal** (Telegram, Discord, X, Reddit) ve **Geliştirici** (GitHub, Cloudflare, Google, Wikipedia, Docker, npm) erişilebilirlik testi |
| **Traceroute** | Ara yönlendiricileri, atlama başına RTT sürelerini ve ASN/konum bilgisini gösteren çoklu atlama yol izleme aracı |
| **iPerf3** | Tünel ve fiziksel hat bant genişliği ile jitter ölçümü için yerleşik `iperf3` TCP/UDP istemcisi |
| **DNS Benchmark** | Birden fazla DoH, DoT, DoQ ve UDP DNS çözümleyicisinin yanıt sürelerini eşzamanlı kıyaslar ve sıralı grafikle gösterir |
| **SNI Zero-Rating Tarayıcı** | Kısıtlı mobil ağlarda ücretsiz (zero-rated), beyaz listeye alınmış veya CDN-fronted alan adlarını tespit etmek için TLS/HTTPS SNI taraması yapar |
| **Port Tarayıcı** | Servis ön ayarları ve özelleştirilebilir port aralıklarıyla hızlı eşzamanlı TCP port tarayıcısı |

### Sorgulama
| Araç | Özellikler |
|---|---|
| **IP Sorgulama** | **Proxy Çıkışı vs Doğrudan Fiziksel Çıkış** yan yana karşılaştırmasıyla ASN, ISS, ülke, saat dilimi ve IP sınıfı analizi |
| **DNS Sorgulama (Lookup)** | Çekirdek, Sistem DNS veya özel çözümleyiciler (`UDP`, `DoH`, `DoT`) üzerinden `A`, `AAAA`, `CNAME`, `HTTPS`, `TXT`, `MX`, `NS` ve `PTR` kayıtlarını sorgulama |

### Ağ ve Sistem
| Araç | Özellikler |
|---|---|
| **Hücresel Ağ** | Android radyo tanılama menülerine (Radio Info / `*#*#4636#*#*`) ve tercih edilen ağ türü (LTE / 5G NR sabitleme) kontrollerine hızlı erişim |
| **Ağ Arayüzleri** | Aktif ağlar, Sistem DNS, IPv4/IPv6 adresleri, alt ağ maskeleri, MTU, MAC, arayüz bayrakları, yönlendirme tabloları ve tether arayüzlerinin canlı denetimi |
| **GPS Konum Belirleyici** | Gerçek zamanlı GNSS/ağ koordinatları, doğruluk/yükseklik/yön metrikleri ve konum tanılama aracı |

<details>
<summary>📸 Önizleme: 16'sı 1 Arada Ağ Araçları ve Yedekleme Paketi</summary>

<table>
  <tr>
    <th width="33%" align="center">Ağ Araçları (1/2)</th>
    <th width="33%" align="center">Ağ Araçları (2/2)</th>
    <th width="33%" align="center">Yerel Yedek ve WebDAV</th>
  </tr>
  <tr>
    <td width="33%" align="center"><img src=".github/assets/tools-network.png" alt="V4War Ağ Araçları Üst" width="220" /></td>
    <td width="33%" align="center"><img src=".github/assets/tools-network-more.png" alt="V4War Ağ Araçları Alt" width="220" /></td>
    <td width="33%" align="center"><img src=".github/assets/backup-webdav.png" alt="V4War Yedekleme ve WebDAV" width="220" /></td>
  </tr>
</table>

</details>

---

## 🚀 Hotspot ve Proxy Paylaşım Paketi

Aktif VPN tünelinizi **Wi-Fi Hotspot**, **USB RNDIS Paylaşımı** veya **Bluetooth PAN** üzerinden diğer telefonlar, bilgisayarlar ve konsollarla **Root'lu veya Rootsuz** paylaşın:

| Mod | Yetki | Çalışma Mantığı | Öne Çıkanlar |
|---|---|---|---|
| **Otomatik (Auto)** | Uyarlanabilir | `Root → Shizuku → LAN Proxy` sırasıyla en uygun yöntemi seçer | Root veya Shizuku yoksa sorunsuz yedek moda geçer |
| **Shizuku** | Rootsuz (UID 2000) | AOSP `TestNetworkManager` + `TetheringManager` + `hev-socks5-tunnel` | Root olmadan gerçek şeffaf TUN paylaşımı, çift yığın TUN, yukarı akış izleme, ADB `127.0.0.1:5555` canlandırma, binder ölüm kurtarma |
| **Root** | `libsu` (Süper Kullanıcı) | Özel `iptables` zincirleri + `RootTetherHelper` otomatik tether | Tekilleştirilmiş kural yönetimi, IPv6 sızıntı önleme, VPN kopmasında fail-closed koruması (`Trafiği Engelle` / `Hotspot'u Durdur`) |
| **LAN Proxy** | Yetkisiz | Yerel `SOCKS5` / `HTTP` / `Mixed` port bağlama | [theyusa/Throne](https://github.com/theyusa/Throne) masaüstü ile sıfır ayarlı eşleşme, isteğe bağlı parola, UDP-over-TCP (UoT), tek tıkla `socks5://` paylaşım linki |

- 🎛️ **Hızlı Ayarlar Kutucuğu:** `HotspotShareTileService` ile bildirim panelinden tek dokunuşla paylaşımı açıp kapatın.
- 💻 **Masaüstü ile Sıfır Yapılandırma:** Bilgisayarınızda [theyusa/Throne](https://github.com/theyusa/Throne) çalıştırıp telefonun hotspot'una bağlanın ve `Settings → Basic Settings → Hotspot Ağ Geçidi` seçeneğini açın.

<details>
<summary>📸 Önizleme: LAN Paylaşımı ve Hotspot Ağ Geçidi Ekranı</summary>

<table>
  <tr>
    <th width="50%" align="center">Hotspot Ağ Geçidi</th>
    <th width="50%" align="center">Yerel Ağ Proxy (HTTP / SOCKS5)</th>
  </tr>
  <tr>
    <td width="50%" align="center"><img src=".github/assets/hotspot-share.png" alt="V4War LAN Paylaşımı ve Hotspot Ağ Geçidi Arayüzü" width="250" /></td>
    <td width="50%" align="center"><img src=".github/assets/hotspot-local-proxy.png" alt="V4War Yerel Ağ Proxy (HTTP / SOCKS5)" width="250" /></td>
  </tr>
</table>

</details>

---

## 🎨 Material 3 Expressive Arayüz, Theme Studio ve Araçlar

- **Theme Studio (`Ayarlar → Görünüm`):** Canlı mini önizleme kartıyla **Pure AMOLED**, **AMOLED**, **Koyu**, **Açık** ve **Sistem** yüzey modları, 3 tonlu tohum renk uyumu, Android 12+ **Monet** dinamik renkler ve isteğe bağlı canlı arka plan desteği.
- **Kompakt Bento Ana Ekran:** Anlık hız grafiği, CPU/RAM/Bağlantı kartları, IP gizleme anahtarı, Yönlendirme/Uygulama Proxy/Akıllı durum kapsülleri, tek dokunuşlu Hotspot kartı, hızlı STUN/DNS/Erişim kontrolleri ve hızlı profil değiştirici.
- **Akıllı Güncellemeler (`oss`):** `v4war-update.json` üzerinden SHA-256 ve imza sertifikası sabitlemeli (pinning) güncelleme denetleyicisi, sürüm notları görüntüleyici ve **Shizuku ile sessiz arka plan kurulumu** (`UpdateUserService`).
- **Yedekleme, WebDAV ve Güvenlik:** Parolalı veya masaüstü uyumlu `.v4wbackup` / eski `.thrbackup` arşivleri, WebDAV senkronizasyonu, otomatik hassas veri temizliği (`HotspotBackupSanitizer`), Reklam Engelleme (AdBlock) kural setleri, Ana Ekran Widget'ları, Android TV D-pad kumanda desteği ve debug derlemelerinde yerel **Debug HTTP API** (`/state`, `/logs`, `/crashes`, `/export`).

<details>
<summary>📸 Önizleme: Theme Studio, AdBlock ve DNS Koruması, Çok Çekirdekli Günlükler</summary>

<table>
  <tr>
    <th width="25%" align="center">Theme Studio</th>
    <th width="25%" align="center">AdBlock Genel Bakış</th>
    <th width="25%" align="center">103 Filtre Listesi</th>
    <th width="25%" align="center">Çok Çekirdekli Günlükler</th>
  </tr>
  <tr>
    <td width="25%" align="center"><img src=".github/assets/appearance-theme-studio.png" alt="V4War Theme Studio Görünüm Ayarları" width="200" /></td>
    <td width="25%" align="center"><img src=".github/assets/adblock-overview.png" alt="V4War AdBlock Genel Bakış" width="200" /></td>
    <td width="25%" align="center"><img src=".github/assets/adblock-filters.png" alt="V4War AdBlock 103 Filtre Listesi" width="200" /></td>
    <td width="25%" align="center"><img src=".github/assets/logs-viewer.png" alt="V4War Çok Çekirdekli Günlük Görüntüleyici" width="200" /></td>
  </tr>
</table>

</details>

---

## 📦 Kurulum, Varyantlar ve Derleme

### Ürün Varyantları (Flavors) ve Mimariler

V4War, `arm64-v8a`, `armeabi-v7a` ve `x86_64` (artı Universal APK) hedefleri için iki ürün varyantıyla derlenir:

| Varyant | `IN_APP_UPDATER` | Davranış |
|---|---|---|
| **`oss`** | `true` | Dahili GitHub güncelleyici + SHA-256 doğrulamalı ve Shizuku / Sistem Yükleyicisi destekli uygulama içi eklenti APK indiricisi |
| **`fdroid`** | `false` | Tam F-Droid uyumlu; uygulama içi ikili dosya indirme/yükleme kodu devredışı, güncelleme ve eklenti düğmeleri tarayıcıyı açar |

Hazır APK'ları [**V4War GitHub Releases**](https://github.com/theyusa/V4War/releases) sayfasından, isteğe bağlı protokol eklentilerini ise [**V4War Plugins Releases**](https://github.com/theyusa/v4war-plugins/releases) sayfasından indirebilirsiniz.

### Kaynak Koddan Derleme ve Test

**JDK 21** (veya 17) ile **Android SDK 35** (`buildToolsVersion = "35.0.1"`, `minSdk = 24`) gerektirir.
Yerelde derlemeden önce [`nb4a.properties`](nb4a.properties) içindeki `V4WAR_CORE_REF` sürümüne uygun `V4WarCore.aar` dosyasını `app/libs/V4WarCore.aar` konumuna ve `sing-box.json` şemasını `app/src/main/assets/schema/sing-box.json` konumuna yerleştirin:

```bash
# GitHub CLI ile güncel çekirdek dosyalarını eşitleme (örnek)
CORE_REF=$(grep '^V4WAR_CORE_REF=' nb4a.properties | cut -d= -f2)
gh release download "aar-$CORE_REF" -R theyusa/v4war-core -p V4WarCore.aar -D app/libs --clobber
gh release download "aar-$CORE_REF" -R theyusa/v4war-core -p sing-box.json -D app/src/main/assets/schema --clobber

# Hem OSS hem F-Droid varyantlarını derleyin
./gradlew :app:compileOssDebugKotlin :app:compileFdroidDebugKotlin

# Tüm JVM birim testlerini çalıştırın
./gradlew :app:testOssDebugUnitTest

# Debug APK oluşturun
./gradlew :app:assembleOssDebug
./gradlew :app:assembleFdroidDebug
```

> CI iş akışı `.github/actions/` üzerinden `V4WarCore.aar`, `routeprofiles` ve `sing-box-dashboard` bileşenlerini otomatik indirir. Ayrıntılar için [CONTRIBUTING.md](CONTRIBUTING.md) dosyasına bakın.

---

## 🔄 Günlük Upstream Senkronizasyonu

Bu depo, [`.github/workflows/sync-upstream.yml`](.github/workflows/sync-upstream.yml) iş akışı ile ana kaynak [throneproj/ThroneForAndroid](https://github.com/throneproj/ThroneForAndroid) ile senkronize kalır:

- Her gün **03:00 UTC** saatinde (veya manuel tetikleme ile) çalışır.
- Fork commit'lerini `upstream/main` üzerine (`--no-tags --empty=drop`) rebase eder ve `main` dalına göndermeden önce `:app:testOssDebugUnitTest` testlerini doğrular.
- Özel Git birleştirme sürücüleri (`.gitattributes`) V4War kimliğini, belgeleri, CI dosyalarını ve sürüm bilgilerini korur.

---

## 🙏 Teşekkürler

Açık kaynak topluluğunun değerli projeleri üzerine inşa edilmiştir:

- **Upstream:** [throneproj/ThroneForAndroid](https://github.com/throneproj/ThroneForAndroid)
- **Çekirdekler:** [theyusa/v4war-core](https://github.com/theyusa/v4war-core), [throneproj/sing-box](https://github.com/throneproj/sing-box) & [throneproj/Xray-core](https://github.com/throneproj/Xray-core)
- **Harici Protokol Eklentileri:** [theyusa/v4war-plugins](https://github.com/theyusa/v4war-plugins) (`Tor`, `DNSTT`, `Juicity`, `Mieru`, `NaiveProxy`, `MasterDnsVPN`, `slipstream-rust`)
- **Rootsuz TUN Motoru:** [heiher/hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel)
- **Yetki ve Kabuk Çatıları:** [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) & [topjohnwu/libsu](https://github.com/topjohnwu/libsu)
- **GUI Kökleri:** [MatsuriDayo/NekoBoxForAndroid](https://github.com/MatsuriDayo/NekoBoxForAndroid), [SagerNet/SagerNet](https://github.com/SagerNet/SagerNet) & [shadowsocks/shadowsocks-android](https://github.com/shadowsocks/shadowsocks-android)
- **Ağ Araçları İlhamı:** [eleutherifer/NekoBoxPlus](https://github.com/eleutherifer/NekoBoxPlus) & [ccding/go-stun](https://github.com/ccding/go-stun)
- **Masaüstü Eşi:** [theyusa/Throne](https://github.com/theyusa/Throne) & [throneproj/Throne](https://github.com/throneproj/Throne)

---

## ❓ Sıkça Sorulan Sorular (SSS)

**Root olmadan VPN bağlantımı nasıl paylaşırım?** <br/>
**Araçlar → Ağ → Hotspot ve Proxy Paylaşımı** ekranını açın. Bağlanan cihazlarda hiçbir proxy ayarı yapmadan sistem geneli şeffaf TUN paylaşımı için **Shizuku** modunu (Wi-Fi Hotspot, USB ve Bluetooth destekli), veya `SOCKS5`/`HTTP` linki paylaşmak için **LAN Proxy** modunu seçin.

**Tor, DNSTT, Juicity, Mieru, NaiveProxy, MasterDNS veya SlipNet nasıl kurulur?** <br/>
**Ayarlar → Protokol Eklentileri** ekranını açıp **Eklentiyi İndir** düğmesine dokunun (`oss` sürümünde V4War eklentiyi doğrudan indirir, SHA-256 doğrulaması yapar ve kurar; `fdroid` sürümünde GitHub Release sayfasını açar). Kurulum sonrasında protokol hem manuel `+` menüsünde hem de URI/abonelik içe aktarımlarında otomatik olarak görünür.

**Bilgisayarımla IP/Port girmeden nasıl VPN paylaşırım?** <br/>
Windows veya Linux bilgisayarınıza [theyusa/Throne](https://github.com/theyusa/Throne) kurun, telefonun hotspot ağına bağlanın ve masaüstü ayarlarından **Settings → Basic Settings → Hotspot Ağ Geçidi** seçeneğini açın. Bilgisayar otomatik bağlanır.

**Hata veya güvenlik açığı nasıl bildirilir?** <br/>
Hata ve özellik talepleri için [GitHub Issue Şablonlarını](https://github.com/theyusa/V4War/issues/new/choose), güvenlik bildirimleri için [SECURITY.md](SECURITY.md) yönergelerini kullanın.

---

## 📜 Lisans

**GNU General Public License v3.0** altında dağıtılmaktadır — tüm koşullar için [LICENSE](LICENSE) dosyasına bakın.
