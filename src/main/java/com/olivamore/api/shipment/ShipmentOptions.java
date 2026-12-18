package com.olivamore.api.shipment;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Sevkiyat formunun secenekleri: sirketin obur fabrikalari (kullanicinin girebildikleri degil, hepsi), aktif firmalar
 * ve tesisleri, aktif araclar, urun tipleri, urunler ve ambalaj kalemleri (firmadan gelen yuk). Yalniz adlar doner; firma ve arac ekranlarinin izni gerekmez.
 */
@Component
class ShipmentOptions {

	record Named(long id, String name) {
	}

	record PartnerOption(long id, String name, List<Named> sites) {
	}

	/** @param driverName su an aractaki sofor */
	record VehicleOption(long id, String plate, String typeName, String driverName) {
	}

	record ProductTypeOption(long id, String name, String unit) {
	}

	record Options(List<Named> factories, List<PartnerOption> partners, List<VehicleOption> vehicles,
		List<ProductTypeOption> productTypes, List<Named> finishedProducts, List<Named> packagingItems) {
	}

	private record Site(long id, long partnerId, String name) {
	}

	private final JdbcClient jdbc;

	ShipmentOptions(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	Options get() {
		List<Named> factories = jdbc.sql(
			"select id, name from factories where is_active and id <> :here order by name, id")
			.param("here", ShipmentLimits.factory()).query(Named.class).list();
		Map<Long, List<Named>> sites = jdbc.sql(
			"select id, partner_id, name from partner_sites where is_active order by name, id").query(Site.class)
			.list().stream().collect(Collectors.groupingBy(Site::partnerId,
				Collectors.mapping(site -> new Named(site.id(), site.name()), Collectors.toList())));
		List<PartnerOption> partners = jdbc.sql("select id, name from partners where is_active order by name, id")
			.query(Named.class).list().stream()
			.map(partner -> new PartnerOption(partner.id(), partner.name(),
				sites.getOrDefault(partner.id(), List.of()))).toList();
		List<VehicleOption> vehicles = vehicles();
		List<ProductTypeOption> types = jdbc.sql(
			"select id, name, unit from production_product_types order by production_product_id, name, id")
			.query(ProductTypeOption.class).list();
		List<Named> finished = jdbc.sql("select id, name from finished_products where is_active order by name, id")
			.query(Named.class).list();
		List<Named> packaging = jdbc.sql("select id, name from packaging_items where is_active order by name, id")
			.query(Named.class).list();
		return new Options(factories, partners, vehicles, types, finished, packaging);
	}

	@Transactional(readOnly = true)
	List<VehicleOption> vehicles() {
		return jdbc.sql("""
			select v.id, v.plate, t.name as type_name, u.name as driver_name
			from vehicles v
			join vehicle_types t on t.id = v.vehicle_type_id
			left join vehicle_boardings b on b.vehicle_id = v.id and b.left_at is null
			left join users u on u.id = b.user_id
			where v.is_active order by v.plate, v.id
			""").query(VehicleOption.class).list();
	}

}
