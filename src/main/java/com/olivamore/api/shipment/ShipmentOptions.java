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

	/**
	 * Form soforu secince dolanlar; telefon hesapta tutulmaz, son seferinden gelir. @param userId hesabi yoksa bos
	 * @param vehicleId bindigi, yoksa son surdugu aktif arac @param vehiclePlate kayitli arac degilse son plakasi
	 */
	record DriverOption(Long userId, String name, String phone, Long vehicleId, String vehiclePlate,
		String carrierName) {
	}

	record ProductTypeOption(long id, String name, String unit) {
	}

	record Options(List<Named> factories, List<PartnerOption> partners, List<VehicleOption> vehicles,
		List<DriverOption> drivers, List<ProductTypeOption> productTypes, List<Named> finishedProducts, List<Named> packagingItems) {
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
		return new Options(factories, partners, vehicles, drivers(), types, finished, packaging);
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

	/**
	 * Sefer yurutebilen hesaplar (admin rolu butun izinlere sahip oldugu icin tek basina sayilmaz), sefer yapmis
	 * hesaplar ve secili fabrikanin kayitlarinda adi yazilmis hesapsiz soforler.
	 */
	@Transactional(readOnly = true)
	List<DriverOption> drivers() {
		return jdbc.sql("""
			with people as (
				select u.id as user_id, u.name from users u
				where exists (select 1 from user_roles ur join roles r on r.id = ur.role_id and r.name <> 'admin'
						join role_permissions rp on rp.role_id = r.id
						join permissions p on p.id = rp.permission_id and p.name = 'shipment.drive'
						where ur.user_id = u.id)
					or exists (select 1 from shipments s where s.driver_user_id = u.id)
				union all
				select null, g.name from (
					select distinct on (lower(s.driver_name)) s.driver_name as name from shipments s
					where s.driver_user_id is null and s.driver_name is not null
					order by lower(s.driver_name), s.id desc) g
			), trips as (
				select p.user_id, p.name, s.id, s.driver_phone, s.vehicle_id, s.vehicle_plate, s.carrier_name
				from people p join shipments s on s.driver_user_id = p.user_id
					or (p.user_id is null and s.driver_user_id is null and lower(s.driver_name) = lower(p.name))
			)
			select p.user_id, p.name,
				(select t.driver_phone from trips t where t.user_id is not distinct from p.user_id and t.name = p.name
					and t.driver_phone is not null order by t.id desc limit 1) as phone,
				coalesce(b.vehicle_id, v.id) as vehicle_id,
				case when b.vehicle_id is null and v.id is null then l.vehicle_plate end as vehicle_plate,
				l.carrier_name
			from people p
			left join vehicle_boardings b on b.user_id = p.user_id and b.left_at is null
			left join lateral (select t.vehicle_id, t.vehicle_plate, t.carrier_name from trips t
				where t.user_id is not distinct from p.user_id and t.name = p.name order by t.id desc limit 1) l on true
			left join vehicles v on v.id = l.vehicle_id and v.is_active
			order by p.user_id is null, p.name, p.user_id
			""").query(DriverOption.class).list();
	}

}
