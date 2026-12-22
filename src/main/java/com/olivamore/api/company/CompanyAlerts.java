package com.olivamore.api.company;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.olivamore.api.attendance.AbsentPeople;
import com.olivamore.api.shared.tenant.CompanyWideReads;
import com.olivamore.api.shared.time.Timestamps;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sirket geneli Uyarilar (docs/COMPANY_OVERVIEW.md 7): dolmak uzere tank, entegrasyon hatasi, bekleyen izin ve
 * analiz onayi, belgesi biten arac, geciken sevkiyat, gelmeyen calisan. Her tur kendi gorme izniyle; metin
 * uygulamada kurulur, burada yalniz veri var.
 */
@Service
class CompanyAlerts {

	/** Tank bu dolulukta (yuzde) uyari verir. */
	static final int TANK_FULL_PCT = 90;

	/** Arac belgesi bu kadar gun icinde bitiyorsa (ya da bittiyse) uyari. */
	static final int DOCUMENT_DAYS = 30;

	/** Hazirlanan sevkiyat planli cikistan bu kadar sonra hala cikmadiysa gecikmis. */
	static final Duration SHIPMENT_LATE = Duration.ofHours(2);

	/** Plani baslayan calisan bu kadar sonra hala gelmediyse uyari. */
	static final Duration ABSENT_AFTER = Duration.ofHours(1);

	/** Gruplar, siralama icin. */
	static final List<String> GROUPS = List.of("urgent", "approval", "upcoming");

	record Sections(boolean tanks, boolean integrations, boolean leave, boolean analysis, boolean vehicles,
		boolean shipments, boolean attendance) {
	}

	/**
	 * @param kind     tank_full, integration_error, leave_pending, analysis_pending, vehicle_document, shipment_late,
	 *                 absent
	 * @param refId    gidilecek kayit: tank, baglanti, izin, asama (batch_process), arac, sevkiyat; gelmeyende yok
	 * @param subject  tank adi, baglanti adi, kisi, parti kodu, plaka, sevkiyat numarasi
	 * @param detail   entegrasyonda hata, izinde tur, analizde asama, aracta belge (inspection, insurance, rental),
	 *                 sevkiyatta varis yeri
	 * @param names    gelmeyenler
	 * @param at       hata/talep/gonderim zamani, sevkiyatin planli cikisi, gelmeyenin plan basi
	 * @param date     iznin ilk gunu, belgenin bitisi
	 * @param until    iznin son gunu
	 * @param quantity tank dolulugu (yuzde), izin gunu, belgeye kalan gun (bittiyse eksi)
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Alert(String group, String kind, Long factoryId, String factory, Long refId, String subject, String detail,
		List<String> names, LocalDateTime at, LocalDate date, LocalDate until, BigDecimal quantity) {
	}

	record Alerts(Map<String, Integer> counts, List<Alert> alerts) {
	}

	private record VehicleRow(long id, String plate, Long factoryId, String owner, LocalDate inspectionUntil,
		LocalDate insuranceUntil, LocalDate rentalEndsOn) {
	}

	private final JdbcClient jdbc;
	private final CompanyWideReads companyWide;
	private final AbsentPeople absentPeople;

	CompanyAlerts(JdbcClient jdbc, CompanyWideReads companyWide, AbsentPeople absentPeople) {
		this.jdbc = jdbc;
		this.companyWide = companyWide;
		this.absentPeople = absentPeople;
	}

	@Transactional(readOnly = true)
	Alerts alerts(Sections can) {
		return companyWide.read(() -> {
			List<Alert> alerts = new ArrayList<>();
			if (can.tanks()) {
				alerts.addAll(tanks());
			}
			if (can.integrations()) {
				alerts.addAll(integrations());
			}
			if (can.leave()) {
				alerts.addAll(leave());
			}
			if (can.analysis()) {
				alerts.addAll(analysis());
			}
			if (can.vehicles()) {
				alerts.addAll(vehicles());
			}
			if (can.shipments()) {
				alerts.addAll(shipments());
			}
			if (can.attendance()) {
				alerts.addAll(absent());
			}
			Map<String, Integer> counts = new LinkedHashMap<>();
			GROUPS.forEach(g -> counts.put(g, 0));
			alerts.forEach(a -> counts.merge(a.group(), 1, Integer::sum));
			List<Alert> sorted = new ArrayList<>(alerts);
			sorted.sort(Comparator.comparingInt((Alert a) -> GROUPS.indexOf(a.group())));
			return new Alerts(counts, sorted);
		});
	}

	/** Son tanklar; doluluk tankin kendi biriminde (litre ya da kg, urunun yogunluguyla cevrilir). */
	private List<Alert> tanks() {
		return jdbc.sql("""
			select * from (
				select u.id, u.factory_id, f.name as factory, u.name, u.code,
					round(100 * (select coalesce(sum(case when b.unit = u.capacity_unit then b.current_quantity
						when u.capacity_unit = 'LITRE' then b.current_quantity / nullif(p.default_density_kg_per_litre, 0)
						else b.current_quantity * coalesce(p.default_density_kg_per_litre, 0.916) end), 0)
						from storage_unit_balances b left join production_products p on p.id = b.production_product_id
						where b.storage_unit_id = u.id) / u.capacity) as fill
				from storage_units u join factories f on f.id = u.factory_id
				where u.is_active and u.kind = 'final' and u.capacity > 0
			) t where t.fill >= :limit order by t.fill desc, t.id
			""").param("limit", TANK_FULL_PCT)
			.query((rs, i) -> new Alert("urgent", "tank_full", rs.getLong("factory_id"), rs.getString("factory"),
				rs.getLong("id"), rs.getString("name"), rs.getString("code"), null, null, null, null,
				rs.getBigDecimal("fill"))).list();
	}

	/** Duraklatilmamis baglanti; son hata son basarili esitlemeden yeniyse (Satis ve stok ile ayni kural). */
	private List<Alert> integrations() {
		return jdbc.sql("""
			select id, name, last_error, last_error_at from integration_connections
			where status = 'active' and last_error_at is not null
				and last_error_at > coalesce(greatest(last_order_sync_at, last_stock_sync_at), '-infinity')
			order by last_error_at desc, id
			""").query((rs, i) -> new Alert("urgent", "integration_error", null, null, rs.getLong("id"),
				rs.getString("name"), rs.getString("last_error"), null,
				rs.getObject("last_error_at", LocalDateTime.class), null, null, null)).list();
	}

	private List<Alert> leave() {
		return jdbc.sql("""
			select l.id, u.name, l.kind, l.created_at, l.start_date, l.end_date, l.days
			from leave_requests l join users u on u.id = l.user_id
			where l.status = 'pending' order by l.start_date, l.id
			""").query((rs, i) -> new Alert("approval", "leave_pending", null, null, rs.getLong("id"),
				rs.getString("name"), rs.getString("kind"), null, rs.getObject("created_at", LocalDateTime.class),
				rs.getObject("start_date", LocalDate.class), rs.getObject("end_date", LocalDate.class),
				BigDecimal.valueOf(rs.getInt("days")))).list();
	}

	private List<Alert> analysis() {
		return jdbc.sql("""
			select p.id, p.factory_id, f.name as factory, b.batch_code, s.name as stage, p.submitted_at
			from batch_processes p join factories f on f.id = p.factory_id
			join production_batches b on b.id = p.production_batch_id
			join production_stages s on s.id = p.production_stage_id
			where p.status = 'awaiting_approval' order by p.submitted_at nulls last, p.id
			""").query((rs, i) -> new Alert("approval", "analysis_pending", rs.getLong("factory_id"),
				rs.getString("factory"), rs.getLong("id"), rs.getString("batch_code"), rs.getString("stage"), null,
				rs.getObject("submitted_at", LocalDateTime.class), null, null, null)).list();
	}

	/** Etkin aracin muayene, sigorta ve kiralama bitisi; fabrikanin araci fabrika, firmaninki firma adiyla. */
	private List<Alert> vehicles() {
		LocalDate today = Timestamps.now().toLocalDate();
		List<Alert> alerts = new ArrayList<>();
		jdbc.sql("""
			select v.id, v.plate, v.factory_id,
				coalesce((select f.name from factories f where f.id = v.factory_id),
					(select p.name from partners p where p.id = v.partner_id), v.rented_from) as owner,
				v.inspection_until, v.insurance_until, v.rental_ends_on
			from vehicles v where v.is_active
				and least(v.inspection_until, v.insurance_until, v.rental_ends_on) <= :limit
			order by v.plate
			""").param("limit", today.plusDays(DOCUMENT_DAYS)).query(VehicleRow.class).list().forEach(v -> {
				document(alerts, v, "inspection", v.inspectionUntil(), today);
				document(alerts, v, "insurance", v.insuranceUntil(), today);
				document(alerts, v, "rental", v.rentalEndsOn(), today);
			});
		alerts.sort(Comparator.comparing(Alert::quantity));
		return alerts;
	}

	private static void document(List<Alert> alerts, VehicleRow v, String kind, LocalDate until, LocalDate today) {
		if (until == null || until.isAfter(today.plusDays(DOCUMENT_DAYS))) {
			return;
		}
		alerts.add(new Alert("upcoming", "vehicle_document", v.factoryId(), v.owner(), v.id(), v.plate(), kind, null,
			null, until, null, BigDecimal.valueOf(ChronoUnit.DAYS.between(today, until))));
	}

	/** Hazirlanan sevkiyat planli cikistan {@link #SHIPMENT_LATE} sonra hala yola cikmadi. */
	private List<Alert> shipments() {
		return jdbc.sql("""
			select s.id, s.number, s.planned_at, coalesce(s.from_factory_id, s.to_factory_id) as factory_id,
				(select f.name from factories f where f.id = coalesce(s.from_factory_id, s.to_factory_id)) as factory,
				coalesce((select f.name from factories f where f.id = s.to_factory_id),
					(select p.name from partners p where p.id = s.to_partner_id)) as target
			from shipments s where s.status = 'preparing' and s.planned_at < :limit
			order by s.planned_at, s.id
			""").param("limit", Timestamps.now().minus(SHIPMENT_LATE))
			.query((rs, i) -> new Alert("upcoming", "shipment_late", rs.getLong("factory_id"), rs.getString("factory"),
				rs.getLong("id"), rs.getString("number"), rs.getString("target"), null,
				rs.getObject("planned_at", LocalDateTime.class), null, null, null)).list();
	}

	private List<Alert> absent() {
		return absentPeople.absent(ABSENT_AFTER).stream()
			.map(a -> new Alert("upcoming", "absent", a.factoryId(), a.factory(), null, null, null, a.names(),
				a.since(), null, null, BigDecimal.valueOf(a.names().size()))).toList();
	}

}
