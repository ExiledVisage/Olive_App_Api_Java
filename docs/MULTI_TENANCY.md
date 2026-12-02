# Sirketler ve fabrikalar

Durum (2026-12-01): plan, kod yok. Siradaki is 1. adim (giristen sonra fabrika secimi).

## Kararlar (kullanici, 2026-12-01)

- Bir sirketin birden fazla fabrikasi olabilir. Entegrasyonlar fabrikanin degil sirketin.
- Calisanin fabrikalari veritabaninda bir kume: birden fazla fabrikada olabilir.
- Birden fazla fabrikada calismak / butun fabrikalari gormek bir yetki: basit isci yapamaz; genel mudur butun
  fabrikalarda calisabilir, muhendis butun fabrikalarin zeytinyagi verisini inceleyebilir.
- Fabrika secimi giris ekraninda degil, **giris yaptiktan sonra** cikar; secilen fabrikanin uygulamasina gidilir.
- Sirket geneli yonetici arayuzu (fabrikalari karsilastirma) kapsamli is: fikir olarak yazildi (asagida), simdilik yok.
- Super admin paneli (platformu isleten taraf) ve fabrikaya gore paket/ozellik acma: askida.

## Model

- `companies`: sirket. Simdilik tek sirket (Olivamore); tablo gelecege hazirlik.
- `factories`: `company_id`, ad, kisa kod, aktif.
- `user_factories`: kullanici - fabrika kumesi (`user_id`, `factory_id`).
- Yetki `factory.all`: sirketin butun fabrikalarina (kumede olmasa da) girer. Fabrikada ne yapabilecegini bugunku
  roller belirler (muhendis yalniz gorur, genel mudur islem yapar). Roller simdilik kisi basina, fabrikaya gore
  degismez; fabrika basina farkli rol gerekirse `user_factories`'e rol eklenir.

### Hangi veri fabrikanin, hangisi sirketin

| Fabrikanin (`factory_id`) | Sirketin (ortak) |
|---|---|
| uretim hatlari, asamalar ve uzantilari | kullanicilar, roller, yetkiler |
| partiler, asama kayitlari, incelemeler | tedarikciler |
| depolama birimleri, tanklar, materyaller, hareketler, tank olcumleri | urun ve ozellik tanimlari, proses tipleri |
| makine tipleri, makineler, parcalar, makine calismalari | bitmis urunler, receteler, fiyatlar (docs/PRICING.md) |
| dolum (bitmis urun uretimi), bitmis urun depolari ve stoklari | ambalaj kalemleri (katalog) |
| ambalaj lotlari (stok) | musteriler, siparisler, faturalar |
| giris-cikis, mesai cizelgeleri | entegrasyonlar |
| dolum kontrolleri, kalite dokumanlari | geri cagirmalar (etkilenen partiler fabrikali) |
| analiz raporlari, gunluk ozet (fabrikaya gore hesaplanir) | bildirimler (kullanicinin) |

Siparis (karar 2026-12-01): sipariste "gonderen fabrika" secilir, stok o fabrikadan duser; pazar yerine butun
fabrikalarin toplam satilabilir stogu gonderilir.

### Neden fabrika basina sema degil

Onceki onerim (2026-11-27) fabrika basina ayri semaydi. Entegrasyonlarin, katalogun ve musterilerin sirket
duzeyinde olmasi ve fabrikalarin karsilastirilmak istenmesi bunu zorlastiriyor (her karsilastirma sorgusu semalar
arasi birlesim olur). Yeni oneri:
- Sirket icinde fabrika ayrimi `factory_id` sutunuyla; karsilastirma basit `GROUP BY factory_id`.
- Sirketler arasi ayrim (baska bir firma da kullanirsa) ileride sirket basina sema ile; sizinti riski en buyuk olan
  ayrim (baska firmanin verisi) boylece sorgu filtresine bagli kalmaz.
- Fabrika filtresi tek yerden uygulanir (Hibernate filtresi / JDBC sorgularinda ortak yardimci) ve testlerde iki
  fabrikali veriyle "A fabrikasi B'nin verisini goremez" denetlenir.

## 1. adim: giristen sonra fabrika secimi (siradaki is)

API:
- Migration'lar: `companies`, `factories`, `user_factories`; fabrikanin tablolarina `factory_id NOT NULL` (dev
  veritabani sifirlanir, mevcut veri "Merkez" fabrikasina).
- `GET /api/me/factories`: girebildigi fabrikalar (kumesi; `factory.all` varsa sirketin hepsi).
- Her istekte `X-Factory-Id` basligi: sunucu kullanicinin o fabrikaya girebildigini denetler, yoksa 403. Fabrikanin
  verisine dokunan uc basliksiz 400 doner; sirket duzeyindeki uclar baslik istemez.
- Fabrika yonetimi: `factory.manage` ile fabrika ekleme/duzenleme, kullanicinin fabrikalarini secme.
- Zamanlanmis isler (hatirlatmalar, gunluk ozet) fabrika fabrika doner; entegrasyon isleri sirket duzeyinde.
- Demo veri: iki fabrika (biri az veriyle), bir kullanici iki fabrikada, biri `factory.all` ile.

Flutter:
- Giris ayni. Giristen sonra: tek fabrikasi varsa dogrudan girer; birden fazlaysa **fabrika secim ekrani**.
- Secilen fabrika telefonda hatirlanir; ust cubukta fabrika adi, menude "Fabrika degistir".
- Butun isteklere `X-Factory-Id` eklenir (api_client tek yerden).
- Kullanici duzenlemede "Fabrikalari" secimi; yetkiler ekraninda `factory.all`.

## Fikir: sirket geneli yonetici arayuzu (simdilik yapilmayacak)

Fabrika secim ekraninda fabrikalarin yaninda bir de "Genel" girisi; orada butun fabrikalar birlikte:
- Takvim: gun gun fabrika basina gelen parti sayisi ("bugun A'dan 12, B'den 7 parti").
- Karsilastirma: randiman, asitlik, IAS, uretim miktari, tank dolulugu, mesai; fabrika fabrika yan yana (bugunku
  Karsilastir sekmesinin fabrika boyutu).
- Ozet kartlari: fabrika basina aktif parti, acik siparis, iceride olan isci, entegrasyon hatalari.
- Bir fabrikaya tiklayinca o fabrikanin kendi uygulamasina gecilir.
Yetki: `factory.all` + ayri `company.overview`.
