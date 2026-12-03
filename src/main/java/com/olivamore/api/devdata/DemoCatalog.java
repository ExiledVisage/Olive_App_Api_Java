package com.olivamore.api.devdata;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Random;

/**
 * Demo sirketinin tanim verisindeki kendi adlari (docs/MULTI_TENANCY.md): musteriler, tedarikciler ve araziler
 * sirketin bolgesinden, urun ve tarif adlari sirketin markasiyla, fazladan tank ve makine. Tanimlarin id'leri ve
 * akisin kullandigi kodlar degismez. Testlerin sirketi ({@code original}) aynen kalir.
 */
final class DemoCatalog {

	private static final List<String> FIRST = List.of("Ahmet", "Mehmet", "Mustafa", "Ali", "Hüseyin", "Hasan",
		"İbrahim", "Osman", "Halil", "Recep", "Ramazan", "Nuri", "Selim", "Kadir", "İsmail", "Ayşe", "Fatma",
		"Zeynep", "Hatice", "Emine", "Şerife", "Sevgi", "Nermin", "Gülsüm", "Meryem");
	private static final List<String> LAST = List.of("Yılmaz", "Kaya", "Demir", "Şahin", "Çelik", "Yıldız",
		"Öztürk", "Aydın", "Özdemir", "Arslan", "Doğan", "Kılıç", "Aslan", "Çetin", "Kara", "Koç", "Kurt", "Polat",
		"Erdoğan", "Güneş", "Karaca", "Tekin", "Bulut", "Ateş", "Ekinci", "Altun", "Sarı", "Eren", "Uysal", "Başaran");
	private static final List<String> FARMS = List.of("Çiftliği", "Zeytincilik", "Tarım", "Bahçeleri");
	private static final List<String> BUSINESSES = List.of("Gıda A.Ş.", "Market", "Otelcilik", "Restoran",
		"Şarküteri", "Toptan Gıda", "Gurme", "Catering", "Organik", "Butik Otel", "Kurumsal Hediye", "Lokantası");

	private final JdbcTemplate jdbc;
	private final DemoCompanies.Profile profile;
	private final Random random;

	DemoCatalog(JdbcTemplate jdbc, DemoCompanies.Profile profile) {
		this.jdbc = jdbc;
		this.profile = profile;
		this.random = new Random(profile.slug().hashCode() * 31L);
	}

	/** Tanim verisi yuklendikten sonra, sirketin semasinda (ilk fabrika). */
	void apply() {
		if (profile.original()) {
			return;
		}
		products();
		customers();
		suppliers();
		extraTanks();
		extraMachines();
	}

	private void products() {
		jdbc.update("update finished_product_recipes set name = replace(name, 'Naturel Sızma', ?)",
			profile.productLine());
		jdbc.update("""
			update finished_products set name = replace(name, 'Naturel Sızma', ?), sku = replace(sku, 'OLV-', ?)
			""", profile.productLine(), profile.skuPrefix() + "-");
	}

	private void customers() {
		for (Long id : jdbc.queryForList("select id from customers order by id", Long.class)) {
			String last = pick(LAST);
			String person = pick(FIRST) + " " + last;
			String company = random.nextInt(5) == 0 ? null : last + " " + pick(BUSINESSES);
			jdbc.update("update customers set name = ?, company_name = ?, phone = ?, email = null, notes = null "
				+ "where id = ?", person, company, phone(), id);
		}
	}

	private void suppliers() {
		for (Long id : jdbc.queryForList("select id from suppliers order by id", Long.class)) {
			String last = pick(LAST);
			boolean farm = random.nextBoolean();
			String first = pick(FIRST);
			jdbc.update("update suppliers set name = ?, phone = ?, address = ?, note = ? where id = ?",
				farm ? last + " " + pick(FARMS) : first + " " + last, phone(), pick(profile.region()),
				farm ? "Yetkili: " + first + " " + last : null, id);
		}
		for (Long id : jdbc.queryForList("select id from supplier_fields order by id", Long.class)) {
			jdbc.update("update supplier_fields set location = ? where id = ?", pick(profile.region()), id);
		}
	}

	/** Akisin kullanmadigi bos yedek tanklar (pasif). */
	private void extraTanks() {
		for (int i = 1; i <= profile.extraTanks(); i++) {
			jdbc.update("""
				insert into storage_units (factory_id, name, code, capacity, capacity_unit, is_blend_tank,
					allow_multiple_production_product_types, allow_multiple_production_products, description,
					is_active, kind)
				values (1, ?, ?, 5000, 'LITRE', false, false, false, 'Yedek stok tankı', false, 'final')
				""", "Stok Tankı " + i, "STOK-%02d".formatted(i));
		}
	}

	/** Sikim rotasinda olmayan on temizlik makineleri (yaprak ayirici). */
	private void extraMachines() {
		if (profile.extraMachines() == 0) {
			return;
		}
		long type = jdbc.queryForObject("""
			insert into machine_types (factory_id, key, name, description, sort_order)
			values (1, 'yaprak', 'Yaprak Ayırıcı', 'Zeytini yaprak ve daldan ayırır, yıkar.', 0) returning id
			""", Long.class);
		for (int i = 1; i <= profile.extraMachines(); i++) {
			long machine = jdbc.queryForObject("""
				insert into machines (factory_id, machine_type_id, code, name, capacity_kg_per_hour)
				values (1, ?, ?, ?, 3000)
				returning id
				""", Long.class, type, "YPR-%02d".formatted(i), "Yaprak Ayırıcı " + i);
			jdbc.update("insert into machine_parts (factory_id, machine_id, code, name, sort_order) "
				+ "values (1, ?, '1', ?, 1)", machine, "Yaprak Ayırıcı " + i);
		}
	}

	private String phone() {
		return "05%d%d %03d %02d %02d".formatted(3 + random.nextInt(3), random.nextInt(10), random.nextInt(1000),
			random.nextInt(100), random.nextInt(100));
	}

	private <T> T pick(List<T> list) {
		return list.get(random.nextInt(list.size()));
	}

}
