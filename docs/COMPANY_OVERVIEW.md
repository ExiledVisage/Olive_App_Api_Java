# Sirket geneli

Durum (2026-12-21): plan; kod yok. Tasarim: claude.ai/artifact/7xJDEM4Tqy5UNwMkRTierG (7 telefon ekrani).

## Kararlar (kullanici, 2026-12-21)

- Yeni, ayarlanabilir bir izin; demo veride genel mudur ve admin'de.
- Izni olan giriste once Genel'e duser; fabrikaya oradan gecer. Fabrikanin icinden Genel'e geri donulur.
- Para (alim tutari, satis) ekrani kalabalik yapmadigi yerde gorunur.
- Ilk surumde yedi sayfanin hepsi: Genel, Fabrikalar, Araclar, Kisiler, Firmalar, Satis ve stok, Uyarilar.

## Bugun ne var

- Fabrika verisi RLS ile ayrik; `TenantContext.allFactories` (islem acilmadan) ve `CompanyWideReads.read` (acik islem
  icinde) butun fabrikalari okur. `/api/integrations/**` istek duzeyinde butun fabrikalarla acilir (`FactoryFilter`).
- Sirketin olan: musteriler, tedarikciler, firmalar (partners, partner_sites), kullanicilar, araclar, izin talepleri,
  entegrasyonlar, bitmis urun katalogu. Fabrikanin olan: partiler, asamalar, tanklar, dolum, siparis (gonderen
  fabrika), giris-cikis, sevkiyat.
- Hazir olanlar fabrika icin: gunluk ozet (`/api/daily-summary`), iceridekiler (`/api/attendance/inside`), izin
  talepleri ve onayi (`/api/leave/**`, sirketin), arac durumlari (`/api/vehicle-statuses`, secili fabrika ister), canli
  konum (`/api/vehicle-positions`, sirketin), entegrasyon baglantilari (`last_error`).
- Yok: fabrika boyutunda karsilastirma, "bugun ne oldu" akisi (genel bir olay kaydi yok), fabrikanin konumu (harita
  pini icin), sevkiyatin planli varisi (gecikme yalniz planli cikistan anlasilir), stok alt siniri.

## Yetki ve istek

- Izin `company.overview` (82), V2_03'e eklenir; demo veride admin ve genel mudur (bugun `gm` kullanicisi admin
  rolunde, ayri "Genel mudur" rolu acilir: `company.overview` + `factory.all` + gorme izinleri).
- Sirket uclari `/api/company/**` altinda; `FactoryFilter` bunlari `/api/integrations/**` gibi butun fabrikalarla acar
  (baslik gerekmez). Her uc `company.overview` ister; sayfanin icindeki bolum ayrica kendi gorme iznine bakar (mesai
  icin `attendance.view`, para icin `order.view`/fiyat izni), boylece yetkisi olmayan bolum bos gelmez, hic gelmez.
- Yanit her satirda `factory_id` ve fabrika adi tasir; Flutter fabrikaya gore renk/etiket koyar.

## Flutter: giris ve gezinme

- Fabrika secim sayfasi (`factory_select_page.dart`): kullanicida `company.overview` varsa Genel'e gider, fabrika
  secmez; secili fabrika bos kalir (istekte `X-Factory-Id` yok).
- Sirket kipinde alt cubuk: Genel, Fabrikalar, Araclar, Kisiler, Menu (Firmalar, Satis ve stok, Uyarilar, Ayarlar).
- Ust cubukta "Sirket geneli" dugmesi: fabrika listesini acar; secince o fabrikanin uygulamasi (bugunku Bugun).
  Fabrika kipinde ayni yerde fabrikanin adi; dokununca "Sirket geneline don" ve oteki fabrikalar.
- Genel'deki fabrika kartina ya da bir uyariya dokununca o fabrikaya gecilir ve ilgili sayfa acilir (tank, izin,
  analiz, sevkiyat).

## Sayfalar ve uclar

### 1. Genel: `GET /api/company/today?date=`

- Toplamlar: gelen zeytin kg, cikan yag kg, dolum adedi, sevk edilen sefer; mesaide / izinli / yoldaki arac.
- Fabrika kartlari: tur, durum (calisiyor = bugun aktif parti ya da dolum; kabul var; bekleyen arac), aktif parti,
  mesaide sayisi.
- Akis: bugunun olaylari, en yeni once, fabrika etiketli. Kaynaklar (yeni tablo yok, birlesik sorgu): parti
  kabulu ve bitisi, asama kapanisi, dolum bitisi, siparis durum degisikligi, sevkiyat cikis/varis/teslim, izin
  talebi, entegrasyondan gelen siparis. Sayfali (son 50).
- Uyari ozeti: Uyarilar sayfasinin ilk uc satiri.
- Yapildi (2. asama): toplamlarda "cikan yag kg" yerine "biten parti"; yag sikim asamasinin ciktisinda (JSON)
  durdugu icin gunluk toplami guvenilir degil, yag kilosu Fabrikalar karsilastirmasinda (5. asama) gelir. Akis her
  kaynaktan en cok 50, toplam 50 satir; sayfalama yok. Izin talebi fabrikasiz ("Sirket").

### 2. Fabrikalar: `GET /api/company/factories/compare?from&to`

- Fabrika basina: gelen zeytin, yag, randiman, ortalama asitlik, pirina; dolum adedi ve firesi; tank dolulugu
  (bugun); mesaide / kadro. Fabrikanin turune uymayan olcu bos (dolum fabrikasinda randiman yok).
- Donem: bugun, bu hafta, sezon (Ekim'den bugune) ve tarih araligi. Olcu secilince fabrikalar cubukla siralanir.
- Yapildi: `/api/company/factories` fabrika listesi oldugu icin uc `/compare`; analiz izni ister, mesai sutunu
  mesai izniyle. Yag/randiman/asitlik analizdeki parti hesabi; fire = paketleme firesi / (kullanilan + fire);
  tank dolulugu litre kapasiteli son tanklarin toplami. Tarih araligi secimi ilk surumde yok (bugun/hafta/sezon).

### 3. Araclar: `GET /api/company/vehicles`, `GET /api/company/drivers`

- Bugunku arac durumlari, secili fabrikasiz: her aracin ev fabrikasi, durumu, yuku, soforu; yoldakilerin son konumu.
- Haritada yoldaki araclar konumuyla, oteki araclar ev fabrikasinin pininde. Bunun icin fabrikaya enlem/boylam
  (`factories.lat/lon`, fabrika formunda haritadan secilir; demo fabrikalara gercek ilce merkezleri).
- Soforler: aracta mi, hangi arac, nerede, ne zamandan beri; aracta degilse mesai durumu.

### 4. Kisiler: `GET /api/company/people?date=`, `GET /api/company/people/hours?from&to`

- Herkes: fabrikalari, rolu, su anki durumu. Durum kurali: icerde (son giris-cikis olayi giris, fabrikasiyla) >
  izinli (onayli izin bugunu kapsiyor) > cikti (bugun girmis, cikmis) > gelmedi (bugun plani var, giris yok) > plan
  yok.
- Fabrika basina sayilar, haftalik mesai saati (gun gun). Izin talepleri bugunku `/api/leave/**` ile; onay ayni.

### 5. Firmalar: `GET /api/company/partners?role&q&season`

- Tedarikci: getirdigi zeytin kg, ortalama asitlik, son teslim, calistigi fabrikalar; alim tutari (alim fiyati
  girilmisse).
- Musteri: acik siparis, sezon satisi (adet / kg ve tutar), son siparis, siparis verdigi fabrikalar.
- Nakliyeci: arac sayisi, bu ay sefer, calistigi fabrikalar.
- Kart Firmalar'daki firma ekranina gider (bugunku sayfa).
- Yapildi: `?kind&q` (sezon her zaman Ekim'den bugune). Bolumler: tedarikci supplier.view (alim tutari
  production_batch.price), musteri customer.view (olculer order.view), nakliyeci partner.view. Gonderici firmalar
  listede yok. Uygulamada Firmalar sirket geneli Menu sekmesinde (alt cubuga sigmadi); tedarikci sayfasinda
  getirisler fabrikanin verisi oldugu icin sirket genelinde gizli.

### 6. Satis ve stok: `GET /api/company/sales`

- Acik siparisler: duruma ve gonderen fabrikaya gore; geciken (planli teslim tarihi gecmis).
- Satilabilir stok: bitmis urun fabrika fabrika (raf), dokme yag urun tipine gore fabrika fabrika (son tanklar).
- "Azaliyor": son 30 gunun satis hizina gore 14 gunden az yetecek stok (alt sinir alani yok; sonra elle sinir
  eklenebilir).
- Pazar yerleri: baglanti durumu, son esitleme, son hata.
- Yapildi: bolumler siparis order.view, raf finished_product_storage.view, tank storage_unit.view, pazar yeri
  integration.view. Geciken = acik siparisin hazirlanan sevkiyatinin planli zamani gecmis. Satis hizi son 30 gunun
  siparis toplamasi (iade dusulur); azaliyor < 14 gun. Dokme: son tanklardaki aktif materyal, kg. Hata: son hata
  son basarili esitlemeden yeniyse. Uygulamada Menu > Satis ve stok; fabrika renkleri renk korlugune uygun sabit sira.

### 7. Uyarilar: `GET /api/company/alerts`

| Uyari | Kural | Gidilen yer |
|---|---|---|
| Tank dolmak uzere | doluluk >= %90 | fabrikanin tanki |
| Izin onayi | bekleyen talep (`leave.manage` olana) | izin talebi |
| Analiz onayi | `awaiting_approval` asama (`analysis.edit` olana) | asama |
| Muayene / sigorta / kiralama | 30 gun icinde bitiyor ya da bitmis | arac |
| Sevkiyat gecikti | hazirlaniyor ve planli cikis 2 saat gecti | sevkiyat |
| Entegrasyon hatasi | son 24 saatte `last_error` | baglanti |
| Gelmeyen calisan | plani basladi, 1 saat gecti, giris yok | kisi |

Gruplar: acil (tank, entegrasyon), onay bekleyen, yaklasan ve geciken.

- Yapildi: her tur kendi gorme izniyle: tank storage_unit.view, entegrasyon integration.view, izin leave.manage,
  analiz batch_process.view (onaylayan degil goren; genel mudur onaylamaz ama gorur, onay dugmesi asama sayfasinda
  izne gore), arac vehicle.view, sevkiyat shipment.view, gelmeyen attendance.view. Tank: etkin son tanklar, kendi
  biriminde (litre/kg, urun yogunluguyla). Entegrasyon: duraklatilmamis, son hata son basarili esitlemeden yeni
  (Satis ve stok ile ayni; 24 saat siniri yok, suren hata gorunur). Gelmeyen: fabrika basina tek satir, adlar ile;
  kural Kisiler'deki "gelmedi" (attendance modulunun `AbsentPeople` servisi). Yanit metin degil veri tasir
  (kind, subject, detail, quantity...); metin uygulamada. Uygulamada Menu > Uyarilar; Genel'de "Dikkat" ilk uc
  uyari + Hepsi. Fabrikanin kaydina (tank, asama, sevkiyat) dokununca o fabrikaya gecilir ve kayit ustte acilir;
  sirketin kaydi (izin, arac, baglanti) sirket genelinde acilir. Genel'in akis satirlari da ayni yolla acilir.

## Asamalar (her biri ayri commit; API ve Flutter birlikte)

1. Temel: izin, "Genel mudur" demo rolu, `/api/company/**` kapsami, `factories.lat/lon`; Flutter'da girisin Genel'e
   dusmesi, sirket kipinin alt cubugu, "Sirket geneli" dugmesi ve fabrikaya gecis.
2. Genel (toplamlar, fabrika kartlari, akis).
3. Araclar ve soforler (harita dahil).
4. Kisiler ve mesai.
5. Fabrikalar karsilastirma.
6. Firmalar.
7. Satis ve stok.
8. Uyarilar ve Genel'deki ozetin baglanmasi.

Her asamada iki fabrikali testler: A fabrikasinin verisi sirket ekraninda A etiketiyle, `company.overview`'suz
kullaniciya 403, fabrika gorme izni olmayan bolum bos degil yok. Sunucuya kurulum veritabani sifirlamasi ister
(izin ve `factories` migration'i degisir).
