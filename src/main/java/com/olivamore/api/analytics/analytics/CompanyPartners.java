package com.olivamore.api.analytics.analytics;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.olivamore.api.analytics.analytics.AnalyticsQueries.BatchRow;
import com.olivamore.api.shared.tenant.CompanyWideReads;
import com.olivamore.api.shared.time.Timestamps;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.olivamore.api.analytics.analytics.AnalyticsService.round;

/**
 * Sirket geneli Firmalar (docs/COMPANY_OVERVIEW.md 5): tedarikciler, musteriler ve nakliyeciler bir listede, sezon
 * (Ekim'den bugune) olculeriyle ve calistiklari fabrikalarla. Her bolum kendi gorme izniyle gelir.
 */
@Service
class CompanyPartners {

	/** Hangi bolumler ve alanlar gorunur. */
	record Sections(boolean suppliers, boolean prices, boolean customers, boolean orders, boolean carriers) {
	}

	/**
	 * @param kind supplier, customer ya da carrier
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Partner(String kind, long id, String code, String name, boolean active, List<String> factories,
		Double oliveKg, Integer batchCount, Double avgAcidity, Double purchaseAmount, LocalDateTime lastDelivery,
		Integer openOrders, Double seasonUnits, Double seasonKg, Double seasonAmount, LocalDate lastOrder,
		Integer vehicleCount, Integer monthTrips) {
	}

	record Partners(String season, List<Partner> partners) {
	}

	private record SupplierRow(long id, String code, String name, boolean isActive, BigDecimal oliveKg,
		BigDecimal purchase, Integer batches, LocalDateTime lastDelivery, String factoryNames) {
	}

	private record CustomerRow(long id, String name, boolean isActive, Integer openOrders, BigDecimal units,
		BigDecimal kg, BigDecimal amount, LocalDate lastOrder, String factoryNames) {
	}

	private record CarrierRow(long id, String code, String name, boolean isActive, Integer vehicles, Integer trips,
		String factoryNames) {
	}

	private final JdbcClient jdbc;
	private final CompanyWideReads companyWide;
	private final AnalyticsQueries analytics;

	CompanyPartners(JdbcClient jdbc, CompanyWideReads companyWide, AnalyticsQueries analytics) {
		this.jdbc = jdbc;
		this.companyWide = companyWide;
		this.analytics = analytics;
	}

	/** Sezon Ekim'de baslar. */
	static LocalDate seasonStart(LocalDate today) {
		return LocalDate.of(today.getMonthValue() >= 10 ? today.getYear() : today.getYear() - 1, 10, 1);
	}

	@Transactional(readOnly = true)
	Partners partners(String kind, String query, Sections can) {
		return companyWide.read(() -> read(kind, query, can));
	}

	private Partners read(String kind, String query, Sections can) {
		LocalDate today = Timestamps.now().toLocalDate();
		LocalDate season = seasonStart(today);
		String q = query == null || query.isBlank() ? null : "%" + query.strip().toLowerCase(Locale.ROOT) + "%";
		List<Partner> result = new ArrayList<>();
		if (can.suppliers() && (kind == null || kind.equals("supplier"))) {
			result.addAll(suppliers(season, today, q, can.prices()));
		}
		if (can.customers() && (kind == null || kind.equals("customer"))) {
			result.addAll(customers(season, q, can.orders()));
		}
		if (can.carriers() && (kind == null || kind.equals("carrier"))) {
			result.addAll(carriers(today.withDayOfMonth(1), q));
		}
		return new Partners(season.toString(), result);
	}

	private List<Partner> suppliers(LocalDate season, LocalDate today, String q, boolean prices) {
		List<SupplierRow> rows = jdbc.sql("""
			select s.id, s.code, s.name, s.is_active,
				(select sum(b.quantity_kg) from production_batches b where b.supplier_id = s.id
					and b.parent_batch_id is null and b.received_at >= :season) as olive_kg,
				(select sum(b.quantity_kg * b.price_per_kg) from production_batches b where b.supplier_id = s.id
					and b.parent_batch_id is null and b.received_at >= :season) as purchase,
				(select count(*) from production_batches b where b.supplier_id = s.id
					and b.parent_batch_id is null and b.received_at >= :season) as batches,
				(select max(b.received_at) from production_batches b where b.supplier_id = s.id) as last_delivery,
				(select string_agg(distinct f.name, '|') from production_batches b join factories f on f.id = b.factory_id
					where b.supplier_id = s.id) as factory_names
			from suppliers s
			where cast(:q as text) is null or lower(s.name) like :q or lower(s.code) like :q
				or lower(coalesce(s.phone, '')) like :q
			""").param("season", season.atStartOfDay()).param("q", q).query(SupplierRow.class).list();
		Map<Long, double[]> acidity = new HashMap<>();
		for (BatchRow batch : analytics.batches(new Range(season, today), null, null, null)) {
			if (batch.supplierId() != null && batch.acidity() != null) {
				double[] sum = acidity.computeIfAbsent(batch.supplierId(), id -> new double[2]);
				sum[0] += batch.acidity();
				sum[1]++;
			}
		}
		return rows.stream()
			.sorted(Comparator.comparing((SupplierRow r) -> r.oliveKg() == null ? BigDecimal.ZERO : r.oliveKg())
				.reversed().thenComparing(SupplierRow::name, String.CASE_INSENSITIVE_ORDER))
			.map(r -> {
				double[] a = acidity.get(r.id());
				return new Partner("supplier", r.id(), r.code(), r.name(), r.isActive(), names(r.factoryNames()),
					number(r.oliveKg()), r.batches(), a == null ? null : round(a[0] / a[1], 2),
					prices ? number(r.purchase()) : null, r.lastDelivery(), null, null, null, null, null, null, null);
			}).toList();
	}

	private List<Partner> customers(LocalDate season, String q, boolean orders) {
		List<CustomerRow> rows = jdbc.sql("""
			select c.id, coalesce(nullif(c.company_name, ''), c.name) as name, c.is_active,
				(select count(*) from orders o where o.customer_id = c.id
					and o.status not in ('delivered', 'cancelled')) as open_orders,
				(select sum(i.quantity) from order_items i join orders o on o.id = i.order_id
					where o.customer_id = c.id and o.is_sale and o.status <> 'cancelled' and o.order_date >= :season
					and i.unit = 'ADET') as units,
				(select sum(i.quantity) from order_items i join orders o on o.id = i.order_id
					where o.customer_id = c.id and o.is_sale and o.status <> 'cancelled' and o.order_date >= :season
					and i.unit = 'KG') as kg,
				(select sum(i.quantity * i.unit_price) from order_items i join orders o on o.id = i.order_id
					where o.customer_id = c.id and o.is_sale and o.status <> 'cancelled'
					and o.order_date >= :season) as amount,
				(select max(o.order_date) from orders o where o.customer_id = c.id) as last_order,
				(select string_agg(distinct f.name, '|') from orders o join factories f on f.id = o.factory_id
					where o.customer_id = c.id) as factory_names
			from customers c
			where cast(:q as text) is null or lower(c.name) like :q or lower(coalesce(c.company_name, '')) like :q
				or lower(coalesce(c.tax_number, '')) like :q or lower(coalesce(c.phone, '')) like :q
			""").param("season", season).param("q", q).query(CustomerRow.class).list();
		return rows.stream()
			.sorted(Comparator.comparing((CustomerRow r) -> r.amount() == null ? BigDecimal.ZERO : r.amount())
				.reversed().thenComparing(CustomerRow::name, String.CASE_INSENSITIVE_ORDER))
			.map(r -> new Partner("customer", r.id(), null, r.name(), r.isActive(),
				orders ? names(r.factoryNames()) : List.of(), null, null, null, null, null,
				orders ? r.openOrders() : null, orders ? number(r.units()) : null, orders ? number(r.kg()) : null,
				orders ? number(r.amount()) : null, orders ? r.lastOrder() : null, null, null))
			.toList();
	}

	private List<Partner> carriers(LocalDate month, String q) {
		return jdbc.sql("""
			select p.id, p.code, p.name, p.is_active,
				(select count(*) from vehicles v where v.partner_id = p.id and v.is_active) as vehicles,
				(select count(*) from shipments s join vehicles v on v.id = s.vehicle_id
					where v.partner_id = p.id and s.departed_at >= :month) as trips,
				(select string_agg(distinct f.name, '|') from shipments s join vehicles v on v.id = s.vehicle_id
					join factories f on f.id = s.from_factory_id where v.partner_id = p.id) as factory_names
			from partners p
			where p.is_carrier and (cast(:q as text) is null or lower(p.name) like :q or lower(p.code) like :q
				or lower(coalesce(p.tax_number, '')) like :q or lower(coalesce(p.phone, '')) like :q)
			order by lower(p.name), p.id
			""").param("month", month.atStartOfDay()).param("q", q).query(CarrierRow.class).list().stream()
			.map(r -> new Partner("carrier", r.id(), r.code(), r.name(), r.isActive(), names(r.factoryNames()), null,
				null, null, null, null, null, null, null, null, null, r.vehicles(), r.trips()))
			.toList();
	}

	private static List<String> names(String joined) {
		return joined == null ? List.of() : Arrays.stream(joined.split("\\|")).sorted().toList();
	}

	private static Double number(BigDecimal value) {
		return value == null ? null : round(value.doubleValue(), 2);
	}

}
