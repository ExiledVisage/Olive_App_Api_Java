package com.olivamore.api.company;

import com.olivamore.api.company.CompanyTodayResponse.Event;
import com.olivamore.api.company.CompanyTodayResponse.FactoryDay;
import com.olivamore.api.company.CompanyTodayResponse.Totals;
import com.olivamore.api.shared.time.Timestamps;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Sirketin bugunu (docs/COMPANY_OVERVIEW.md 1. sayfa). Istek butun fabrikalarla acik ({@code /api/company/**}); her
 * sorgu butun fabrikalarin satirlarini okur ve fabrikaya gore gruplar. Bolumler yalniz istenen izinler icin okunur.
 */
@Service
@Transactional(readOnly = true)
class CompanyToday {

	/** Akista en cok bu kadar satir (en yeni once). */
	static final int EVENT_LIMIT = 50;

	/** Gruplara bolunmemis parti (grup ya da grupsuz teslimat); gunluk ozetle ayni. */
	private static final String NOT_SPLIT =
		"not exists (select 1 from production_batches g where g.parent_batch_id = b.id)";

	/** Hangi bolumlerin okunacagi: kullanicinin gorme izinleri. */
	record Sections(boolean production, boolean stages, boolean filling, boolean orders, boolean shipments,
		boolean attendance, boolean leave) {
	}

	private record Count(Long factoryId, long count) {
	}

	private record Kilos(Long factoryId, BigDecimal kg) {
	}

	private record Factory(long id, String name, String code) {
	}

	private final JdbcClient jdbc;
	private final Duration forgottenAfter;

	CompanyToday(JdbcClient jdbc, @Value("${olive.attendance.forgotten-after:16h}") Duration forgottenAfter) {
		this.jdbc = jdbc;
		this.forgottenAfter = forgottenAfter;
	}

	CompanyTodayResponse today(LocalDate date, String company, Sections can) {
		List<Factory> factories = jdbc.sql("select id, name, code from factories where is_active = true order by name, id")
			.query(Factory.class).list();
		Map<Long, BigDecimal> olive = can.production() ? kilos("""
			select factory_id, sum(quantity_kg) as kg from production_batches
			where parent_batch_id is null and received_at::date = :date group by factory_id
			""", date) : null;
		Map<Long, Long> completed = can.production() ? counts("select b.factory_id, count(*) as count"
			+ " from production_batches b where " + NOT_SPLIT + " and b.completed_at::date = :date group by b.factory_id",
			date) : null;
		Map<Long, Long> active = can.production() ? counts("select b.factory_id, count(*) as count"
			+ " from production_batches b where b.status = 'in_progress' and " + NOT_SPLIT + " group by b.factory_id",
			null) : null;
		Map<Long, Long> filled = can.filling() ? counts("""
			select factory_id, coalesce(sum(quantity), 0) as count from finished_product_runs
			where status = 'completed' and completed_at::date = :date group by factory_id
			""", date) : null;
		Map<Long, Long> filling = can.filling() ? counts("""
			select factory_id, count(*) as count from finished_product_runs where status = 'in_progress'
			group by factory_id
			""", null) : null;
		Map<Long, Long> departed = can.shipments() ? counts("""
			select from_factory_id as factory_id, count(*) as count from shipments
			where departed_at::date = :date group by from_factory_id
			""", date) : null;
		Map<Long, Long> waiting = can.shipments() ? counts("""
			select from_factory_id as factory_id, count(*) as count from shipments
			where status = 'preparing' and from_factory_id is not null group by from_factory_id
			""", null) : null;
		Long onRoad = can.shipments() ? jdbc.sql("""
			select count(distinct coalesce(vehicle_id::text, 'p' || vehicle_plate, 's' || id)) from shipments
			where status = 'in_transit'
			""").query(Long.class).single() : null;
		Map<Long, Long> inside = can.attendance() ? inside() : null;
		Long atWork = can.attendance() ? insideAnywhere() : null;
		Long onLeave = can.attendance() ? jdbc.sql("""
			select count(distinct user_id) from leave_requests
			where status = 'approved' and :date between start_date and end_date
			""").param("date", date).query(Long.class).single() : null;

		Totals totals = new Totals(olive == null ? null : kilograms(olive), sum(completed), sum(filled),
			sum(departed), onRoad, atWork, onLeave);
		List<FactoryDay> days = factories.stream().map(f -> new FactoryDay(f.id(), f.name(), f.code(),
			olive == null ? null : olive.getOrDefault(f.id(), BigDecimal.ZERO).doubleValue(), of(active, f.id()),
			of(filling, f.id()), of(waiting, f.id()), of(inside, f.id()))).toList();
		return new CompanyTodayResponse(date.toString(), company, totals, days, events(date, can));
	}

	/** Su an iceride olanlar fabrikaya gore: kisinin o fabrikadaki son gecerli kaydi giris ve yeni. */
	private Map<Long, Long> inside() {
		return counts("""
			select factory_id, count(*) as count from (
				select distinct on (user_id, factory_id) factory_id, kind, occurred_at from attendance_events
				where voided_at is null order by user_id, factory_id, occurred_at desc, id desc
			) e where e.kind = 'in' and e.occurred_at >= :since group by factory_id
			""", null, Timestamps.now().minus(forgottenAfter));
	}

	/** Iki fabrikaya ayni gun giren kisi bir sayilir: son kaydi giris olan. */
	private long insideAnywhere() {
		return jdbc.sql("""
			select count(*) from (
				select distinct on (user_id) kind, occurred_at from attendance_events
				where voided_at is null order by user_id, occurred_at desc, id desc
			) e where e.kind = 'in' and e.occurred_at >= :since
			""").param("since", Timestamps.now().minus(forgottenAfter)).query(Long.class).single();
	}

	/** Bugunun olaylari, en yeni once; her kaynaktan en cok {@link #EVENT_LIMIT}. */
	private List<Event> events(LocalDate date, Sections can) {
		List<Event> events = new ArrayList<>();
		if (can.production()) {
			events.addAll(events("""
				select 'batch_received' as kind, b.received_at as at, b.factory_id, b.id as ref_id,
					b.batch_code as subject, (select s.name from suppliers s where s.id = b.supplier_id) as detail,
					null as target, null as status, b.quantity_kg::float8 as quantity
				from production_batches b where b.parent_batch_id is null and b.received_at::date = :date
				order by b.received_at desc limit :limit
				""", date));
			events.addAll(events("""
				select 'batch_completed' as kind, b.completed_at as at, b.factory_id, b.id as ref_id,
					b.batch_code as subject, (select s.name from suppliers s where s.id = b.supplier_id) as detail,
					null as target, null as status, null::float8 as quantity
				from production_batches b where\s""" + NOT_SPLIT + """
				 and b.completed_at::date = :date
				order by b.completed_at desc limit :limit
				""", date));
		}
		if (can.stages()) {
			events.addAll(events("""
				select 'stage_completed' as kind, p.completed_at as at, p.factory_id, p.id as ref_id,
					(select b.batch_code from production_batches b where b.id = p.production_batch_id) as subject,
					(select s.name from production_stages s where s.id = p.production_stage_id) as detail,
					null as target, null as status, null::float8 as quantity
				from batch_processes p where p.status = 'completed' and p.completed_at::date = :date
				order by p.completed_at desc limit :limit
				""", date));
		}
		if (can.filling()) {
			events.addAll(events("""
				select 'run_completed' as kind, r.completed_at as at, r.factory_id, r.id as ref_id,
					(select f.name from finished_products f where f.id = r.finished_product_id) as subject,
					null as detail, null as target, null as status, r.quantity::float8 as quantity
				from finished_product_runs r where r.status = 'completed' and r.completed_at::date = :date
				order by r.completed_at desc limit :limit
				""", date));
		}
		if (can.orders()) {
			events.addAll(events("""
				select 'order_status' as kind, h.changed_at as at, h.factory_id, o.id as ref_id,
					(select c.name from customers c where c.id = o.customer_id) as subject,
					case when h.from_status is null then o.source end as detail, null as target,
					h.to_status as status, null::float8 as quantity
				from order_status_histories h join orders o on o.id = h.order_id
				where h.changed_at::date = :date
				order by h.changed_at desc limit :limit
				""", date));
		}
		if (can.shipments()) {
			for (String[] step : new String[][] {{"shipment_departed", "departed_at", "from"},
				{"shipment_arrived", "arrived_at", "to"}, {"shipment_delivered", "delivered_at", "to"}}) {
				events.addAll(events("""
					select '%1$s' as kind, s.%2$s as at, coalesce(s.%3$s_factory_id, s.from_factory_id, s.to_factory_id)
						as factory_id, s.id as ref_id, s.number as subject,
						coalesce((select f.name from factories f where f.id = s.from_factory_id),
							(select p.name from partners p where p.id = s.from_partner_id)) as detail,
						coalesce((select f.name from factories f where f.id = s.to_factory_id),
							(select p.name from partners p where p.id = s.to_partner_id)) as target,
						null as status, null::float8 as quantity
					from shipments s where s.%2$s::date = :date
					order by s.%2$s desc limit :limit
					""".formatted(step[0], step[1], step[2]), date));
			}
		}
		if (can.leave()) {
			events.addAll(events("""
				select 'leave_requested' as kind, l.created_at as at, null::bigint as factory_id, l.id as ref_id,
					(select u.name from users u where u.id = l.user_id) as subject, null as detail, null as target,
					l.kind as status, l.days::float8 as quantity
				from leave_requests l where l.created_at::date = :date
				order by l.created_at desc limit :limit
				""", date));
		}
		return events.stream().sorted(Comparator.comparing(Event::at, Comparator.nullsLast(Comparator.reverseOrder())))
			.limit(EVENT_LIMIT).toList();
	}

	private List<Event> events(String sql, LocalDate date) {
		return jdbc.sql(sql).param("date", date).param("limit", EVENT_LIMIT).query(Event.class).list();
	}

	private Map<Long, Long> counts(String sql, LocalDate date) {
		return counts(sql, date, null);
	}

	private Map<Long, Long> counts(String sql, LocalDate date, LocalDateTime since) {
		var statement = jdbc.sql(sql);
		if (date != null) {
			statement = statement.param("date", date);
		}
		if (since != null) {
			statement = statement.param("since", since);
		}
		Map<Long, Long> counts = new HashMap<>();
		statement.query(Count.class).list().forEach(c -> counts.merge(c.factoryId(), c.count(), Long::sum));
		return counts;
	}

	private Map<Long, BigDecimal> kilos(String sql, LocalDate date) {
		Map<Long, BigDecimal> kilos = new HashMap<>();
		jdbc.sql(sql).param("date", date).query(Kilos.class).list()
			.forEach(k -> kilos.merge(k.factoryId(), k.kg() == null ? BigDecimal.ZERO : k.kg(), BigDecimal::add));
		return kilos;
	}

	private static Long of(Map<Long, Long> counts, long factoryId) {
		return counts == null ? null : counts.getOrDefault(factoryId, 0L);
	}

	private static Long sum(Map<Long, Long> counts) {
		return counts == null ? null : counts.values().stream().mapToLong(Long::longValue).sum();
	}

	private static double kilograms(Map<Long, BigDecimal> kilos) {
		return kilos.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).doubleValue();
	}

}
