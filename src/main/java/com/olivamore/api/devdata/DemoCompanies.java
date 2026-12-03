package com.olivamore.api.devdata;

import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

/**
 * Demo sirketleri (docs/MULTI_TENANCY.md "Demo veri"): ayni iskelet ve asamalar, kucuk farklar (tank ve makine
 * sayisi, urun adlari), farkli musteriler, tedarikciler ve araziler. Tek fabrikali sirketin fabrikasi ilcesinin
 * adini tasir; iki fabrikali sirketin her fabrikasinin kendi ekibi vardir.
 */
final class DemoCompanies {

	/**
	 * @param key    e-posta eki (iki fabrikali sirkette {@code uretim.milas@...})
	 * @param starts fabrika geneli plan: Pazartesi-Cuma baslangic (9 saat, 60 dk mola); bos ise migration'in plani
	 */
	record Site(String name, String code, String key, LocalTime starts) {
	}

	/**
	 * @param productLine  urun ve tarif adlarinda "Naturel Sızma" yerine
	 * @param skuPrefix    stok kodu oneki ({@code OLV-0001})
	 * @param region       tedarikci ve arazi koyleri ("Koy, Ilce")
	 * @param original     tanim verisindeki adlar aynen kalir (testlerin sirketi)
	 */
	record Profile(String slug, String name, List<Site> factories, String productLine, String skuPrefix,
		List<String> region, int extraTanks, int extraMachines, boolean original) {

		String domain() {
			return slug + ".test";
		}

		boolean multiFactory() {
			return factories.size() > 1;
		}

	}

	static final Profile OLIVAMORE = new Profile("olivamore", "Olivamore",
		List.of(new Site("Burhaniye", "BRH", "burhaniye", null)), "Naturel Sızma", "OLV",
		List.of("Ören, Burhaniye", "Taylıeli, Burhaniye", "Pelitköy, Burhaniye", "Güre, Edremit"), 0, 0, true);

	static final Profile ANADOLU = new Profile("anadoluzeytin", "Anadolu Zeytin Grubu",
		List.of(new Site("Ayvalık", "AYV", "ayvalik", LocalTime.of(8, 0)),
			new Site("Akhisar", "AKH", "akhisar", LocalTime.of(8, 30))),
		"Anadolu Sızma", "AZG",
		List.of("Küçükköy, Ayvalık", "Sarımsaklı, Ayvalık", "Kemalpaşa, Ayvalık", "Zeytinliova, Akhisar",
			"Sindel, Akhisar", "Hacırahmanlı, Akhisar", "Medar, Akhisar"), 2, 1, false);

	/** Sunucunun demo sirketleri, tablodaki sirayla. */
	static final List<Profile> ALL = List.of(
		OLIVAMORE,
		new Profile("kazdagi", "Kaz Dağı Zeytin Atölyesi",
			List.of(new Site("Edremit", "EDR", "edremit", LocalTime.of(8, 0))), "Erken Hasat", "KZD",
			List.of("Zeytinli, Edremit", "Akçay, Edremit", "Kadıköy, Edremit", "Altınoluk, Edremit",
				"Güre, Edremit"), 2, 1, false),
		new Profile("egesizma", "Ege Sızma Yağ Üretim",
			List.of(new Site("Urla", "URL", "urla", LocalTime.of(8, 30))), "Soğuk Sıkım", "EGS",
			List.of("Bademler, Urla", "Zeytineli, Urla", "Kuşçular, Urla", "Ovacık, Çeşme", "Germiyan, Çeşme"),
			1, 0, false),
		new Profile("gemlikyesildal", "Gemlik Yeşil Dal",
			List.of(new Site("Gemlik", "GEM", "gemlik", LocalTime.of(8, 0))), "Yeşil Dal Sızma", "GYD",
			List.of("Umurbey, Gemlik", "Cihatlı, Gemlik", "Kurşunlu, Gemlik", "Yeniköy, Orhangazi",
				"Gedelek, Orhangazi"), 0, 1, false),
		new Profile("memecik", "Memecik Bahçeleri",
			List.of(new Site("Germencik", "GRM", "germencik", LocalTime.of(7, 30))), "Bahçe Sızma", "MMC",
			List.of("Ortaklar, Germencik", "Camikebir, Germencik", "Hıdırbeyli, Germencik", "Kuyucak, Aydın",
				"Dalama, Aydın"), 3, 0, false),
		new Profile("korfeztas", "Körfez Taş Değirmen",
			List.of(new Site("Altınoluk", "ALT", "altinoluk", LocalTime.of(8, 0))), "Taş Değirmen", "KRF",
			List.of("Altınoluk, Edremit", "Avcılar, Edremit", "Narlı, Edremit", "Tahtakuşlar, Edremit",
				"Küçükkuyu, Ayvacık"), 1, 2, false),
		new Profile("mordogan", "Mordoğan Zeytinevi",
			List.of(new Site("Karaburun", "KRB", "karaburun", LocalTime.of(8, 30))), "Zeytinevi Sızma", "MRD",
			List.of("Mordoğan, Karaburun", "Ardıç, Karaburun", "Eğlenhoca, Karaburun", "Küçükbahçe, Karaburun",
				"Ildır, Çeşme"), 2, 0, false),
		new Profile("akhisardomat", "Akhisar Domat Yağhanesi",
			List.of(new Site("Akhisar", "AKH", "akhisar", LocalTime.of(8, 0))), "Domat Sızma", "AKD",
			List.of("Zeytinliova, Akhisar", "Sindel, Akhisar", "Hacırahmanlı, Akhisar", "Medar, Akhisar",
				"Süleymanlı, Akhisar"), 0, 1, false),
		new Profile("milasyayla", "Milas Yayla Zeytin",
			List.of(new Site("Milas", "MLS", "milas", LocalTime.of(8, 0)),
				new Site("Bodrum", "BDR", "bodrum", LocalTime.of(9, 0))),
			"Yayla Sızma", "MYZ",
			List.of("Ören, Milas", "Kayırlı, Milas", "Bafa, Milas", "Mumcular, Bodrum", "Gürece, Bodrum",
				"Etrim, Bodrum"), 1, 1, false),
		ANADOLU);

	/** Testlerin sirketleri: tek fabrikali Olivamore ve iki fabrikali Anadolu Zeytin Grubu. */
	static final List<Profile> TESTS = List.of(OLIVAMORE, ANADOLU);

	private DemoCompanies() {
	}

	static Optional<Profile> find(String slug) {
		return ALL.stream().filter(p -> p.slug().equals(slug)).findFirst();
	}

}
