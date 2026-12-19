# Fabrika agi: fabrika turleri, firmalar, araclar, sevkiyat, GPS

Durum: plan onaylandi (2026-12-17). Asama 1 tamam (API 0307092), asama 2 tamam (API 108723a), asama 3 tamam (API 656fc62), asama 4 tamam (API a5a31c1),
asama 5 tamam (API af6b7b8), asama 6 tamam (API 81bc637), asama 8 tamam (API d289c39), asama 9 tamam (API 8ecd7b7), asama 9b tamam (API e190d84), asama 10 tamam (API 13c22fa), asama 11 tamam (demo veri).

Kullanici kararlari (2026-12-17):
- Fabrika turleri menuleri de gizler (secenek B).
- Sevkiyat stoga bagli (secenek B): cikista tanktan/raftan duser, varista alan fabrikanin tankina/rafina girer,
  soy agaci fabrika sinirinda kopmaz.
- Yuk esnek: dokme (tanktan), hazir urun (raf: 5 L teneke, sise, koli), diger.
- Sevkiyat kendi fabrikasina da, baska sirkete de olabilir. Baska sirketler icin musteri/tedarikci gibi ayri bir
  liste (Firmalar).
- Araclarin aidiyeti farkli olabilir (fabrika, sirket, nakliyeci firma, kiralik).
- GPS kayitlarini adminler ve soforun kendisi gorur. Ayri izin olarak acilir, admin bu izne sahip olur.

Kullanici yorumlari (2026-12-17, ikinci tur):
- Ambalaj lotlari ve pirina da stokta izleniyor; sevkiyatta kaydi tutulmali (diger turu yalniz gercekten stoksuz
  seyler icin).
- Baska sirketin fabrikasina gonderim satistir: siparislerde islenir, para varsa fatura kesilir; sipariste
  "satis mi" sorulur.
- Alan taraf gonderenin soy agacini gormez (saticiya ozel). Satici isterse QR ile paylasir; okununca gelis
  gorulur.
- Fire siniri + uyari: kabul.
- Hesabi olmayan sofor: kargo takibi; ad, telefon, firma yazilir; SMS ile takip izni istenir, onaylarsa konumu
  izlenir, siparis bitince baglanti kesilir (fizibilite asagida).
- Menu eslemesi kodda sabit olmasin: preset; super admin fabrikanin menulerini degistirebilir.

Kantar ve sensorler bu planin disinda (asagida "Sonraki" bolumu).

## Bugun ne var

- `factories`: ad, kod, aktiflik. Tur yok.
- Fabrika ayrimi RLS ile: tanklar, materyaller, stok hareketleri, raflar, siparisler fabrikaya ait. Urun tanimlari,
  tedarikciler, musteriler, `finished_products.total_stock` sirket geneli.
- Bir istek (ve transaction) tek fabrikada calisir; fabrika transaction ortasinda degismez.
- Tanka giren yag tankin karisimina (tank mix) katilir; ozellikler agirlikli ortalama olur. Kaynak baglantisi
  `storage_movements.source_material_id` ile tutulur (soy agaci, geri cagirma bunu izler).
- Raflar: rafa ancak rafa konmamis stok konur (`stockIn` kurali); raf hareket turleri stock_in/out, transfer,
  order_pick/return.
- Admin rolu her izne kendiliginden sahip (`SecurityConfig`): yeni izin acilinca admin otomatik alir, baska
  rollere ayrica verilir.

## Kavramlar

| Kavram | Ne | Kimin |
|---|---|---|
| Fabrika turu | sikim, pirina, paketleme, dagitim; bir fabrikada birden fazla | sirket |
| Firma | baska sirket: alici, gonderici, nakliyeci; tesisleri (adresleri) | sirket |
| Arac | plaka, tur, kapasite, aidiyet, QR | sirket |
| Binis | sofor araci QR ile alir, birakir | sirket |
| Sevkiyat | nereden, nereye, arac, sofor, yuk satirlari, tartimlar, durum | iki ucun fabrikasi |
| Konum | seferdeki soforun telefonundan gelen noktalar | sirket |

## 1. Fabrika turleri ve menuler

- `factory_kinds` (seed): sikim, pirina, paketleme, dagitim. `factory_factory_kinds` fabrika-tur eslemesi.
- Fabrika duzenleme ekraninda turler secilir (izin `factory.manage`). Fabrika secim ekraninda ve ust cubukta
  turler yazar.
- Menu eslemesi kodda degil, **preset**:
  - Platform duzeyinde tur presetleri (tur -> menuler); super admin platform ekraninda duzenler.
  - Fabrikaya tur verilince presetlerden fabrikanin kendi menu listesi olusur (`factory_menus`). Yalniz super admin
    (sirkete girerek) o fabrikanin listesini tek tek acip kapatabilir; "presete don" ile sifirlanir.
  - Preset sonradan degisirse var olan fabrikalarin listesi kendiliginden degismez (bilerek yeniden uygulanir).
- Turu olmayan fabrika butun menuleri gorur (bugunku davranis). Izinler yine ayrica gecerli.
- Gizleme yalniz menu; API kapanmaz (bildirimden ya da baglantidan gelinen sayfa acilir).

Baslangic preseti (kullanici "mantikli" dedi):

| Menu | Sikim | Pirina | Paketleme | Dagitim |
|---|---|---|---|---|
| Takvim, Gunluk partiler | x | x | | |
| Tedarikciler | x | x | | |
| Uretim hatlari, Makineler | x | x | x | |
| Depo yonetimi (tanklar), Materyaller | x | x | x | |
| Formuller, Dolum kosulari, Ambalaj, Urun tedarikcileri | | | x | |
| Bitmis urunler, Urun depolari | | | x | x |
| Siparisler, Musteriler | | | x | x |
| Her fabrikada: Urunler, Analiz, Kalite, Bildirimler, Mesai, Yonetim, Sevkiyatlar, Araclar, Firmalar | | | | |

## 2. Firmalar

Tedarikci/tarla duzeninde: firma (ad, kod, vergi no, telefon, e-posta, adres, not, aktif) ve tesisleri (ad, adres,
il/ilce, enlem/boylam). Firmanin rolleri isaretlenir: alici, gonderici, nakliyeci. Izinler `partner.view`,
`partner.manage`.

## 3. Araclar ve binis

- Arac: plaka (tekil), tur (seed: tanker, kamyon, kamyonet, traktor + romork, binek), kapasite (kg ve/veya litre),
  aidiyet: **fabrika** (hangi fabrika), **sirket** (ortak), **firma** (nakliyeci), **kiralik** (kimden, bitis
  tarihi). Muayene ve sigorta bitis tarihleri (istege bagli, yaklasinca bildirim ileride). Aktif/pasif.
- Arac QR'i: aracin kabinine yapistirilan sabit kod; arac pasiflesince gecersiz, istenirse yenilenir.
  Plandan sapma: imzali (HMAC) degil, `OLVVEH1.` + veritabaninda saklanan 18 bayt rastgele token. Imza anahtari
  degisse de etiket gecerli kalsin, yenileyince eskisi hemen olsun diye.
- Binis: sofor QR'i okutur -> o araci alir. Bir arac ayni anda tek soforde, bir sofor ayni anda tek aracta.
  Birak dugmesiyle ya da baska sofor alinca (yonetici onayi gerekmez, kayit tutulur) biter. Binis gecmisi tutulur.
- Izinler `vehicle.view`, `vehicle.manage`, `shipment.drive` (sofor: araca binme, kendi seferleri, konum gonderme).
- Firmanin (nakliyecinin) soforunun uygulama hesabi olmayabilir: sevkiyatta sofor adi + telefonu yazi olarak.

## 4. Sevkiyat

**Uclar**: nereden ve nereye; her biri ya bu sirketin fabrikasi ya da bir firmanin tesisi. En az bir ucu bizim
fabrikamiz. Uc tur:
- Fabrika -> fabrika (ayni sirket): iki taraf da uygulamada; cikis bir fabrikada, kabul digerinde.
- Fabrika -> firma: yalniz cikis bizde; teslimi sofor ya da gonderen isaretler (teslim alan adi, imza/fotograf).
- Firma -> fabrika: yalniz kabul bizde (zeytin disi alimlar, baska sirketten yag ya da pirina).

**Durum**: hazirlaniyor -> yolda -> teslim edildi (fark varsa "farkli teslim") / iptal. Iptal yalniz yola
cikmadan.

**Yuk satirlari** (bir sevkiyatta birden fazla, karisik olabilir):
- **Dokme / materyal**: kaynak tank ya da partide duran cikti (pirina partinin ciktisi olarak materyaldir) +
  urun turu + miktar (kg/litre).
- **Hazir urun**: urun (5 L teneke, 1 L sise...) + raf/goz + adet.
- **Ambalaj**: ambalaj lotu + adet. Cikista lottan duser; alan fabrikada ayni lot kodu ve tedarikciyle yeni lot
  acilir (lot izi korunur).
- **Diger**: yalniz stokta izlenmeyen seyler (makine parcasi, numune...): aciklama + miktar + birim.

**Satis**: baska sirkete giden sevkiyat bir siparisten cikar (asagida "Siparisler").

**Tartim**: cikista dolu/bos arac (brut/dara) -> net; varista ayni. Satir miktarlari ile net arasindaki fark ve
cikis-varis farki (fire) sevkiyatta gorunur. Kantar elle; otomatik kantar sonra.

**Gorunurluk**: sevkiyat tablosu iki ucun fabrikasina da gorunur (RLS: gonderen ya da alan fabrika secili).
Izinler `shipment.view`, `shipment.create` (hazirla, yola cikar), `shipment.receive` (teslim al).

Numara: `SVK-yyyyMMdd-NNN`.

## 5. Stok baglantisi

### Dokme (tank)

Yola cikista (gonderen fabrikada, tek transaction):
1. Kaynak tanktan miktar karisima orantili cekilir (bugunku cikis kurali).
2. Cekilen yag "yoldaki materyal" olur: gonderen fabrikada, konumu sevkiyat, yeni kaynak turu `SHIPMENT`.
3. Ozellik degerleri sevkiyat satirina da kopyalanir (alan fabrika gonderenin tablolarini goremedigi icin).

Kabulde (alan fabrikada, tek transaction):
1. Alan kisi her dokme satir icin hedef tank ve gelen miktari (tartimdan) secer.
2. Alan fabrikada yeni materyal acilir: ebeveyni yoldaki materyal, ozellikleri satirdaki kopyadan.
3. Bugunku tank girisi kurallari aynen gecerli (izinli urun, olculmemis ozellik, karisim kurallari, kapasite).
4. Yoldaki materyal kapanir. Fark (fire) tank defterinde "sevkiyat firesi" olarak gorunur.

Firmaya giden: 1-2 ayni, teslimde yoldaki materyal "teslim edildi" ile kapanir. Firmadan gelen: kabul, bugunku
"disaridan giris" gibi; kaynak firma ve sevkiyat no materyalde.

### Hazir urun (raf)

- Cikista raftan duser (yeni hareket turu `shipment_out`). Kendi fabrikamiza gidiyorsa sirket geneli
  `total_stock` degismez (urun hala bizde); firmaya gidiyorsa duser (satis gibi).
- Kabulde alan fabrika raf/goz secer, `shipment_in` ile girer. Bugunku "yalniz rafa konmamis stok" kurali bu yola
  uygulanmaz.
- Dolum kosusu baglantisi satirda tasinir (geri cagirmada siseden kosuya, oradan tanka ulasmak icin).

### Ambalaj

Cikista lottan `shipment_out`; kabulde alan fabrikada yeni lot (ayni lot kodu, tedarikci, kaynak lot baglantisi).

### Soy agaci, gizlilik ve QR ile paylasim

- Kayit zinciri her zaman kopmaz: alan taraftaki materyalin ebeveyni yoldaki materyal. Bizim geri cagirma
  izlememiz (kalite) iki fabrikayi da dolasir.
- Gorme kurali: ayni sirketin fabrikalari arasinda tam zincir gorunur (soy agaci, tank defteri, geri cagirma
  fabrika sinirini gecer). Baska sirkete giden yukte alici yalniz bizim paylastigimizi gorur.
- Paylasim: gonderen isterse sevkiyat icin paylasim QR'i/baglantisi uretir (dolum kosusunun halka acik izleme
  sayfasi gibi). Okutulunca gelis yolu (hangi tanklar, partiler, tarlalar; ne kadarini gosterecegini gonderen
  secer) gorunur. Gonderen kapatinca baglanti calismaz.
- Alan sirket de OleOS kullaniyorsa, kabulde QR okutulur; baglanti materyale eklenir, kendi soy agacinda
  "gelis" olarak acilir. Sirket verisi paylasilmaz, yalniz gonderenin actigi sayfa okunur.

## 5b. Siparisler: baska sirkete satis

- Baska sirkete gonderim siparisten baslar. Sipariste "satis mi?" sorulur:
  - **Satis**: fiyatli, bugunku gibi faturalanir (Parasut vb.).
  - **Satis degil**: bedelsiz (numune, emanet, fason islem icin gonderim...); fatura yok, neden yazilir.
- Siparis kalemleri genisler: bugun yalniz hazir urun; eklenecek: dokme/materyal (urun turu + miktar), ambalaj.
  Hangi tanktan/lottan cikacagi sevkiyatta secilir.
- Siparisin sevkiyati: "Hazir" olunca sevkiyat acilir (arac, sofor), yola cikinca siparis "Gonderildi", teslimde
  "Teslim edildi". Bir sipariste birden fazla sevkiyat olabilir (parca parca).
- Alici: musteri kaydi. Firma kaydi "alici" isaretliyse musteriyle baglanir (fatura bilgisi musteriden).
- Kendi fabrikalarimiz arasi sevkiyat siparissiz.
- Baska sirketten gelen (alim) sevkiyat: kabulde kaynak firma ve istenirse alis fiyati; fatura bu planin disinda.

## 6. Sofor ekrani ve GPS

- Sofor ekrani: aracim (QR ile al/birak), bugunku seferlerim, "Yola ciktim", "Teslim ettim" (teslim alan adi,
  fotograf), varista tartim girisi.
- Konum yalniz sevkiyat "yolda" iken: telefon arka planda (Android'de kalici bildirimli on plan servisi)
  belli araliklarla konum alir, toplu gonderir; baglanti yoksa biriktirir.
- Tablo `vehicle_positions` (sevkiyat, arac, sofor, enlem, boylam, hiz, dogruluk, zaman).
- Harita OpenStreetMap ile: canli harita (yoldaki araclarin son konumu) ve sevkiyatin rotasi.
- Yeni izin `vehicle.track` (Konumlari gorme): butun araclarin konumu ve rotalari. Admin kendiliginden sahip;
  baska role verilebilir. Sofor yalniz kendi seferlerinin rotasini gorur.
- Aralik ve saklama: Acik sorular > karara baglananlar (canli, 5-10 sn; ham noktalar varsayilan 1 yil).
- KVKK: soforlere aydinlatma metni; konum yalniz sefer suresince.

### Hesabi olmayan sofor (nakliyeci, kargo)

- Sevkiyatta: sofor adi, telefonu, firmasi, plaka; kargoysa kargo firmasi + takip no (kargo firmasinin takip
  sayfasina baglanti; kargo API entegrasyonu sonra).
- SMS ile takip izni (mumkun, sartlari var):
  - Soforun telefonuna SMS gider: tek kullanimlik baglanti. Baglanti tarayicida acilir, aydinlatma metni ve
    "Konumumu paylas" onayi; onay ve zamani kaydedilir (KVKK acik riza).
  - Tarayici konumu yalniz sayfa acik ve ekran acikken gonderir (ozellikle iPhone arka planda durdurur). Kesintisiz
    takip icin ayni baglantidan uygulamayi "misafir sofor" olarak acma secenegi (giris yok, yalniz bu sevkiyat).
  - Sevkiyat teslim edilince ya da iptal olunca baglanti kendiliginden kapanir; sofor istedigi an durdurabilir.
  - SMS gondermek icin ucretli bir SMS saglayicisi (ornek: Netgsm, Iletimerkezi) ve onayli gonderici basligi
    gerekir; sirket kendi hesabini baglar (entegrasyon ayari). Saglayici yoksa baglanti WhatsApp/elle iletilir.

## 7. Zeytin toplama seferi

Bugun parti (zeytin grubu) acilirken plaka, kantar fisi vb. yaziliyor: bu, zeytini tedarikcinin kendisinin
getirdigi durum. Fabrika kendi aracini (ya da tuttugu nakliyeciyi) tarlaya gonderirse:

- Parti acma formunun ustunde iki sekme: **Kendisi getirdi** (bugunku form) ve **Biz aliyoruz** (arac + sofor ya da
  hesapsiz sofor; tedarikci ve tarla(lar); planlanan cikis).
- "Biz aliyoruz" ile acilan parti yeni bir **durumla** baslar: `yolda`. Yol bir uretim asamasi DEGIL:
  - Asamalar fabrika icindeki hat islemleri (operator doldurur, onaylar, analizde sureleri olculur); yol fabrika
    disinda, soforun isi, GPS ile izlenir, varmadan iptal edilebilir.
  - `yolda` partide asama baslatilamaz; takvimde ve gunluk listede "yolda" olarak gorunur; analiz ve raporlar
    saymaz.
  - Varis = kantar tartimi: parti `bekliyor` (bugunku pending) olur, gerisi bugunku akis (grup bolme dahil).
  - Sefer iptal olursa partisi de iptal (silinir).
- Bir sefer birden fazla tarlaya ugrayabilir: her durak kendi partisi (tedarikci/tarla izi korunur), hepsi ayni
  sefere bagli.
- Sofor hesapsizsa WhatsApp/SMS baglantisiyla takip (6).
- Tasima maliyeti (`transport_cost`) bugunku gibi partide; kendi aracimizsa ileride arac maliyetinden.

**Ayni tedarikcinin birden fazla tarlasi** (oneri, 2026-12-17): ayni mantik, durak = tarla = parti. Parti bugun
tek tarlaya bagli (`supplier_field_id`); tarla basina ayri parti tarla izini, tarla bazli verim/IAS
karsilastirmasini ve tarla basina farkli fiyati korur. Sefer ekraninda ayni tedarikcinin duraklari birlikte
gosterilir. Tarlalarin zeytini ayni kasaya karisik yuklendiyse ayri tartilamaz: o seferde "toplam" tartim ve
tahmine gore bolme kullanilir.

**Birlikte isleme (secenek, 2026-12-17)**: bugun birlikte islenmiyor ama kullaniciya secenek verilsin.
- "Bekliyor" durumundaki, YALNIZ ayni tedarikcinin (farkli tedarikci birlesmez, kullanici karari), ayni hatta, hicbir asamasi baslamamis partileri secilir ->
  "Birlikte isle" -> yeni bir parti acilir (kaynak partiler ve kilolari baglanir), kaynaklar "birlestirildi" olur.
- Iz korunur: birlesik partinin ciktisi (yag, pirina) kaynak tarlalara kilolari oraninda baglanir (tank
  karisimi gibi); geri cagirma her iki tarlaya ulasir.
- Bedeli: tarla bazli verim ve IAS o partide ayri olculemez, kilo oranina gore paylastirilir (analizde
  "birlesik" isaretli). Fiyat her kaynak partide kalir.
- Ilk asama baslamadan "Ayir" ile geri alinir.

**Ne zaman uretime gecilir** (fabrikaya gore degisir; kullanici 2026-12-17):
- Fabrika ayari, seferde degistirilebilir; varsayilan **geldikce** (kullanici "cok daha mantikli" dedi):
  - **Geldikce**: her parti kendi tartimi yapilinca `bekliyor` olur, hemen isleme alinabilir.
  - **Hepsi gelince**: seferin (ya da gunun toplama grubunun) partileri tartilsa da "Toplama tamamlandi"
    denene kadar asama baslatilamaz.
- Cok durakli seferde tartim (seferde secilir):
  - **Durak basina**: her tedarikcinin zeytini ayri kasa/cuval, ayri tartilir.
  - **Toplam**: arac toplam tartilir, tarlada girilen tahmine (kg ya da kasa sayisi) gore partilere bolunur;
    elle duzeltilebilir.

## Asamalar

Her asama API + Flutter + test; her asama ayri commit, push yok.

1. Fabrika turleri, platform presetleri, fabrikanin menu listesi (super admin duzenler), menu gizleme.
   YAZILDI: platform.app_menus / factory_kinds / factory_kind_menus (V1_07), sirkette factory_kind_assignments
   ve factory_menus (V1_05, V1_06). Uclar: `GET /api/platform/menus`, `GET|POST /api/platform/factory-kinds`,
   `PATCH /api/platform/factory-kinds/{key}` (super admin); `GET /api/factories/{id}/menus`,
   `PUT /api/factories/{id}/kinds`, `PUT /api/factories/{id}/menus`, `POST /api/factories/{id}/menus/reset`
   (super admin, sirkete girmisken). `/api/me/factories` ve `/api/factories` turleri, `/api/me/factories`
   gorunen menuleri (`menu_keys`, bos = hepsi) doner. Demo fabrikalara tur verilmedi (butun menuler).
2. Firmalar ve tesisleri (alici firma -> musteri baglantisi).
   YAZILDI: partner modulu, `partners` (alici/gonderici/nakliyeci onay kutulari, customer_id) ve `partner_sites`
   (V18_01, V18_02); izinler partner.view (73), partner.manage (74). Uclar `/api/partners` (?role, ?search,
   ?is_active) ve `/api/partners/{id}/sites`. Alici olunca musteri kaydi sales `CustomerAccounts` ile acilir: vergi
   numarasi ayni, baska firmaya bagli olmayan musteri varsa ona baglanir; firma degisince musteri (ad, iletisim,
   vergi) guncellenir; alicilik kalkinca musteri ve bag kalir. Menu anahtari `partners` (Satis), dort presette de var.
3. Araclar, arac QR'i, binis.
   YAZILDI: vehicle modulu, `vehicle_types` (seed 5 tur), `vehicles` (aidiyet fabrika/sirket/firma/kiralik; firma
   sahibi nakliyeci olmali, kiralikta herhangi firma), `vehicle_boardings` (acik binis arac ve kullanici basina tek;
   bitis nedeni left/taken_over/switched/released/deactivated) (V19_01..03); izinler vehicle.view (75),
   vehicle.manage (76), shipment.drive (77). Uclar `GET|POST /api/vehicle-types`, `/api/vehicles` (?is_active,
   ?factory_id, ?search), `GET|POST /api/vehicles/{id}/qr` (yenile), `GET /api/vehicles/{id}/boardings`,
   `POST /api/vehicles/{id}/release`, `GET /api/me/vehicle`, `POST /api/me/vehicle/board {code}`,
   `POST /api/me/vehicle/leave`. Baska sofor binerse onceki binis taken_over ile kapanir; arac pasiflesince binis
   biter. Flutter: Araclar menusu (Sevkiyat, anahtar `vehicles`), arac detayinda kabin QR'i ve binis gecmisi,
   Is merkezinde "Aracim", QR okuyucu arac kodunu tanir.
4. Sevkiyat kaydi: uclar, satirlar, tartim, durumlar, fire siniri ve uyarisi (stok baglantisi yok).
   YAZILDI: shipment modulu, `shipment_limits`, `shipment_counters`, `shipments`, `shipment_lines` (V20_01..04);
   izinler shipment.view (78), shipment.create (79), shipment.receive (80); menu anahtari `shipments` (Sevkiyat).
   Uclar `GET|POST /api/shipments` (?direction, ?status, ?search; en yeni 200), `GET|PUT /api/shipments/{id}`,
   `POST /api/shipments/{id}/depart|deliver|cancel`, `GET /api/shipment-options` (formun fabrika, firma, arac
   secenekleri), `GET /api/shipment-sources?kind=bulk|product|packaging`, `GET|PUT /api/shipment-limits` (yazma
   factory.manage). RLS: iki ucun fabrikasi gorur; gonderen hazirlar, alan teslim alir, firmaya gidende teslimi
   gonderen isaretler, firmadan geleni alan fabrika acar ve yola cikisi gormeden teslim alabilir.
   - Durum dort deger; "farkli teslim" `is_discrepant` ile teslimin ustunde. Fark (eksik ya da fazla) siniri asarsa
     neden zorunlu: KG ve LITRE satirda yuzde, digerlerinde adet, iki tartim varsa net farkta da yuzde. Varsayilan
     %0,5 ve 0 adet; fabrikanin siniri sevkiyat acilirken kopyalanir.
   - Satir kaynaginin adi, yeri ve yaklasik kg'si satira kopyalanir (alan fabrika kaynagi goremez). Birim stoktaki
     birimdir. Eldekinden fazlasi kayitta ve yola cikarken reddedilir ama stok DUSMEZ: 5. ve 6. asama `depart` ve
     `deliver` icine girer. O zamana kadar ayni stok iki sevkiyata yazilabilir.
   - Arac listede yoksa plaka yazilir; sofor yazilmadiysa aractaki (QR ile binmis) sofor alinir.
5. Dokme/materyal satirlarinin stok baglantisi (tank ve partideki cikti, pirina dahil); fabrikalar arasi geri
   cagirma; alan tarafin sinirli gorunumu.
   YAZILDI: `shipment_lines` + urun tipi, ozellik kopyasi (`attribute_values`), `shipped_material_id`,
   `received_material_id`, `target_label`; `storage_movements.shipment_line_id`; kaynak turu `SHIPMENT`. Yeni izin
   yok. Yeni uc `GET /api/shipments/{id}/receiving` (satir basina girebilecegi tanklar, firmadan gelende ozellik
   alanlari); `deliver` satirinda `storage_unit_id` ve `attribute_values`; `shipment-options` urun tiplerini verir.
   - Yola cikista tanktan ya da partiden duser, teslimde alanin sectigi tanka tank girisinin kurallariyla girer.
     Firmaya gidende teslim stogu degistirmez. Firmadan gelen dokmede urun tipi zorunlu, ozellikler teslimde
     yazilir. Hic gelmeyen (0) satir tanka girmez.
   - Plandan farklar: yoldaki materyal acik beklemez, cikista kapali acilir (alan fabrika gonderenin satirini RLS
     yuzunden kapatamaz; yoldaki yuku sevkiyat satiri gosterir). Birden fazla tip duran tanktan sevkiyat yok
     (karisimin icinden tek tip cekilemez). Bir satir tek tanka girer. On dinlendirme tanki ve partinin islenmemis
     zeytini kaynak listesinde yok.
   - Kendi fabrikamiza giden yukte zorunlu olcumu eksik materyal yola cikmaz; kapida kalmasin.
   - Soy agaci, geri cagirma ve sisedeki QR izi fabrika sinirini gecer (`CompanyWideReads`: once kayit kendi
     fabrikasinda dogrulanir, sonra sirket geneli okunur). Geri cagirma izinde `shipments`: firmaya giden yuk
     aranacak firma olarak listelenir.
   - Baska sirketten alici hicbir sey gormez; 8. asamadaki QR'a kadar boyle.
6. Hazir urun (raf) ve ambalaj (lot) satirlarinin stok baglantisi.
   YAZILDI: `finished_product_stock_movements` ve `packaging_lot_movements` + `shipment_line_id`; `shipment_lines` +
   `packaging_item_id`, `lot_code`, `product_supplier_id`, `received_packaging_lot_id`. Raf hareketleri `shipment_out` /
   `shipment_in`, lot hareketlerinde kaynak `SHIPMENT`. Yeni izin yok. `receiving` satira `slots` ve `needs_lot_code`
   ekler; `deliver` satirinda `placements` [{slot_id, quantity}] ve `lot_code`; `shipment-options` urunleri ve ambalaj
   kalemlerini verir.
   - Hazir urun: cikista raftan duser; teslimde bir ya da cok rafa girer, raflarin toplami gelen adede esit olmali.
     Kendi fabrikamiza gidende `total_stock` yolda degismez, yolda eksilen teslimde duser. Firmaya gidende cikista
     duser, firmadan gelende teslimde artar.
   - Ambalaj: teslimde ayni numarali lot varsa ona eklenir, yoksa acilir. Sevkiyatla gelen lot silinemez, sayim
     duzeltmesiyle sifirlanir. Firmadan gelende lot numarasi teslimde yazilir.
   - Firmadan gelen hazir urun ve ambalaj satirinda urun ya da kalem tanimlardan secilir; stoga girmeyecek sey
     "Diger".
   - Rafa konmamis stok, obur fabrikalarin raflarini ve yoldaki urunu saymaz (`FinishedProductDirectory.elsewhere`).
     Ambalaj kaleminin stogu secili fabrikanin lotlarindan okunur (onceden son islem yapan fabrikaninki gorunuyordu).
   - Geri cagirma raftan sevkiyatla cikan siseyi alan fabrikanin raflarinda surdurur; rafta baska sise de vardiysa
     sevkiyat "olasi" isaretlenir. Plandan fark: dolum kosusu satira yazilmaz, raf hareketlerinden bulunur.
7. Siparislerde "satis mi", yeni kalem turleri, siparisten sevkiyat, fatura.
   YAZILDI: `orders` + `is_sale`, `no_sale_reason`; `order_items` + `kind` (product/bulk/packaging), urun tipi, ambalaj
   kalemi, `unit`, `shipped_quantity` (miktar ondalikli); `invoice_lines` ayni turler ve birim; `shipments.order_id`,
   `shipment_lines.order_item_id`; siparis durumu `delivered`. Yeni izin yok. Yeni uclar `GET /api/order-item-options`,
   `GET /api/shipment-orders/{orderId}`; `GET /api/shipments?order_id=`.
   - Satis degilse neden zorunlu, fiyat yazilmaz, fatura kesilmez, satis analizine girmez. Dokme ve ambalaj kaleminde
     KDV orani siparise yazilir; satis analizi yalniz hazir urunu sayar.
   - Hazir siparise bir ya da birkac sevkiyat acilir. Siseler hazirlamada raftan alindigi icin raf sorulmaz; dokme ve
     ambalajin tanki/lotu sevkiyatta secilir. Kalandan fazlasi yazilamaz.
   - Son kalem yola cikinca siparis `shipped`, butun sevkiyatlar teslim edilince `delivered` olur. Sevkiyati olan
     siparis elle gonderildi ya da iptal yapilamaz. Yalniz siseli siparis sevkiyatsiz da gonderilebilir (kargo).
   - Musterinin firma kaydi yoksa sevkiyat acilirken alici olarak acilir.
   - Siparissiz firmaya sevkiyat acik kaldi (kullanici 2026-12-18: sevkiyat sayfasi oldugu gibi kalsin).
   - Eksik: kalani gonderilmeyecek siparis kapatilamiyor (hazir durumda kalir).
8. Sevkiyat paylasim QR'i ve okutunca gelis yolu (OleOS kullanan alici dahil).
   YAZILDI: `shipment_shares` (anahtar ve gorunecekler), `shipments.origin_company`, `origin_token`. Yeni izin yok.
   Uclar: `GET|PUT|DELETE /api/shipments/{id}/share` (shipment.create), `GET /api/public/{sirket}/shipments/{anahtar}`
   (girissiz HTML, dakikada 30), `GET|PUT|DELETE /api/shipments/{id}/origin` (alan sirket; baglama shipment.receive).
   - Yalniz firmaya yola cikmis sevkiyatta. Firma adi, numara, tarih, urun, miktar ve lot hep gorunur. Secenekler:
     olcumler ve cesit/hasat baslangicta acik; tarla, tedarikci, tank ve islem adimlari kapali (kullanici 2026-12-18).
     Alici, fiyat ve calisan hicbir secenekle gorunmez.
   - Gorunenler degisince QR ayni kalir; kapatinca acilmaz, yeniden acilirsa adres degisir.
   - Alan sirkette yalniz kisa ad ve anahtar durur; icerik her acilista gonderenden ayni sinirla okunur. Tank
     defterindeki giris ve soy agacindaki gelen materyal gelis yolunu acar.
   - Sisede hangi dolumdan geldigi kesin tutulmaz: rafin son bosalmasindan cikisa kadar giren dolumlarin hepsi yazar.
   - Eksik: baska firmadan alinip yeniden satilan yagda onceki gonderenin gelis yolu zincirlenmez; sayfada yalniz
     bizim partilerimiz gorunur.
9. Sofor ekrani + GPS + harita + `vehicle.track`.
   YAZILDI: `vehicle_positions`, `shipment_routes`, `shipment_photos`, `tracking_settings`, `location_notices`
   (V20_06..10), `shipments.arrived_at`; yeni izin vehicle.track (81). Sofor uclari (shipment.drive):
   `GET /api/me/trips`, `GET /api/me/trips/{id}`, `POST .../depart|arrive|deliver`, `GET .../route`,
   `POST /api/me/positions` (en cok 500 nokta), `GET|PUT|DELETE /api/me/location-notice`. Izleyen uclari
   (vehicle.track): `GET /api/vehicle-positions`, `GET /api/shipments/{id}/route`, `GET /api/tracking-settings`
   (yazma factory.manage); fotograf `GET /api/shipments/{id}/photo` (shipment.view).
   - Sofor uclari `/api/me/` altinda: kapidan cikis okutulunca uygulama kilitlenir, seferler kilit ekranindan acilir.
     Sofor seferlerini secili fabrikadan bagimsiz gorur; soforu yazilmamis sevkiyat, bindigi aractaysa onundur.
   - Firmaya gidende sofor teslim eder: teslim alan zorunlu, miktar, tartim ve fotograf (telefonda kucultulur).
     Plandan fark: kendi fabrikamiza gidende sofor yalniz "Vardim" der (`arrived_at`, konum durur); tank, raf ve
     varis tartimi alan fabrikanin teslim formunda.
   - Nokta, alindigi saatte yolda olan sefere yazilir: gec gelen kaybolmaz (en cok 7 gun), sefer disindaki saklanmaz.
     Aydinlatma metni onaylanmadan sunucu konum kabul etmez; sofor paylasimi kapatabilir, sefer konumsuz surer.
   - Plandan fark: noktada arac ve sofor yok, sevkiyatta yazili. Ham nokta durdukca rota ondan hesaplanir; saklama
     suresi dolunca (her gece) ozet `shipment_routes`a yazilip ham noktalar silinir.
   - Telefon: 5 sn'de bir olcum, 10 sn'de bir gonderim; duran aracta dakikada bir nokta. Harita 10 sn'de bir yenilenir.
     Android on plan servisi, arka plan konum izni istenmez: uygulama son uygulamalardan kapatilirsa konum durur,
     yeniden acilinca surer.
   - Harita doseme adresi Flutter `.env` `MAP_TILE_URL`; varsayilan OpenStreetMap'in ucretsiz sunucusu (az kullanim
     icin). Canli kullanimda ucretli saglayici gerekir. Aydinlatma metni hukukcuya gosterilmeli.
9b. Zeytin toplama seferi: parti formunda "Biz aliyoruz", `yolda` durumu, cok durakli sefer.
   YAZILDI: sefer `shipments` satiridir (`is_pickup`, `release_mode`, `weighing_mode`; cikis ucu ve yuk satiri yok,
   numara TPL-), `pickup_stops`, `pickup_settings` (V20_11, V20_12); parti durumu `on_road`. Yeni izin yok: goren
   production_batch.view, yuruten production_batch.create, sofor shipment.drive. Uclar `GET|POST /api/pickups`
   (?status), `GET|PUT /api/pickups/{id}`, `POST .../depart|weigh|complete|cancel`, `POST .../stops/{id}/skip`,
   `GET /api/pickup-options`, `PUT /api/pickup-settings` (factory.manage); sofor
   `POST /api/me/trips/{id}/stops/{id}/collect|skip`. Production modulu `ExpectedDeliveries` acar.
   - Sofor ekrani, konum, canli harita ve rota 9. asamayla ortak. Toplama seferleri sevkiyat listesinde gorunmez.
   - Yoldaki partinin varis zamani ve kilosu bos: takvim sayisi, gun listesi ve analiz kendiliginden saymaz. Asama
     yurutulemez, bolunemez, partiden silinemez. Plandan fark: takvimde gun yerine ustte "Zeytin toplama" satiri.
   - Ilk tartim varisi da isaretler, konum durur. `each`: tartilan parti hemen uretime acilir, son durakla sefer
     biter. `all`: kilo durakta bekler, duzeltilebilir; "Toplama tamamlandi" hepsini acar.
   - `total`: net kilo, soforun (yoksa planin) tahmini oraninda bolunur ya da elle yazilir (toplami tutmali).
   - Alinmayan duragin partisi silinir, nedeni kalir; hepsi alinmadiysa sefer iptal olur. Sefer ilk tartima kadar
     iptal edilebilir. Duraklar yola cikana kadar degisir.
   - Yapilmadi: 7'deki "Birlikte isleme" secenegi; birden fazla seferi kapsayan "gunun toplama grubu".
10. Hesabi olmayan sofor: SMS/baglanti ile takip izni, misafir sofor; kargo takip no.
    10 YAZILDI: `driver_links` (V20_13), `shipments.carrier_name` ve `tracking_number`. Yeni izin yok. Uclar
    `GET|PUT|DELETE /api/shipments/{id}/driver-link` (shipment.create) ve `/api/pickups/{id}/driver-link`
    (production_batch.create); girissiz `/api/public/{sirket}/trips/{anahtar}` (sayfa) ve altinda `trip`, `depart`,
    `arrive`, `deliver`, `stops/{id}/collect|skip`, `route`, `positions`, `notice`.
    - Baglantiyi seferi hazirlayan fabrika verir; telefondaki WhatsApp ya da SMS uygulamasi hazir mesajla acilir.
      Saglayici uzerinden kendiliginden SMS yapilmadi (saglayici hesabi ve onayli baslik yok).
    - Sofor degisince, fabrika kapatinca ve sefer bittikten bir gun sonra gecersizdir. Sofor stok kaynagini, olcumleri,
      siparisi, calisan adlarini ve fire sinirini gormez. Stok hareketi baglantiyi verenin adina yazilir.
    - Tarayicilar konumu yalniz HTTPS sayfada verir: alan adi ve sertifika gelene kadar sayfa seferi yurutur ama konum
      gonderemez; konum icin "Uygulamada ac" (`oleos://trip/...`, misafir ekrani, giris yok).
    - Kargo: takip numarasi varsa plaka ve sofor aranmaz. Firma takip adresleri gomulu degil; alana baglanti da yazilir.
11. Demo veri (iki fabrikali sirketlerde turler, araclar, soforler, firmalar, sevkiyatlar, ornek rotalar) ve
    sunucu kurulumu (istenirse).
    11 YAZILDI: `DemoNetwork`, yalniz `--seed` ile (`DemoDataSeeder.network`, akis ve yoklamadan sonra); testlerin
    demo verisine girmez, `DemoNetworkIT` ayrica calistirir. Anadolu Zeytin ve Milas Yayla'da: ilk fabrika sikim +
    paketleme + dagitim, ikincisi sikim + dagitim; `driver` rolu ve `sofor.<fabrika>@...` hesaplari (sifre 123);
    3 firma, 5 arac; son uc haftada fabrikalar arasi sevkiyatlar ve rotalari, bitmis toplama seferi, kargo; son gun
    yolda tanker ve toplama seferi, yarina hesapsiz sofor baglantisi. Konumlar yol boyunca hazir noktalardan; yoldaki
    araclar seed gununde kalir, sonradan ilerlemez.
12. Arac durum paneli (kullanici istegi, 2026-12-19): menudeki Araclar karti. `GET /api/vehicle-statuses`
    (`vehicle.view`; yuk `shipment.view`, konum `vehicle.track` ister), yeni tablo ve izin yok. Durum seferlerden ve
    acik binisten cikar: yolda, vardi (teslim alinmadi), donuste (disariya teslim etti, sofor hala aracta, en cok 12
    saat), sofor aracta, garajda. Garaj olculmez: seferi ve soforu olmayan arac garajda sayilir; nakliyecinin araci
    "Seferde degil". `here`: fabrikanin kendi araci, ortak ve kiralik araclar, seferi bu fabrikaya degen baska arac.

## Acik sorular

Karara baglananlar (2026-12-17):
- Menuleri yalniz super admin degistirir (sirket admini degistiremez); presetler ve fabrika listeleri.
- Firma "alici" isaretlenince musteri kaydi kendiliginden acilir ve baglanir.
- Kendi fabrikalarimiz arasinda soy agaci gizli DEGIL: ayni sirketin fabrikalari tam zinciri gorur. Gizlilik
  yalniz baska sirkete (QR ile paylasim).
- Hesapsiz soforde WhatsApp baglantisi (kullanici begendi); SMS saglayicisi istege bagli.
- GPS canli: telefon hareket halinde 5-10 sn'de bir konum alir, harita canli akar; ham noktalar sirket
  ayariyla saklanir (varsayilan 1 yil, uzatilabilir), seferin ozeti ve sadelestirilmis rotasi sevkiyat kaydiyla
  kalici. KVKK: amac ve sure aydinlatma metninde.

Kalan: yok.

## Sonraki (bu planin disinda)

- Fikir (2026-12-18, kenarda, yapilmayacak simdilik): fabrikalar arasi zeytin partisi transferi. Yalniz hicbir
  asamasi baslamamis parti, butun parti (kismi icin once "Ayir"); kimligi korunur (tedarikci, tarla, tartim,
  fiyat, analiz); yolda `yolda` durumu (9b ile ortak), varista tartim ve fire; parti ve bagli kayitlarin
  fabrikasi teslimde degisir. Yeri: 5. asamanin yani (stok baglantisi). Kendi fabrikalar arasi; baska sirkete
  zeytin satistir.

- Kantardan otomatik tartim: kantar gostergesi (RS-232/RS-485 ya da Ethernet) -> fabrikadaki kopru program ->
  API; "Kantardan al" dugmesi, yalniz kararli agirlik. Gerekli bilgi: gosterge marka/modeli, cikisi, kantar
  yazilimi, ag.
- Arac GPS cihazi (Teltonika vb.) telefon yerine/yaninda.
- Sensorler (tank seviyesi, sicaklik; 4-20 mA, Modbus, MQTT, LoRaWAN): ayri arastirma.
