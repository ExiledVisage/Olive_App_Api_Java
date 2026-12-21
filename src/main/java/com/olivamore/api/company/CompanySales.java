package com.olivamore.api.company;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.olivamore.api.shared.tenant.CompanyWideReads;
import com.olivamore.api.shared.time.Timestamps;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sirket geneli Satis ve stok (docs/COMPANY_OVERVIEW.md 6): acik siparisler, satilabilir stok fabrika fabrika,
 * son 30 gunun satis hizina gore azalan urunler ve pazar yerleri. Her bolum kendi gorme izniyle.
 */
@Service
class CompanySales {

	/** Satis hizinin olculdugu gun sayisi. */
	static final int SPEED_DAYS = 30;

	/** Bundan az gun yetecek stok "azaliyor". */
	static final int LOW_DAYS = 14;

	record Sections(boolean orders, boolean shelf, boolean tanks, boolean shops) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Sales(Orders orders, List<Stock> products, List<Stock> bulk, List<Shop> shops) {
	}

	/** @param byStatus durum basina siparis; {@code overdue} planli cikisi gecmis, yola cikmamis */
	record Orders(int count, long units, Map<String, Integer> byStatus, int overdue, List<FactoryCount> byFactory) {
	}

	record FactoryCount(long id, String name, int count) {
	}

	record Part(long factoryId, String factory, BigDecimal quantity) {
	}

	/**
	 * Bir urunun stoku fabrika fabrika. Sise: adet, son 30 gunde gunluk satis ve kac gun yetecegi; dokme: kg.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Stock(long id, String name, BigDecimal total, List<Part> factories, BigDecimal dailySales,
		Integer daysLeft, Boolean low) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Shop(long id, String provider, String name, String status, LocalDateTime lastOrderSyncAt,
		LocalDateTime lastStockSyncAt, String lastError, LocalDateTime lastErrorAt, boolean failing) {
	}

	private record StatusRow(String status, Integer count, BigDecimal units) {
	}

	private record StockRow(long id, String name, long factoryId, String factory, BigDecimal quantity) {
	}

	private record SpeedRow(long id, BigDecimal quantity) {
	}

	private final JdbcClient jdbc;
	private final CompanyWideReads companyWide;

	CompanySales(JdbcClient jdbc, CompanyWideReads companyWide) {
		this.jdbc = jdbc;
		this.companyWide = companyWide;
	}

	@Transactional(readOnly = true)
	Sales sales(Sections can) {
		return companyWide.read(() -> new Sales(can.orders() ? orders() : null, can.shelf() ? products() : null,
			can.tanks() ? bulk() : null, can.shops() ? shops() : null));
	}

	private Orders orders() {
		List<StatusRow> rows = jdbc.sql("""
			select o.status, count(*) as count,
				sum((select coalesce(sum(i.quantity), 0) from order_items i where i.order_id = o.id and i.unit = 'ADET'))
					as units
			from orders o where o.status not in ('delivered', 'cancelled') group by o.status
			""").query(StatusRow.class).list();
		Map<String, Integer> byStatus = new LinkedHashMap<>();
		int count = 0;
		long units = 0;
		for (StatusRow row : rows) {
			byStatus.put(row.status(), row.count());
			count += row.count();
			units += row.units() == null ? 0 : row.units().longValue();
		}
		Integer overdue = jdbc.sql("""
			select count(distinct o.id) from orders o join shipments s on s.order_id = o.id
			where o.status not in ('delivered', 'cancelled') and s.status = 'preparing' and s.planned_at < :now
			""").param("now", Timestamps.now()).query(Integer.class).single();
		List<FactoryCount> byFactory = jdbc.sql("""
			select f.id, f.name, count(o.id) as count from orders o join factories f on f.id = o.factory_id
			where o.status not in ('delivered', 'cancelled') group by f.id, f.name order by count(o.id) desc, f.name
			""").query(FactoryCount.class).list();
		return new Orders(count, units, byStatus, overdue == null ? 0 : overdue, byFactory);
	}

	private List<Stock> products() {
		List<StockRow> rows = jdbc.sql("""
			select p.id, p.name, f.id as factory_id, f.name as factory, sum(s.quantity) as quantity
			from finished_product_storage_stocks s join finished_products p on p.id = s.finished_product_id
			join factories f on f.id = s.factory_id
			where s.quantity > 0 group by p.id, p.name, f.id, f.name
			""").query(StockRow.class).list();
		Map<Long, BigDecimal> sold = new LinkedHashMap<>();
		jdbc.sql("""
			select finished_product_id as id, abs(sum(case when movement_type = 'order_pick' then abs(quantity)
				else -abs(quantity) end)) as quantity
			from finished_product_stock_movements
			where movement_type in ('order_pick', 'order_return') and moved_at >= :since
			group by finished_product_id
			""").param("since", Timestamps.now().minusDays(SPEED_DAYS)).query(SpeedRow.class).list()
			.forEach(r -> sold.put(r.id(), r.quantity()));
		List<Stock> stocks = new ArrayList<>();
		for (Map.Entry<Long, List<StockRow>> product : group(rows).entrySet()) {
			List<StockRow> parts = product.getValue();
			BigDecimal total = parts.stream().map(StockRow::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
			BigDecimal daily = sold.containsKey(product.getKey())
				? sold.get(product.getKey()).divide(BigDecimal.valueOf(SPEED_DAYS), 1, RoundingMode.HALF_UP) : null;
			Integer daysLeft = daily == null || daily.signum() <= 0 ? null
				: total.divide(daily, 0, RoundingMode.DOWN).intValue();
			stocks.add(new Stock(product.getKey(), parts.getFirst().name(), total, parts(parts), daily, daysLeft,
				daysLeft != null && daysLeft < LOW_DAYS));
		}
		stocks.sort(Comparator.comparing((Stock s) -> !Boolean.TRUE.equals(s.low()))
			.thenComparing(Stock::total, Comparator.reverseOrder()));
		return stocks;
	}

	/** Son tanklardaki yag urun tipine gore, kg (litre kayitlar urunun yogunluguyla). */
	private List<Stock> bulk() {
		List<StockRow> rows = jdbc.sql("""
			select t.id, t.name, f.id as factory_id, f.name as factory,
				round(sum(case when m.unit = 'LITRE' then m.quantity * coalesce(p.default_density_kg_per_litre, 0.916)
					else m.quantity end), 1) as quantity
			from materials m join storage_units u on u.id = m.current_location_id
			join production_product_types t on t.id = m.production_product_type_id
			join production_products p on p.id = t.production_product_id
			join factories f on f.id = m.factory_id
			where m.status = 'active' and m.current_location_type = 'storage_unit' and u.kind = 'final'
				and m.quantity > 0
			group by t.id, t.name, f.id, f.name
			""").query(StockRow.class).list();
		List<Stock> stocks = new ArrayList<>();
		group(rows).forEach((id, parts) -> stocks.add(new Stock(id, parts.getFirst().name(),
			parts.stream().map(StockRow::quantity).reduce(BigDecimal.ZERO, BigDecimal::add), parts(parts), null, null,
			null)));
		stocks.sort(Comparator.comparing(Stock::total, Comparator.reverseOrder()));
		return stocks;
	}

	private List<Shop> shops() {
		return jdbc.sql("""
			select id, provider, name, status, last_order_sync_at, last_stock_sync_at, last_error, last_error_at
			from integration_connections where provider <> 'parasut' order by name, id
			""").query((rs, i) -> {
				LocalDateTime errorAt = rs.getObject("last_error_at", LocalDateTime.class);
				LocalDateTime order = rs.getObject("last_order_sync_at", LocalDateTime.class);
				LocalDateTime stock = rs.getObject("last_stock_sync_at", LocalDateTime.class);
				LocalDateTime lastOk = order == null ? stock : stock == null || order.isAfter(stock) ? order : stock;
				boolean failing = errorAt != null && (lastOk == null || errorAt.isAfter(lastOk));
				return new Shop(rs.getLong("id"), rs.getString("provider"), rs.getString("name"),
					rs.getString("status"), order, stock, failing ? rs.getString("last_error") : null,
					failing ? errorAt : null, failing);
			}).list();
	}

	private static Map<Long, List<StockRow>> group(List<StockRow> rows) {
		Map<Long, List<StockRow>> byId = new LinkedHashMap<>();
		rows.forEach(r -> byId.computeIfAbsent(r.id(), id -> new ArrayList<>()).add(r));
		return byId;
	}

	private static List<Part> parts(List<StockRow> rows) {
		return rows.stream().sorted(Comparator.comparing(StockRow::quantity).reversed())
			.map(r -> new Part(r.factoryId(), r.factory(), r.quantity())).toList();
	}

}
