package com.olivamore.api.sales;

import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiClient.Response;
import com.olivamore.api.support.ApiIntegrationTest;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.olivamore.api.support.Api.data;
import static com.olivamore.api.support.Api.id;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Siparis kurallari: durum gecisleri (draft -> confirmed -> stock_check -> ready -> shipped), hazirlikta raftan
 * toplama, sevkten sonra kilit, teslimat adresinin sahibi, silme ve yetki.
 * Demo veri: urun 1 raflarda stoklu, urun 19 raflarda yok; musteri 1 ve 2'nin adresleri.
 */
@ApiIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OrderRulesIT {

	private static final int STOCKED = 1;
	private static final int NOT_ON_SHELVES = 19;

	@LocalServerPort
	int port;

	@Autowired
	JdbcTemplate jdbc;

	Api api;

	@BeforeAll
	void setUp() {
		api = Api.on(port);
	}

	@Test
	void statusCannotSkipSteps() {
		long order = order(1, STOCKED, 2);

		Response r = status(order, "ready");

		assertRule(r, "'draft' durumundan 'ready' durumuna geçiş yapılamaz.");
	}

	@Test
	void readyPicksFromShelvesAndShippingLocksTheOrder() {
		long order = order(1, STOCKED, 4);
		advance(order, "confirmed", "stock_check");

		Response ready = api.patch("/api/orders/" + order + "/status", Map.of("status", "ready", "picks", List.of()));

		assertThat(ready.status()).as(ready.body()).isEqualTo(200);
		assertThat(jdbc.queryForObject("select coalesce(sum(quantity), 0) from finished_product_stock_movements"
			+ " where order_id = ? and movement_type = 'order_pick'", Long.class, order)).isEqualTo(4);
		assertThat(data(status(order, "shipped")).get("allowed_transitions").isEmpty()).isTrue();
		assertRule(api.patch("/api/orders/" + order, Map.of("note", "x")), "Sipariş 'shipped' durumundayken düzenlenemez.");
		assertRule(status(order, "cancelled"), "'shipped' durumundan 'cancelled' durumuna geçiş yapılamaz.");
	}

	/** Dokme ve ambalaj kalemi: KDV yazilir, faturaya girer, elle "gonderildi" yapilamaz. */
	@Test
	void bulkAndPackagingAreOrderedAndInvoiced() {
		long type = jdbc.queryForObject("select id from production_product_types order by id limit 1", Long.class);
		long item = jdbc.queryForObject("select id from packaging_items order by id limit 1", Long.class);
		Map<String, Object> bulk = Map.of("kind", "bulk", "production_product_type_id", type, "quantity", 12.5,
			"unit_price", 100, "vat_rate", 1);
		Map<String, Object> caps = Map.of("kind", "packaging", "packaging_item_id", item, "quantity", 10,
			"unit_price", 2, "vat_rate", 20);

		var options = data(api.get("/api/order-item-options"));
		assertThat(options.get("product_types").toString()).contains("\"id\":" + type + ",");
		assertThat(options.get("packaging_items")).isNotEmpty();

		Response missingRate = api.post("/api/orders", body(1, address(1), List.of(
			Map.of("kind", "bulk", "production_product_type_id", type, "quantity", 5),
			Map.of("kind", "packaging", "packaging_item_id", item, "quantity", 1.5, "vat_rate", 20),
			Map.of("kind", "bulk", "quantity", 5, "vat_rate", 1))));
		assertThat(missingRate.status()).isEqualTo(422);
		assertThat(missingRate.body()).contains("items.0.vat_rate", "items.1.quantity",
			"items.2.production_product_type_id");

		var created = data(api.post("/api/orders", body(1, address(1), List.of(bulk, caps))));
		assertThat(created.get("is_sale").asBoolean()).isTrue();
		assertThat(created.get("total").decimalValue()).isEqualByComparingTo("1270");
		assertThat(created.get("items").get(0).get("quantity").decimalValue()).isEqualByComparingTo("12.5");
		assertThat(created.get("items").get(0).get("shipped_quantity").asInt()).isZero();
		long order = created.get("id").asLong();
		advance(order, "confirmed", "stock_check");
		assertThat(data(api.get("/api/orders/" + order + "/stock-check")).get("items")).isEmpty();
		advance(order, "ready");
		assertRule(status(order, "shipped"),
			"Siparişte dökme ya da ambalaj var; gönderildi yapmak için sevkiyat açın.");
		var invoice = data(api.post("/api/orders/" + order + "/invoice", Map.of()));
		assertThat(invoice.get("gross_total").decimalValue()).isEqualByComparingTo("1270");
		assertThat(invoice.get("lines").get(0).get("quantity").decimalValue()).isEqualByComparingTo("12.5");
	}

	/** Satis olmayan siparis: neden zorunlu, fiyat yazilmaz, fatura kesilmez. */
	@Test
	void freeOrdersHaveAReasonAndNoInvoice() {
		Map<String, Object> body = new HashMap<>(body(1, address(1), STOCKED, 1));
		body.put("is_sale", false);
		assertThat(api.post("/api/orders", body).body()).contains("no_sale_reason");
		body.put("no_sale_reason", "Numune");
		var created = data(api.post("/api/orders", body));
		assertThat(created.get("is_sale").asBoolean()).isFalse();
		assertThat(created.get("items").get(0).get("unit_price").isNull()).isTrue();
		long order = created.get("id").asLong();

		assertThat(api.patch("/api/orders/" + order, Map.of("is_sale", true)).body()).contains("items");
		advance(order, "confirmed");
		assertRule(api.post("/api/orders/" + order + "/invoice", Map.of()),
			"Bu sipariş satış değil (bedelsiz gönderim); fatura kesilmez.");
	}

	@Test
	void readyNeedsEnoughStockOnShelves() {
		long order = order(2, NOT_ON_SHELVES, 1);
		advance(order, "confirmed", "stock_check");

		Response r = status(order, "ready");

		assertThat(r.status()).isEqualTo(422);
		assertThat(r.json().get("detail").asString())
			.startsWith("Portakallı Zeytinyağı 500ml için raflarda yeterli adet yok: 1 adet eksik.");
		assertThat(status(order, "in_production").status()).isEqualTo(200);
	}

	@Test
	void deliveryAddressMustBelongToTheCustomer() {
		Response r = api.post("/api/orders", body(1, address(2), STOCKED, 1));

		assertRule(r, "Teslimat adresi bu müşteriye ait değil.");
	}

	@Test
	void onlyADraftOrderCanBeDeleted() {
		long draft = order(1, STOCKED, 1);
		long confirmed = order(1, STOCKED, 1);
		advance(confirmed, "confirmed");

		assertRule(api.delete("/api/orders/" + confirmed), "Sadece taslak (draft) durumdaki siparişler silinebilir.");
		assertThat(api.delete("/api/orders/" + draft).status()).isEqualTo(200);
		assertThat(api.get("/api/orders/" + draft).status()).isEqualTo(404);
	}

	@Test
	void operatorCannotCreateAnOrder() {
		Response r = api.as("operator1@olivamore.test").post("/api/orders", body(1, address(1), STOCKED, 1));

		assertThat(r.status()).isEqualTo(403);
	}

	// ---- yardimcilar -------------------------------------------------------

	private long order(long customer, int product, int quantity) {
		Response r = api.post("/api/orders", body(customer, address(customer), product, quantity));
		assertThat(r.status()).as(r.body()).isEqualTo(201);
		return id(r);
	}

	private static Map<String, Object> body(long customer, long address, int product, int quantity) {
		return body(customer, address, List.of(Map.of("finished_product_id", product, "quantity", quantity)));
	}

	private static Map<String, Object> body(long customer, long address, List<Map<String, Object>> items) {
		return Map.of("customer_id", customer, "delivery_address_id", address, "order_date", "2026-11-07",
			"items", items);
	}

	private long address(long customer) {
		return jdbc.queryForObject("select id from customer_addresses where customer_id = ? order by id limit 1",
			Long.class, customer);
	}

	private void advance(long order, String... statuses) {
		for (String s : statuses) {
			Response r = status(order, s);
			assertThat(r.status()).as(s + ": " + r.body()).isEqualTo(200);
		}
	}

	private Response status(long order, String status) {
		return api.patch("/api/orders/" + order + "/status", Map.of("status", status));
	}

	private static void assertRule(Response r, String detail) {
		assertThat(r.status()).as(r.body()).isEqualTo(422);
		assertThat(r.json().get("detail").asString()).isEqualTo(detail);
	}

}
