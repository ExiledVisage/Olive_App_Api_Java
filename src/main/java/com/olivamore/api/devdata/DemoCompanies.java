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
	 * @param latitude ilce merkezi (sirket geneli haritasi)
	 */
	record Site(String name, String code, String key, LocalTime starts, double latitude, double longitude) {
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
		List.of(new Site("Burhaniye", "BRH", "burhaniye", null, 39.5006, 26.9719)), "Naturel Sızma", "OLV",
		List.of("Ören, Burhaniye", "Taylıeli, Burhaniye", "Pelitköy, Burhaniye", "Güre, Edremit"), 0, 0, true);

	static final Profile ANADOLU = new Profile("anadoluzeytin", "Anadolu Zeytin Grubu",
		List.of(new Site("Ayvalık", "AYV", "ayvalik", LocalTime.of(8, 0), 39.3195, 26.6955),
			new Site("Akhisar", "AKH", "akhisar", LocalTime.of(8, 30), 38.9184, 27.8394)),
		"Anadolu Sızma", "AZG",
		List.of("Küçükköy, Ayvalık", "Sarımsaklı, Ayvalık", "Kemalpaşa, Ayvalık", "Zeytinliova, Akhisar",
			"Sindel, Akhisar", "Hacırahmanlı, Akhisar", "Medar, Akhisar"), 2, 1, false);

	/** Sunucunun demo sirketleri, tablodaki sirayla. */
	static final List<Profile> ALL = List.of(
		OLIVAMORE,
		new Profile("kazdagi", "Kaz Dağı Zeytin Atölyesi",
			List.of(new Site("Edremit", "EDR", "edremit", LocalTime.of(8, 0), 39.5966, 27.0247)), "Erken Hasat", "KZD",
			List.of("Zeytinli, Edremit", "Akçay, Edremit", "Kadıköy, Edremit", "Altınoluk, Edremit",
				"Güre, Edremit"), 2, 1, false),
		new Profile("egesizma", "Ege Sızma Yağ Üretim",
			List.of(new Site("Urla", "URL", "urla", LocalTime.of(8, 30), 38.3228, 26.7647)), "Soğuk Sıkım", "EGS",
			List.of("Bademler, Urla", "Zeytineli, Urla", "Kuşçular, Urla", "Ovacık, Çeşme", "Germiyan, Çeşme"),
			1, 0, false),
		new Profile("gemlikyesildal", "Gemlik Yeşil Dal",
			List.of(new Site("Gemlik", "GEM", "gemlik", LocalTime.of(8, 0), 40.4318, 29.1543)), "Yeşil Dal Sızma", "GYD",
			List.of("Umurbey, Gemlik", "Cihatlı, Gemlik", "Kurşunlu, Gemlik", "Yeniköy, Orhangazi",
				"Gedelek, Orhangazi"), 0, 1, false),
		new Profile("memecik", "Memecik Bahçeleri",
			List.of(new Site("Germencik", "GRM", "germencik", LocalTime.of(7, 30), 37.8706, 27.6047)), "Bahçe Sızma", "MMC",
			List.of("Ortaklar, Germencik", "Camikebir, Germencik", "Hıdırbeyli, Germencik", "Kuyucak, Aydın",
				"Dalama, Aydın"), 3, 0, false),
		new Profile("korfeztas", "Körfez Taş Değirmen",
			List.of(new Site("Altınoluk", "ALT", "altinoluk", LocalTime.of(8, 0), 39.5667, 26.736)), "Taş Değirmen", "KRF",
			List.of("Altınoluk, Edremit", "Avcılar, Edremit", "Narlı, Edremit", "Tahtakuşlar, Edremit",
				"Küçükkuyu, Ayvacık"), 1, 2, false),
		new Profile("mordogan", "Mordoğan Zeytinevi",
			List.of(new Site("Karaburun", "KRB", "karaburun", LocalTime.of(8, 30), 38.638, 26.513)), "Zeytinevi Sızma", "MRD",
			List.of("Mordoğan, Karaburun", "Ardıç, Karaburun", "Eğlenhoca, Karaburun", "Küçükbahçe, Karaburun",
				"Ildır, Çeşme"), 2, 0, false),
		new Profile("akhisardomat", "Akhisar Domat Yağhanesi",
			List.of(new Site("Akhisar", "AKH", "akhisar", LocalTime.of(8, 0), 38.9184, 27.8394)), "Domat Sızma", "AKD",
			List.of("Zeytinliova, Akhisar", "Sindel, Akhisar", "Hacırahmanlı, Akhisar", "Medar, Akhisar",
				"Süleymanlı, Akhisar"), 0, 1, false),
		new Profile("milasyayla", "Milas Yayla Zeytin",
			List.of(new Site("Milas", "MLS", "milas", LocalTime.of(8, 0), 37.3164, 27.7839),
				new Site("Bodrum", "BDR", "bodrum", LocalTime.of(9, 0), 37.0344, 27.4305)),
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
