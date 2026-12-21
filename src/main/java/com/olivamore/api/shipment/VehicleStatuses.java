package com.olivamore.api.shipment;

import com.olivamore.api.shared.tenant.CompanyWideReads;
import com.olivamore.api.shared.time.Timestamps;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Arac durum paneli (docs/FACTORY_NETWORK.md 12): her aktif arac su an ne yapiyor. Durum saklanmaz; aracin seferleri
 * ve acik binisinden cikar. Garajda oldugu olculmez: seferi ve soforu olmayan arac {@code idle} sayilir.
 */
@Service
class VehicleStatuses {

	/** Teslimden sonra sofor hala aractaysa en cok bu kadar sure donuste sayilir (inmeyi unutmus olabilir). */
	private static final int RETURN_HOURS = 12;

	/**
	 * @param here        secili fabrikanin panelinde: kendi araci, sirketin ortak ya da kiralik araci, ya da seferi bu
	 *                    fabrikaya degen baska arac
	 * @param state       {@code on_road}, {@code arrived} (vardi, teslim alinmadi), {@code returning}, {@code boarded}
	 *                    (sofor aracta, sefer yok), {@code idle}
	 * @param since       durumun basladigi an; {@code idle}'da son teslim ya da inis, hic yoksa bos
	 * @param tripId      suren sefer; uclari {@code fromName} ve {@code toName}
	 * @param load        yukun adlari; {@code shipment.view} yoksa bos
	 * @param recordedAt  son konumun ani ve hizi; {@code vehicle.track} yoksa bos
	 * @param lastToName  biten son seferin varisi @param nextToName hazirlanan ilk seferin varisi
	 * @param factoryId   aracin ev fabrikasi (sirket geneli haritasinda pini); ortak ya da kiralik aracta bos
	 * @param driverUserId soforun hesabi; seferdeki ya da aractaki, hesabi yoksa bos
	 * @param lat         son konum; {@code vehicle.track} yoksa ya da konum gelmediyse bos
	 */
	record Status(long vehicleId, String plate, String name, String typeName, String ownerType, String factoryName,
		boolean here, String state, LocalDateTime since, String driverName, Long tripId, String tripNumber,
		boolean isPickup, String fromName, String toName, String load, Integer speedKmh, LocalDateTime recordedAt,
		String lastToName, LocalDateTime lastDeliveredAt, String nextToName, LocalDateTime nextPlannedAt,
		Long factoryId, Long driverUserId, Double lat, Double lon) {
	}

	private final JdbcClient jdbc;
	private final CompanyWideReads companyWide;

	VehicleStatuses(JdbcClient jdbc, CompanyWideReads companyWide) {
		this.jdbc = jdbc;
		this.companyWide = companyWide;
	}

	/** Yoldakiler once, sonra plakaya gore; seferler baska fabrikanin olsa da gorunur. */
	@Transactional(readOnly = true)
	List<Status> all(boolean withLoad, boolean withPosition) {
		return all(ShipmentLimits.factory(), withLoad, withPosition);
	}

	/**
	 * {@code factory} bos ise sirket geneli (docs/COMPANY_OVERVIEW.md 3): her arac {@code here} sayilir.
	 */
	@Transactional(readOnly = true)
	List<Status> all(Long factory, boolean withLoad, boolean withPosition) {
		return companyWide.read(() -> jdbc.sql("""
			with trips as (
				select s.*, case when s.is_pickup then 'Zeytin toplama' else coalesce(ff.name, fp.name) end as from_name,
					coalesce(tf.name, tp.name) as to_name
				from shipments s
				left join factories ff on ff.id = s.from_factory_id
				left join partners fp on fp.id = s.from_partner_id
				left join factories tf on tf.id = s.to_factory_id
				left join partners tp on tp.id = s.to_partner_id
				where s.vehicle_id is not null
			), vehicle_states as (
				select v.id as vehicle_id, v.plate, v.name, vt.name as type_name, v.owner_type, f.name as factory_name,
					cast(:factory as bigint) is null
						or coalesce(v.factory_id = :factory, v.owner_type in ('company', 'rented'))
						or coalesce(:factory in (t.from_factory_id, t.to_factory_id), false) as here,
					case
						when t.arrived_at is not null then 'arrived'
						when t.id is not null then 'on_road'
						when b.id is null then 'idle'
						when last.delivered_at >= greatest(b.boarded_at, cast(:return_after as timestamp))
							and (last.to_partner_id is not null or last.to_factory_id <> v.factory_id) then 'returning'
						else 'boarded'
					end as state,
					t.id as trip_id, t.number as trip_number, coalesce(t.is_pickup, false) as is_pickup, t.from_name,
					t.to_name, t.departed_at, t.arrived_at, b.boarded_at, left_by.left_at,
					coalesce(t.driver_name, u.name) as driver_name, v.factory_id,
					case when t.id is not null then t.driver_user_id else b.user_id end as driver_user_id,
					last.to_name as last_to_name, last.delivered_at as last_delivered_at,
					next.to_name as next_to_name, next.planned_at as next_planned_at
				from vehicles v
				join vehicle_types vt on vt.id = v.vehicle_type_id
				left join factories f on f.id = v.factory_id
				left join vehicle_boardings b on b.vehicle_id = v.id and b.left_at is null
				left join users u on u.id = b.user_id
				left join lateral (select max(h.left_at) as left_at from vehicle_boardings h where h.vehicle_id = v.id)
					left_by on true
				left join lateral (select * from trips where trips.vehicle_id = v.id and status = 'in_transit'
					order by departed_at desc, id desc limit 1) t on true
				left join lateral (select * from trips where trips.vehicle_id = v.id and status = 'delivered'
					order by delivered_at desc, id desc limit 1) last on true
				left join lateral (select * from trips where trips.vehicle_id = v.id and status = 'preparing'
					order by planned_at nulls last, id limit 1) next on true
				where v.is_active
			)
			select d.vehicle_id, d.plate, d.name, d.type_name, d.owner_type, d.factory_name, d.here, d.state,
				case d.state when 'arrived' then d.arrived_at when 'on_road' then d.departed_at
					when 'returning' then d.last_delivered_at when 'boarded' then d.boarded_at
					else greatest(d.last_delivered_at, d.left_at) end as since,
				d.driver_name, d.trip_id, d.trip_number, d.is_pickup, d.from_name, d.to_name,
				case when :with_load then (select string_agg(distinct l.description, ', ') from shipment_lines l
					where l.shipment_id = d.trip_id) end as load,
				cast(round(p.speed_mps * 3.6) as integer) as speed_kmh, p.recorded_at,
				d.last_to_name, d.last_delivered_at, d.next_to_name, d.next_planned_at, d.factory_id, d.driver_user_id,
				p.lat::float8 as lat, p.lon::float8 as lon
			from vehicle_states d
			left join lateral (select l.speed_mps, l.recorded_at, l.lat, l.lon from vehicle_positions l
				where :with_position and l.shipment_id = d.trip_id order by l.recorded_at desc limit 1) p on true
			order by array_position(array['on_road', 'arrived', 'returning', 'boarded', 'idle'], d.state), d.plate
			""").param("factory", factory).param("return_after", Timestamps.now().minusHours(RETURN_HOURS))
			.param("with_load", withLoad).param("with_position", withPosition).query(Status.class).list());
	}

}
