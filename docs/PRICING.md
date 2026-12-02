# Fiyat yonetimi

Durum (2026-12-01): plan, kod yok. Kullanicinin istegi; once docs/MULTI_TENANCY.md 1. adimi yapilacak.

## Amac

- Satis fiyati ve KDV orani uygulamadan girilir ve degistirilir; her degisiklik gecmise yazilir.
- Pazar yerlerindeki (Trendyol, Hepsiburada, WooCommerce) fiyat okunur ama **uygulamadaki fiyati kendiliginden
  degistirmez**. Ornek: Trendyol'da biri butun fiyatlari 10 TL yapti; uygulama bunu yalniz gosterir.
- Fark varsa sorumlu kisi urunde iki fiyati yan yana gorur ve "Esitle" ile yonu kendisi secer:
  - **Uygulama -> pazar yeri:** bizim fiyat pazar yerine gonderilir.
  - **Pazar yeri -> uygulama:** pazar yerindeki fiyat bizim fiyat olur (gecmise kaynagiyla yazilir).
- Fiyat sayfalari: urunlerin fiyat listesi ve her urunun zaman icindeki fiyat degisimi (grafik + tablo).

## Veri

- `finished_products.sale_price` (KDV dahil) ve `vat_rate` kalir; yalniz fiyat ucuyla degisir.
  - KDV orani duzenlenebilir: 0, 1, 10, 20 (yasal oranlar; serbest sayi istenirse kisit kaldirilir).
  - Siparis kalemi ve fatura oranlarini yazildigi anda saklar; sonraki degisiklik eskilerini etkilemez (bugunku gibi).
- Yeni `finished_product_price_history`: urun, `sale_price`, `vat_rate`, kaynak (`manual`, `platform`),
  kaynak baglanti (`connection_id`, platformdan alindiysa), not, degistiren kullanici, tarih. Ilk fiyat da satir olur.
- `integration_product_links`'e platform fiyati: `external_price` (satis), `external_list_price` (ustu cizili),
  `external_price_seen_at`; gonderim icin `pushed_price`, `price_pushed_at`, `price_push_error`.
- Platform fiyati degisince bu da kaydedilir (`integration_price_observations`: link, eski, yeni, gorulme zamani):
  "Trendyol fiyati 245 -> 10 TL (dun 14:02)" gibi beklenmedik degisiklik gorunur.

## Akis

- Katalog yenilenince (bugunku urun eslestirme isi) platform fiyatlari da okunur ve saklanir. Uygulama fiyatina
  dokunulmaz.
- Fark: eslesmis urunde uygulama fiyati ile platform satis fiyati farkliysa "fiyat farkli" isareti (urun listesinde,
  fiyat sayfasinda, entegrasyon sayfasinda).
- Esitle (urun basina, platform basina; sonra istenirse toplu):
  - Uygulama -> platform: Trendyol `price-and-inventory` (`salePrice`, `listPrice`), Hepsiburada ilan fiyati,
    WooCommerce `regular_price`. Stok gonderimindeki gibi hata kayda yazilir, yeniden denenir.
  - Platform -> uygulama: `sale_price` guncellenir, gecmise `platform` kaynakli satir.
- Pazar yeri siparisi bugunku gibi platformun o anki satis fiyatiyla gelir (musterinin odedigi); bu kural degismez.

## Yetki

- `price.manage`: fiyat ve KDV degistirme, esitleme. Sorumlu kisiye verilir; admin'de varsayilan.
- `price.view`: fiyat sayfasi ve gecmis (urunu gorebilen herkes mi, ayri yetki mi: ayri yetki varsayildi).

## Ekranlar (Flutter)

- **Fiyatlar** sayfasi: urun, uygulama fiyati, KDV, her platformun fiyati, fark isareti; sadece farklilar filtresi.
- **Urun fiyat detayi:** su anki fiyat ve KDV (duzenle), platform fiyatlari ve "Esitle" (yon secimi, onay penceresi
  "Trendyol'daki 10 TL uygulama fiyati olsun mu?"), fiyat gecmisi grafigi ve tablosu (kim, ne zaman, kaynak).
- Bitmis urun detayindan fiyat detayina gecis.

## Cok fabrika ile iliski

Fiyat ve KDV sirketin (urun katalogu sirket duzeyinde, entegrasyonlar sirketin); fabrikaya gore degismez.
