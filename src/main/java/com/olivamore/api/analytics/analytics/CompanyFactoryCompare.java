package com.olivamore.api.analytics.analytics;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.olivamore.api.analytics.analytics.AnalyticsQueries.BatchRow;
import com.olivamore.api.analytics.analytics.AnalyticsResponse.BatchTotals;
import com.olivamore.api.shared.tenant.CompanyWideReads;
import com.olivamore.api.shared.time.Timestamps;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.olivamore.api.analytics.analytics.AnalyticsService.round;

/**
 * Sirket geneli Fabrikalar karsilastirmasi (docs/COMPANY_OVERVIEW.md 2): donemde fabrika basina zeytin, yag,
 * randiman, asitlik, pirina, dolum ve firesi; bugun tank dolulugu ve mesai. Yag ve randiman analizdeki parti
 * hesabiyla ayni (sikimi bitmis, yagi olculmus partiler). Fabrikada olmayan is bos kalir.
 */
@Service
class CompanyFactoryCompare {

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Factory(long id, String name, String code, Double oliveKg, Integer batchCount, Double oilKg,
		Double yieldPct, Double avgAcidity, Double pomaceKg, Long filledUnits, Long scrapUnits, Double scrapPct,
		Double tankFillPct, Integer atWork, Integer staff) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Company(Double oliveKg, Double oilKg, Double yieldPct, Double avgAcidity, Long filledUnits) {
	}

	record Compare(String from, String to, Company company, List<Factory> factories) {
	}

	private record Row(long id, String name, String code) {
	}

	private record Amount(long factoryId, BigDecimal amount) {
	}

	private final JdbcClient jdbc;
	private final CompanyWideReads companyWide;
	private final AnalyticsQueries analytics;
	private final java.time.Duration forgottenAfter;

	CompanyFactoryCompare(JdbcClient jdbc, CompanyWideReads companyWide, AnalyticsQueries analytics,
		@org.springframework.beans.factory.annotation.Value("${olive.attendance.forgotten-after:16h}")
		java.time.Duration forgottenAfter) {
		this.jdbc = jdbc;
		this.companyWide = companyWide;
		this.analytics = analytics;
		this.forgottenAfter = forgottenAfter;
	}

	@Transactional(readOnly = true)
	Compare compare(Range range, boolean attendance) {
		return companyWide.read(() -> read(range, attendance));
	}

	private Compare read(Range range, boolean attendance) {
		List<Row> factories = jdbc.sql("select id, name, code from factories where is_active order by name, id")
			.query(Row.class).list();
		Map<Long, Double> olive = sums("""
			select factory_id, sum(quantity_kg) as amount from production_batches
			where parent_batch_id is null and received_at between :from and :to group by factory_id
			""", range);
		List<BatchRow> rows = analytics.batches(range, null, null, null);
		Map<Long, Long> batchFactory = new HashMap<>();
		if (!rows.isEmpty()) {
			jdbc.sql("select id, factory_id from production_batches where id in (:ids)")
				.param("ids", rows.stream().map(BatchRow::batchId).toList())
				.query((rs, i) -> Map.entry(rs.getLong("id"), rs.getLong("factory_id"))).list()
				.forEach(e -> batchFactory.put(e.getKey(), e.getValue()));
		}
		Map<Long, List<BatchRow>> byFactory = new HashMap<>();
		rows.forEach(r -> byFactory.computeIfAbsent(batchFactory.get(r.batchId()), f -> new ArrayList<>()).add(r));
		Map<Long, Double> filled = sums("""
			select factory_id, sum(quantity) as amount from finished_product_runs
			where status = 'completed' and completed_at between :from and :to group by factory_id
			""", range);
		Map<Long, Double> used = sums("""
			select p.factory_id, sum(p.quantity) as amount from finished_product_run_packagings p
			join finished_product_runs r on r.id = p.finished_product_run_id
			where r.status = 'completed' and r.completed_at between :from and :to group by p.factory_id
			""", range);
		Map<Long, Double> scrap = sums("""
			select m.factory_id, sum(abs(m.quantity)) as amount from packaging_lot_movements m
			join finished_product_runs r on r.id = m.finished_product_run_id
			where m.movement_type = 'SCRAP' and r.status = 'completed' and r.completed_at between :from and :to
			group by m.factory_id
			""", range);
		Map<Long, double[]> tanks = new HashMap<>();
		jdbc.sql("""
			select u.factory_id, u.capacity,
				(select coalesce(sum(case when b.unit = 'LITRE' then b.current_quantity
					else b.current_quantity / nullif(p.default_density_kg_per_litre, 0) end), 0)
					from storage_unit_balances b left join production_products p on p.id = b.production_product_id
					where b.storage_unit_id = u.id) as current
			from storage_units u where u.is_active and u.kind = 'final' and u.capacity_unit = 'LITRE' and u.capacity > 0
			""").query((rs, i) -> new Object[] {rs.getLong("factory_id"), rs.getBigDecimal("capacity"),
				rs.getBigDecimal("current")}).list()
			.forEach(t -> {
				double[] sum = tanks.computeIfAbsent((Long) t[0], f -> new double[2]);
				sum[0] += ((BigDecimal) t[2]).doubleValue();
				sum[1] += ((BigDecimal) t[1]).doubleValue();
			});
		Map<Long, Integer> inside = new HashMap<>();
		Map<Long, Integer> staff = new HashMap<>();
		if (attendance) {
			jdbc.sql("""
				select factory_id, count(*) as amount from (
					select distinct on (user_id, factory_id) factory_id, kind, occurred_at from attendance_events
					where voided_at is null order by user_id, factory_id, occurred_at desc, id desc
				) e where e.kind = 'in' and e.occurred_at >= :since group by factory_id
				""").param("since", Timestamps.now().minus(forgottenAfter)).query(Amount.class).list()
				.forEach(a -> inside.put(a.factoryId(), a.amount().intValue()));
			jdbc.sql("select factory_id, count(*) as amount from user_factories group by factory_id")
				.query(Amount.class).list().forEach(a -> staff.put(a.factoryId(), a.amount().intValue()));
		}

		List<Factory> result = new ArrayList<>();
		for (Row f : factories) {
			List<BatchRow> mine = byFactory.getOrDefault(f.id(), List.of());
			BatchTotals totals = mine.isEmpty() ? null : AnalyticsService.totals(mine);
			Double units = filled.get(f.id());
			Double lost = scrap.get(f.id());
			double usedUnits = used.getOrDefault(f.id(), 0.0);
			double[] tank = tanks.get(f.id());
			result.add(new Factory(f.id(), f.name(), f.code(), olive.get(f.id()),
				totals == null ? null : totals.batchCount(), totals == null ? null : totals.oilKg(),
				totals == null ? null : totals.yieldPct(), totals == null ? null : totals.avgAcidity(),
				totals == null || totals.pomaceKg() <= 0 ? null : totals.pomaceKg(),
				units == null ? null : units.longValue(), lost == null ? null : lost.longValue(),
				lost == null || usedUnits + lost <= 0 ? null : round(lost / (usedUnits + lost) * 100, 2),
				tank == null ? null : round(tank[0] / tank[1] * 100, 1),
				attendance ? inside.getOrDefault(f.id(), 0) : null,
				attendance ? staff.getOrDefault(f.id(), 0) : null));
		}
		BatchTotals all = rows.isEmpty() ? null : AnalyticsService.totals(rows);
		double oliveSum = olive.values().stream().mapToDouble(Double::doubleValue).sum();
		long filledSum = filled.values().stream().mapToLong(Double::longValue).sum();
		Company company = new Company(olive.isEmpty() ? null : round(oliveSum, 1),
			all == null ? null : all.oilKg(), all == null ? null : all.yieldPct(),
			all == null ? null : all.avgAcidity(), filled.isEmpty() ? null : filledSum);
		return new Compare(range.fromDate().toString(), range.toDate().toString(), company, result);
	}

	private Map<Long, Double> sums(String sql, Range range) {
		Map<Long, Double> sums = new HashMap<>();
		jdbc.sql(sql).param("from", range.from()).param("to", range.to()).query(Amount.class).list()
			.forEach(a -> sums.put(a.factoryId(), a.amount() == null ? 0 : a.amount().doubleValue()));
		return sums;
	}

}
