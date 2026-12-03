# Sirketler ve fabrikalar

Durum (2026-12-02): 1. adim (giristen sonra fabrika secimi) yazildi, API ve Flutter; testler geciyor (API 328,
Flutter 214), commit ve sunucu kurulumu yok. Siradaki is 2. adim (sirket basina sema); ikisi birlikte commit edilip
sunucuya kurulacak (APK 1.0.48). Surumden once sart olanlar en altta.

## Kararlar (kullanici, 2026-12-02): birden fazla sirket

- Uygulamayi birden fazla sirket kullanacak. Islevsellik herkese ayni (kod ortak); veri tamamen sirketin.
- Sirketin icindeki verinin hicbiri ortak degil, preset olarak da paylasilmaz: roller, urunler ve ozellik
  tanimlari, receteler ve formuller, surec tipleri, uretim hatlari, dolum, ambalaj, fiyatlar, musteriler,
  tedarikciler, entegrasyonlar, faturalar. Hazir sablonlar (preset) sonraki asamanin konusu; gelirse sirkete kopya
  olarak verilir ve kopya sirketin olur.
- Ayni gercek musteri ya da tedarikci birden fazla sirketle calisabilir; her sirket onu kendi kaydi olarak tutar
  (ortak musteri havuzu yok). Musteri ya elle girilir ya da sirketin entegrasyonundan gelen siparisle o sirkete
  acilir (bugunku siparis cekme akisi, aramayi sirket icinde yapacak).
- Bugunku demo veri Olivamore sirketinin. Yeni sirket bos baslar: bir admin kullanici ve bir fabrika.
- Bir kullanici tek bir sirkete ait olur (birden fazla sirkette calismaz). Giriste sirket kullanicidan bulunur,
  secilmez; birden fazla fabrikasi varsa yalniz fabrika secer.
- Kullanici (proje sahibi) super admin: butun sirketleri gorur ve yonetir. Sirket rollerinin ustunde ayri bir yetki;
  ayrintisi (sirket acma, sirkete girme, panel) ayri konu.
- Ortak kalan yalniz koda ait listeler: izin adlari (rollere hangi iznin verilecegi sirketin) ve asama eklenti
  turleri (kronometre, makine hatti; acip kapatmak ve ayarlari sirketin). Uygulamanin hesaplari (randiman vb.) kod.

## Kararlar (kullanici, 2026-12-01): fabrikalar

- Bir sirketin birden fazla fabrikasi olabilir. Entegrasyonlar fabrikanin degil sirketin.
- Calisanin fabrikalari veritabaninda bir kume: birden fazla fabrikada olabilir.
- Birden fazla fabrikada calismak / butun fabrikalari gormek bir yetki: basit isci yapamaz; genel mudur butun
  fabrikalarda calisabilir, muhendis butun fabrikalarin zeytinyagi verisini inceleyebilir.
- Fabrika secimi giris ekraninda degil, **giris yaptiktan sonra** cikar; secilen fabrikanin uygulamasina gidilir.
- Sirket geneli yonetici arayuzu (fabrikalari karsilastirma) kapsamli is: fikir olarak yazildi (asagida), simdilik yok.
- Super admin paneli (platformu isleten taraf) ve fabrikaya gore paket/ozellik acma: askida.

## Model

- `companies`: sirket. Simdilik tek sirket (Olivamore); 2. adimda sirket verisi buna baglanir.
- `factories`: `company_id`, ad, kisa kod, aktif.
- `user_factories`: kullanici - fabrika kumesi (`user_id`, `factory_id`).
- Yetki `factory.all`: sirketin butun fabrikalarina (kumede olmasa da) girer. Fabrikada ne yapabilecegini bugunku
  roller belirler (muhendis yalniz gorur, genel mudur islem yapar). Roller simdilik kisi basina, fabrikaya gore
  degismez; fabrika basina farkli rol gerekirse `user_factories`'e rol eklenir.

### Hangi veri fabrikanin, hangisi sirketin

| Fabrikanin (`factory_id`) | Sirketin (2. adimda `company_id`) |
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
- Sirketler arasi ayrim: sirket basina sema (karar 2026-12-02, asagida "2. adim"); fabrika ayrimi her sirketin
  semasi icinde RLS ile.
- Fabrika filtresi tek yerden uygulanir (Hibernate filtresi / JDBC sorgularinda ortak yardimci) ve testlerde iki
  fabrikali veriyle "A fabrikasi B'nin verisini goremez" denetlenir.

## 1. adim: giristen sonra fabrika secimi (yapildi)

### Fabrika suzgeci: satir guvenligi (RLS)

Sorgulara tek tek `factory_id` kosulu eklenmedi; PostgreSQL satir guvenligi kullanildi:
- Fabrikanin 53 tablosunda `factory_id bigint DEFAULT current_factory_id() NOT NULL`, fabrikaya FK, indeks ve
  `USING/WITH CHECK (factory_id = current_factory_id())` politikasi (her tablonun kendi migration'inda).
- `current_factory_id()` baglantinin `app.factory_id` ayarini okur (`factory/V1_02`). Politika `olive_app` rolune
  uygulanir; tablolarin sahibi olan baglanti kullanicisi (migration, demo veri, zamanlanmis isler) her seyi gorur.
- `FactoryScopedDataSource` havuzdan alinan her baglantiyi ayarlar: fabrika kapsaminda `set role olive_app` ve
  `app.factory_id`; sistem kapsaminda `reset role`. Yeni satira fabrika varsayilan degerle yazilir; kod degismedi.
- Fabrikada tekil olmasi gereken kodlar fabrika icinde tekil: tank kodu, parti kodu, makine tipi anahtari ve makine
  kodu, ambalaj lot kodu, kalite dokumani ve geri cagirma kodu, mesai plani. Fatura numarasi sirketin butun
  fabrikalarinda tek (`next_invoice_sequence`, RLS'e takilmaz).
- Kural: kapsam islem (transaction) baslamadan secilmeli; acik islemde kapsam degistirmek baglantiyi degistirmez.

### Istegin fabrikasi

- `X-Factory-Id` basligi fabrikayi secer (`FactoryFilter`, guvenlik zincirinden sonra). Kullanici o fabrikaya
  giremiyorsa ya da fabrika pasifse 403 "Bu fabrikaya erişiminiz yok."; sayi degilse 400.
- Baslik yoksa: kullanicinin tek fabrikasi varsa o; birden fazlaysa fabrikasiz (sirket verisi gorunur, fabrikanin
  verisi bos, fabrikaya yazma reddedilir).
- `/api/auth/**` ve `/api/me/factories` basliga bakmaz (secili fabrika pasiflesse de liste alinir).
- `/api/integrations/**` sistem olarak calisir: stok toplamlari butun fabrikalardan; cekilen siparis baglantinin
  fabrikasina acilir (`integration_connections.order_factory_id`, bossa ilk aktif fabrika). Zamanlanmis senkron da
  sistem olarak calisir.
- Yeni kullanici, olusturuldugu istegin fabrikasina atanir.

### Uclar

| Uc | Yetki | Not |
|---|---|---|
| `GET /api/me/factories` | giris | girebildigi aktif fabrikalar (`id`, `name`, `code`), ada gore |
| `GET/POST /api/factories`, `GET/PUT /api/factories/{id}` | `factory.manage` | `name`, `code` (tekil), `is_active` |
| `GET/PUT /api/users/{id}/factories` | `factory.manage` | `{"factory_ids": [1, 2]}`; kume olarak degisir |

Izinler: `factory.all` (69, butun fabrikalara girer; admin rolu de), `factory.manage` (70).

### Demo veri

Merkez (1) butun akisi tasir; Ayvalik (2) yalniz bir tankla (`FILL-AYV-01`) baslar. Planlayici iki fabrikada,
gida muhendisi `factory.all` ile her yerde, digerleri Merkez'de. Demo akisi ve testler `X-Factory-Id: 1` gonderir;
`FactoryIsolationIT` ayrimi denetler.

### Flutter

- Giristen (ve acilista oturum yenilenince) sonra fabrika secimi: tek fabrikasi olan ya da saklanan fabrikaya hala
  girebilen ekrani gormeden Bugun'e gecer; birden fazlaysa listeden secer; fabrikasi yoksa uyari.
- Secilen fabrika oturumla birlikte saklanir, her istege `X-Factory-Id` eklenir (api_client).
- Bugun'un ust satirinda fabrika adi (birden fazla fabrikasi olana); Ayarlar > Fabrika: su anki fabrika,
  "Degistir", fabrika yonetimi sayfasi (`factory.manage`).
- Kullanici duzenlemede fabrikalarin secimi (`factory.manage`).

### Bilinen eksikler

- Yeni fabrikanin varsayilan mesai plani yok (mesai ayarlarindan girilir); ilk fabrikanin plani migration'da.
- Mesai kisi listesi ve kullanici listesi sirketin butun kullanicilarini gosterir (fabrikaya gore suzulmez).
- Entegrasyon baglanti formunda siparis fabrikasi secimi Flutter'da yok (API'de `order_factory_id`).
- Uygulama, istek "Bu fabrikaya erişiminiz yok" ile donerse kendiliginden secim ekranina donmez.
- Siparisin gonderen fabrikasini sonradan degistirme yok (siparis acildigi fabrikanin).
- Yerel gelistirmede veritabani kullanicisi `olive_app` rolunu acabilmeli (CREATEROLE ya da superuser); Docker'daki
  PostgreSQL'de (sunucu, testler) kullanici superuser.

## 2. adim: sirket ayrimi, sirket basina sema (siradaki is)

Karar (kullanici, 2026-12-02, son): ayni veritabaninda **sirket basina sema**. Once "simdilik tek sema +
`company_id`, surume yakin semaya gecis" konusuldu; kullanici dogrudan semayla devam etmeye karar verdi. Ileride
sirket basina veritabanina gecis `pg_dump -n company_x` ile.

### Yapi

```
oliveapp
├── platform            sirketler, giris kullanicilari, oturumlar, denetim kaydi, super admin
├── company_olivamore   bugunku butun tablolar (fabrikalar, roller, katalog, musteriler, partiler...)
├── company_kazdagi     ayni tablolar, baska veri
└── ...
```

- `platform`: `companies` (ad, kisa ad, sema adi, durum), `users` (ad, e-posta butun sistemde tekil, sifre,
  `company_id`, super admin isareti), `auth_sessions`, `refresh_tokens`, `audit_log`.
- Sirket semasi: bugunku migration'larin hepsi (roller, izin atamalari, fabrikalar ve `user_factories`, katalog,
  musteriler, tedarikciler ve araziler, entegrasyonlar, faturalar, fabrika tablolari). Fabrika ayrimi (RLS) sema
  icinde aynen kalir.
- Koda ait listeler (izin adlari, asama eklenti turleri) her semaya ayni migration'la gelir; sirket verisi degil.
- Yeni sirket: bos sema + migration'lar + ilk fabrika + ilk admin; hazir veri gelmez.
- Herkese acik QR baglantisinda sirketin kisa adi: `/p/<kisa-ad>/<token>`.

### Guvenlik katmanlari (tek veritabani, tek API)

1. **Sirketi istemci secemez:** sirket imzali token'da ve oturumda; her istekte oturum veritabanindan denetlenir
   (silinen kullanici, pasif sirket aninda duser). Fabrika basligi istemciden gelir, sunucu uyeligi denetler (403).
2. **Baglanti semaya yonlenir:** her baglanti havuzdan alinirken `search_path = company_x, platform` yeniden
   yazilir; onceki istegin sirketi sonrakine gecmez. `public`'te sirket tablosu yok.
3. **Sirket basina veritabani rolu (asil kilit):** `company_x_app` yalniz kendi semasina erisir; istek o role
   gecerek calisir. Kod hatasi ya da `company_b.customers` gibi semali sorgu veritabanindan "yetki yok" alir.
4. **Fabrika suzgeci (RLS)** sema icinde: sirketin icinde de baska fabrikanin satiri gorunmez.
5. **Platform korumasi:** sirket rolleri `platform.users`'ta yalniz kendi sirketinin satirlarini gorur (RLS);
   sifre ozeti ve oturum tablolari yalniz giris rolune acik.
6. **Kod ve testler:** butun sorgular parametreli (enjeksiyon yok); kodda `company_` gecen SQL testte kirilir;
   ayrim testleri: A'nin token'i B'nin verisini goremez, `company_a` rolu `company_b` tablosunu okuyamaz, havuzda
   sirket karismaz, baska sirketin giris karti reddedilir. Zamanlanmis isler sirket sirket, her biri kendi roluyle.
7. **Super admin:** sirkete "girince" o sirketin rolune gecer (ayni anda tek sirket); her islemi `audit_log`'a.
   Sirketler arasi ozet yalniz sayi donduren dar bir rolle.

### Super admin

`superadmin@olivetrack.app` (hicbir sirkete ait degil): sirket listesi ve ozeti, yeni sirket acma (sirket + ilk
fabrika + ilk admin), pasiflestirme (kullanicilari giris yapamaz, oturumlari kapanir, veri silinmez), sirkete
admin olarak girme (ustte serit, cikis). Pasif sirkete giris: "Sirketinizin hesabi su an kapali."

### Demo veri (sunucu 10 sirket, testler 2)

| Sirket | Kisa ad | Fabrikalar | Calisan |
|---|---|---|---|
| Olivamore | olivamore | Burhaniye | 8 |
| Kaz Dagi Zeytin Atolyesi | kazdagi | Edremit | 8 |
| Ege Sizma Yag Uretim | egesizma | Urla | 8 |
| Gemlik Yesil Dal | gemlikyesildal | Gemlik | 8 |
| Memecik Bahceleri | memecik | Germencik | 8 |
| Korfez Tas Degirmen | korfeztas | Altinoluk | 8 |
| Mordogan Zeytinevi | mordogan | Karaburun | 8 |
| Akhisar Domat Yaghanesi | akhisardomat | Akhisar | 8 |
| Milas Yayla Zeytin | milasyayla | Milas, Bodrum | 15 |
| Anadolu Zeytin Grubu | anadoluzeytin | Ayvalik, Akhisar | 15 |

- Butun demo e-postalari `.test` (`admin@olivamore.test`, `gm@anadoluzeytin.test`...), sifre `123`.
- Akis her sirkette 1 Ekim - kurulum gunu (Aralik'in kalani bos). Ayni iskelet ve asamalar; tank ve makine
  sayisi, urun ve recete adlari az farkli; musteriler, tedarikciler, araziler ve satislar farkli (ayni ad baska
  sirkette de olabilir).
- Iki fabrikali sirket: her fabrikanin kendi ekibi; genel mudur ve muhendis "butun fabrikalar", planlayici ikisinde.
- Yoklama ve haftalik planlar dolu (asagida).
- Testler: Olivamore ve kucuk bir ikinci sirket; tarih sabit.

### Yoklama cok fabrikada

- Giris karti yalniz kisinin fabrikalarinda gecer; baska fabrikanin kapisinda "bu fabrikada calismiyor" (ayni
  sirketse ad gorunur), baska sirketin karti "bu sirkete ait degil" (bilgi yok).
- Plan kisi ve fabrika basina, uc tur: **sabit saatli** (kisiye ozel saatler, ör. 08-17, 09-18), **esnek**
  (giris saati yok, haftalik hedef saat; gec kalma yok, hedefi asan fazla mesai), **ziyaret** (danisman; ayda N
  ziyaret beklenir; gec/eksik/devamsiz hesaplanmaz, ziyaretler ve sureleri raporda).
- Iki fabrikada calisan (muhendis) farkli gunler ve saatler (Pzt-Car Milas 08-17, Per-Cum Bodrum 09-18); rapor
  fabrika basina.
- Demo: Ekim-kurulum gunu kayitlari; gec kalma, fazla mesai, hasat cumartesileri, cikis unutma, devamsizlik.

### Arayuz

Tasarim tuvali: claude.ai/artifact/WXze5YqA2vxqq4WKeXe28n (giris marka adi "OliveTrack" onerisi, super admin
ekranlari, rol rol akislar, yonetim ekranlari, kenar durumlar, yoklama). Acik: tek fabrikali sirketlerde fabrika adi
("Merkez" mi yer adi mi), platform adi.

### Asamalar

1. **Yapildi (2026-12-02):** platform ve sirket semalari, sirket basina rol, baglantinin semaya ve role
   yonlenmesi, ayrim testleri (asagida "1. asamada yapilanlar").
2. **Yapildi (2026-12-02):** super admin API'si: sirket listesi/ozet, sirket acma, pasiflestirme, ek admin,
   sirkete girme, denetim kaydi; herkese acik kayit kalkti (asagida "2. asamada yapilanlar").
3. **Yapildi (2026-12-03):** yoklama: kartin fabrikada gecerliligi, plan turleri (sabit, esnek, ziyaret), fabrika
   basina plan (docs/ATTENDANCE.md "Cok fabrika ve calisma duzenleri").
4. **Yapildi (2026-12-03):** demo veri: 10 sirket, 12 fabrika, 1 Ekim - kurulum gunu akis, yoklama; testler iki
   sirketle (asagida "4. asamada yapilanlar").
5. **Yapildi (2026-12-03):** Flutter: giris markasi, super admin ekranlari ve serit, sirket adi, yoklama
   ekranlari (asagida "5. asamada yapilanlar").
6. **Yapildi (2026-12-03):** push (API main, Flutter feat/java-api), sunucu sifirlandi ve kuruldu, 10 sirket demo
   verisi (sunucuda 63 dk), APK 1.0.48.

Bilinen: kapanista Spring Modulith olay kaydi `event_publication`'i sistem baglantisiyla (yalniz `platform`) arar,
tablo sirket semasinda oldugu icin uyari yazar. Calisirken olaylar sirket kapsaminda yazilir, etkisi yok; olay
kaydinin bakimi sirket sirket yapilmali (sonra).

### 1. asamada yapilanlar

- Migration'lar ikiye ayrildi: `db/platform` (fonksiyon `current_company_id()`, `companies`, `users`,
  `auth_sessions`, `refresh_tokens`; sirket rolleri icin RLS) ve `db/migration` (her sirket semasinda; yer tutucular
  `${company_schema}`, `${company_role}`). Spring Boot'un Flyway'i kapali; `TenantMigrations` acilista platformu ve
  butun sirketleri gunceller, `provision(ad, kisa ad)` yeni sirketi acar (kayit, rol, sema, platform yetkileri).
- `TenantContext` (sirket, fabrika, butun fabrikalar, sahip) ve `TenantScopedDataSource`: baglanti her alinista
  `set role company_x_app`, `search_path = company_x, platform`, `app.company_id`, `app.factory_id`,
  `app.all_factories`. Kapsamsiz baglanti yalniz platform (`olive.tenancy.system-search-path`; testlerde demo
  sirketi de eklenir). Hibernate sema dogrulamasi kapali (tablolar sirketin semasinda).
- Fabrika politikalari `factory_visible(factory_id)`: secili fabrika ya da `app.all_factories = 'on'`
  (entegrasyon uclari, zamanlanmis senkron).
- Kimlik: kullanici platform'da (`company_id`, `is_super_admin`); token dogrulanirken roller kullanicinin sirketinin
  semasindan okunur; pasif sirketin oturumu duser, girisi 403 "Şirketinizin hesabı şu an kapalı".
- `FactoryFilter` once kullanicinin sirketini, sonra fabrikayi acar; zamanlanmis senkron sirket sirket doner;
  herkese acik QR sayfasi `/api/public/<kisa ad>/runs/<anahtar>`.
- Demo veri Olivamore sirketini acip kendi semasina yazar; test kopyasi butun semalari kapsar.
- `CompanyIsolationIT`: ikinci sirket acilir; API'den ve veritabani rolunden obur sirketin verisine ulasilamaz
  (`permission denied for schema`), platform'da yalniz kendi kullanicilari, pasif sirketle giris yok.

### 2. asamada yapilanlar

Karar (kullanici, 2026-12-02): uygulama herkese acik degil. **Kendi kendine kayit yok** (`/api/auth/register`
kalkti); sirketi ve ilk admini super admin acar, calisanlari sirketin admini (Kullanicilar ekrani).

- **Ilk super admin** bos veritabaninda sunucuda bir kez komutla acilir; sifre ekrandan sorulur (konsol yoksa
  standart girdinin ilk satiri), koda ve komut gecmisine yazilmaz. Ayni e-posta varsa ikinci hesap acilmaz.
  ```
  java -jar olive-api.jar --server.port=0 --create-super-admin --email=... --name="..."
  java -jar olive-api.jar --server.port=0 --reset-super-admin-password --email=...
  ```
  Sifirlama super adminin acik oturumlarini kapatir. Migration'a yazilmaz (sifre ozeti Git'te kalirdi). Demo veri
  `superadmin@olivetrack.app` / `123` acar.
- **Uclar** (`/api/platform/`, hicbir sirketin kapsaminda degil; `ROLE_super_admin`, sirket admini 403):

  | Uc | Is |
  |---|---|
  | `GET /api/platform/me` | herkes: super admin mi, sirkete girmis mi, sirket (ad, kisa ad) |
  | `GET /api/platform/companies` | sirketler: fabrika ve kullanici sayisi, son giris |
  | `GET /api/platform/companies/{id}` | ozet + fabrikalar + adminler |
  | `POST /api/platform/companies` | ad, kisa ad, ilk fabrikanin adi/kodu, ilk adminin adi/e-postasi/sifresi |
  | `PATCH /api/platform/companies/{id}` | ad, `is_active` (pasif: oturumlar kapanir, veri silinmez) |
  | `POST /api/platform/companies/{id}/admins` | ek admin |
  | `POST /api/platform/companies/{id}/enter`, `POST /api/platform/exit` | sirkete admin olarak gir / cik |
  | `GET /api/platform/audit-log?company_id=&limit=` | denetim kaydi, en yeni once |

  Sirket acma once butun alanlari denetler (kisa ad bicimi ve tekilligi, e-posta butun sistemde tekil, sifre bos
  olamaz), sonra semayi kurar, migration'in actigi ilk fabrikaya verilen adi ve kodu yazar, admini acar.
- **Sirkete girme:** oturumda `acting_company_id`. O oturumun istekleri sirketin semasinda ve rolunde, admin
  yetkisiyle (fabrika secimi normal); `/api/auth/me` rollerde `super_admin` ve `admin`. Cikinca ya da sirket
  pasiflesince oturum girmemis hale doner. Super adminin platform satirini sirketin rolu gormez; kendi kaydi sistem
  olarak okunur. Sirketin icindeyken actigi kayitlarda "olusturan" adi bos gorunur.
- **Denetim kaydi** (`platform.audit_log`, sirket rollerine kapali): `company.create`, `company.update`,
  `company.admin`, `company.enter`, `company.exit` ve sirketin icindeyken her degisiklik (`request`: yontem, yol,
  cevap kodu; okumalar yazilmaz).
- **E-posta tekilligi:** sirketin rolu baska sirketin kullanicilarini goremedigi icin denetim
  `platform.email_taken()` ile (yalniz evet/hayir); baska sirketteki e-posta 500 degil 422.
- `SuperAdminIT`: super admin sirkete ait degil, sirket admini platforma giremez, yeni sirket yalniz kendi fabrikasi
  ve admini ile baslar, dogrulama once, sirkete girip cikma ve denetim, pasif sirket (kullanicilari ve super admin
  disarida), ek admin.

Karar (kullanici, 2026-12-03): simdilik ilk giriste sifre degistirme zorunlu degil; demo hesaplarinin hepsi `123`.
Uygulamadan acilan hesaplarda da en kisa sifre uzunlugu kaldirildi (kullanici ekle/duzenle, sirket acma, ek admin);
yalniz sunucudaki super admin komutu en az 8 ister.

### 4. asamada yapilanlar

Karar (kullanici, 2026-12-03): tek fabrikali sirketin fabrikasi ilcenin adini tasir ("Merkez" degil).

- `DemoCompanies`: 10 sirketin tanimi (ad, kisa ad, fabrikalar ve fabrika geneli mesai baslangici, urun markasi,
  stok kodu oneki, tedarikci bolgesi, fazladan tank ve makine). Testler: Olivamore ve iki fabrikali Anadolu Zeytin
  Grubu (`TEST_COMPANIES`); sunucu 10 sirket (`--seed`, istenirse `--companies=a,b`).
- `master-data.sql` her sirkete ayni iskelet; kullanicilar ve Olivamore'un eski Ayvalik fabrikasi (tank 100) cikti.
  `DemoCatalog` sirketin adlarini yazar (musteriler, tedarikciler ve araziler sirketin bolgesinden; urun ve tarif
  adlarinda "Naturel Sizma" yerine sirketin markasi; pasif yedek tanklar; rotada olmayan yaprak ayirici makineleri).
  Olivamore'un adlari aynen kalir (senaryolar).
- `DemoStaff`: e-postalar `<is>@<kisa ad>.test`, sifre `123`. Tek fabrikada 8 kisi; iki fabrikada 15 (admin, genel
  mudur, muhendis, danisman, iki fabrikada planlayici; her fabrikanin operatorleri, uretim, depo, bekcisi:
  `uretim.milas@milasyayla.test`).
- `FactoryCloner`: ikinci fabrikanin hatlari, asamalari, makineleri, tanklari, depolari ve kalite dokumanlari ilk
  fabrikadan kopyalanir (id +1000). Akis (`DemoFactory`) her fabrikada ayri, o fabrikanin kapsaminda ve ekibiyle;
  ikinci fabrikanin parti kodlari fabrika koduyla (`AKH-261001-01`).
- `DemoAttendance`: fabrika geneli plan (sirketin saati), bekci Pzt-Cmt 07-16, muhendis esnek (haftalik 40 saat) ya
  da kisiye ozel 09-18; iki fabrikali sirkette muhendis Pzt-Car ilk, Per-Cum ikinci fabrikada, planlayici gunlere
  bolunmus, danisman her fabrikaya ayda 2 ziyaret, genel mudur esnek. Kayitlarda gec kalma, erken gelme, fazla
  mesai, okutarak mola, hasat cumartesileri, unutulan cikis, devamsizlik; son gun yalniz 15:30'a kadarki girisler.
- Testler: e-postalar `.test`; fabrika ayrimi ve iki fabrikali yoklama testleri Anadolu Zeytin Grubu ile; senaryolar
  yeni akisla (1 Ekim - 2026-11-06) yeniden kaydedildi. Test verisinin kurulumu ~9 dk (iki sirket, uc fabrika);
  sunucuda 10 sirket ~35-40 dk tahmini.

### 5. asamada yapilanlar (Flutter, `feat/java-api` 35b22f5)

Karar (kullanici, 2026-12-03): platform adi simdilik **Olive App** (giris ekrani ve telefondaki uygulama adi;
uygulama kimligi `com.olivamore.tracking` ayni, guncellemeler surer). Super admin e-postasi
`superadmin@olivetrack.app` simdilik ayni.

- Kayit cagrisi kalkti. Giristen sonra sirkete girmemis super admin fabrika secmez, **Sirketler** ekranina gider:
  sirketlerin fabrika ve kullanici sayisi, son giris; "Sirket ac" (sirket, kisa ad, ilk fabrika ve kodu, ilk
  admin); sirket ayrintisi (fabrikalar, adminler, "Admin ekle", "Pasiflestir / Etkinlestir" onayla, denetim
  kaydi); "Sirkete admin olarak gir".
- Girince roller yenilenir (`super_admin` + `admin`), fabrika secimine gecilir; her ekranin ustunde sari serit
  "Super admin · <sirket> icindesiniz" ve "Cik" (cikinca Sirketler'e doner).
- Menu basliginda ve Ayarlar'da sirketin adi (`/api/platform/me`).
- Yoklama plani kisiye: Sabit saatli / Esnek (haftalik hedef saat) / Ziyaret (ayda N); kisi raporunda esnek
  haftalar (hedef, fazla, eksik) ve ziyaret / beklenen; listede duzen.
- Kapi okuyucu sunucunun mesajini zaten gosteriyordu ("Ad bu fabrikada calismiyor", "Bu kart bu sirkete ait
  degil").

## Surumden once sart

Gercek bir sirket sisteme girmeden once yapilmadan surum cikmaz:
- **Alan adi ve HTTPS:** bugun sunucu IP ile, HTTPS'siz; sifre ve token'lar agda sifresiz gidiyor.
- Sirket ayriminin bu dokumandaki butun guvenlik katmanlari ve ayrim testleri.
- Yerel ve sunucu veritabaninda uygulamanin superuser olmayan rollerle calistigi dogrulanmis olmali (RLS superuser'a
  uygulanmaz).
- Yedekleme (sirket basina) ve geri yukleme denenmis olmali.
- Sifre kurallari geri gelmeli: en az 8 karakter (2026-12-03'te demo icin kaldirildi), istenirse ilk giriste sifre
  degistirme.

## Fikir: sirket geneli yonetici arayuzu (simdilik yapilmayacak)

Fabrika secim ekraninda fabrikalarin yaninda bir de "Genel" girisi; orada butun fabrikalar birlikte:
- Takvim: gun gun fabrika basina gelen parti sayisi ("bugun A'dan 12, B'den 7 parti").
- Karsilastirma: randiman, asitlik, IAS, uretim miktari, tank dolulugu, mesai; fabrika fabrika yan yana (bugunku
  Karsilastir sekmesinin fabrika boyutu).
- Ozet kartlari: fabrika basina aktif parti, acik siparis, iceride olan isci, entegrasyon hatalari.
- Bir fabrikaya tiklayinca o fabrikanin kendi uygulamasina gecilir.
Yetki: `factory.all` + ayri `company.overview`.
