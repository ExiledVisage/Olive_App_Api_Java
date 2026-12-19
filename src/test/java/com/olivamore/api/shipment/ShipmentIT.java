package com.olivamore.api.shipment;

import com.olivamore.api.inventory.MaterialDirectory;
import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiClient.Response;
import com.olivamore.api.support.ApiIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sevkiyat kaydi (docs/FACTORY_NETWORK.md 4): iki fabrika arasinda cikis ve kabul, firmaya ve firmadan sevkiyat,
 * yuk kaynaklari, tartim, fire siniri, hangi ucun neyi yapabildigi; dokmenin stok bagi ve izinin fabrika sinirini gecmesi. Demo: Anadolu Zeytin, Ayvalik (1) ve Akhisar (2).
 */
@ApiIntegrationTest
class ShipmentIT {

	private static final long AYVALIK = 1;
	private static final long AKHISAR = 2;
	private static final String ADMIN = "admin@anadoluzeytin.test";
	private static final String PLANNER = "planner@anadoluzeytin.test";

	private static final AtomicInteger CODES = new AtomicInteger();

	@LocalServerPort
	int port;

	@Autowired
	MaterialDirectory materials;

	@Autowired
	CompanyDirectory companies;

	@Autowired
	JdbcClient jdbc;

	/** Token'lar testler arasinda ortak: giris dakikada 5 ile sinirli. */
	private static Api admin;

	private Api ayvalik;
	private Api akhisar;

	@BeforeEach
	void setUp() {
		if (admin == null) {
			admin = Api.on(port).as(ADMIN);
		}
		ayvalik = admin.inFactory(AYVALIK);
		akhisar = admin.inFactory(AKHISAR);
		// sinir testi Ayvalik'in sinirini degistirir; Akhisar varsayilanda kalir
		Api.data(ayvalik.put("/api/shipment-limits", Map.of("loss_percent", 0.5, "loss_pieces", 0)));
	}

	@Test
	void betweenFactories() {
		JsonNode oil = source("bulk");
		BigDecimal stock = oil.get("available").decimalValue();
		Map<String, Object> body = toFactory(AKHISAR, List.of(bulk(oil, "10"), other("Numune", "3", "koli")));
		JsonNode created = Api.data(ayvalik.post("/api/shipments", body));
		long id = created.get("id").asLong();
		assertThat(created.get("number").asString()).matches("SVK-\\d{8}-\\d{3}");
		assertThat(created.get("status").asString()).isEqualTo("preparing");
		assertThat(created.get("direction").asString()).isEqualTo("outgoing");
		assertThat(created.get("lines").get(0).get("description")).isEqualTo(oil.get("description"));
		assertThat(created.get("lines").get(0).get("source_label")).isEqualTo(oil.get("source_label"));
		assertThat(created.get("loss_percent_limit").decimalValue()).isEqualByComparingTo("0.5");

		// alan fabrika gorur, degistiremez; yola cikmadan teslim alinmaz
		JsonNode incoming = Api.data(akhisar.get("/api/shipments/" + id));
		assertThat(incoming.get("direction").asString()).isEqualTo("incoming");
		assertThat(incoming.get("prepares_here").asBoolean()).isFalse();
		assertThat(incoming.get("receives_here").asBoolean()).isTrue();
		assertThat(incoming.get("lines")).hasSize(2);
		assertThat(akhisar.put("/api/shipments/" + id, body).status()).isEqualTo(422);
		assertThat(akhisar.post("/api/shipments/" + id + "/depart", Map.of()).status()).isEqualTo(422);
		assertThat(akhisar.post("/api/shipments/" + id + "/deliver", received(incoming, "10", "3")).status())
			.isEqualTo(422);

		assertThat(ayvalik.post("/api/shipments/" + id + "/depart", Map.of("gross_kg", 100, "tare_kg", 100)).status())
			.isEqualTo(422);
		assertThat(ayvalik.post("/api/shipments/" + id + "/depart", Map.of("gross_kg", 100)).status()).isEqualTo(422);
		JsonNode departed = Api.data(ayvalik.post("/api/shipments/" + id + "/depart",
			Map.of("gross_kg", 5010, "tare_kg", 5000)));
		assertThat(departed.get("status").asString()).isEqualTo("in_transit");
		assertThat(departed.get("departure").get("net_kg").decimalValue()).isEqualByComparingTo("10");
		assertThat(ayvalik.put("/api/shipments/" + id, body).status()).isEqualTo(422);
		assertThat(ayvalik.post("/api/shipments/" + id + "/cancel", Map.of()).status()).isEqualTo(422);
		assertThat(ayvalik.post("/api/shipments/" + id + "/deliver", received(incoming, "10", "3")).status())
			.isEqualTo(422);

		// fire siniri asilinca neden zorunlu
		long tank = tank(akhisar);
		Map<String, Object> short1 = received(incoming, "9", "3");
		Response noTank = akhisar.post("/api/shipments/" + id + "/deliver", short1);
		assertThat(noTank.status()).isEqualTo(422);
		assertThat(noTank.body()).contains("storage_unit_id");
		JsonNode receiving = Api.data(akhisar.get("/api/shipments/" + id + "/receiving"));
		assertThat(receiving).hasSize(1);
		assertThat(receiving.get(0).get("tanks").toString()).contains("\"id\":" + tank + ",");
		assertThat(receiving.get(0).get("attributes")).isEmpty();
		assertThat(Api.data(ayvalik.get("/api/shipments/" + id + "/receiving"))).isEmpty();
		intoTank(short1, 0, tank);
		Response refused = akhisar.post("/api/shipments/" + id + "/deliver", short1);
		assertThat(refused.status()).isEqualTo(422);
		assertThat(refused.body()).contains("Fire sınırı aşıldı");
		short1.put("reason", "Tankerin dibinde kaldı");
		short1.put("receiver_name", "Mehmet");
		JsonNode delivered = Api.data(akhisar.post("/api/shipments/" + id + "/deliver", short1));
		assertThat(delivered.get("status").asString()).isEqualTo("delivered");
		assertThat(delivered.get("is_discrepant").asBoolean()).isTrue();
		assertThat(delivered.get("lines").get(0).get("received_quantity").decimalValue()).isEqualByComparingTo("9");
		assertThat(akhisar.post("/api/shipments/" + id + "/deliver", short1).status()).isEqualTo(422);

		// gonderenden giden kadar duser, alanin tankina gelen kadar girer
		assertThat(available(oil.get("material_id").asLong())).isEqualByComparingTo(stock.subtract(BigDecimal.TEN));
		JsonNode line = delivered.get("lines").get(0);
		assertThat(line.get("target_label").asString()).startsWith("Tank SVK-T");
		JsonNode entry = history(akhisar, tank).get(0);
		assertThat(entry.get("direction").asString()).isEqualTo("in");
		assertThat(entry.get("source_type").asString()).isEqualTo("SHIPMENT");
		assertThat(entry.get("balance_after").decimalValue()).isEqualByComparingTo("9");
		JsonNode shipment = entry.get("shipment");
		assertThat(shipment.get("number")).isEqualTo(created.get("number"));
		assertThat(shipment.get("counterparty")).isEqualTo(created.get("from").get("name"));
		assertThat(shipment.get("sent_quantity").decimalValue()).isEqualByComparingTo("10");
		assertThat(shipment.get("received_quantity").decimalValue()).isEqualByComparingTo("9");
	}

	/** Gonderenin tankina giren partiler, alanin tankindan geriye dogru da bulunur; ileri iz alan tanka ulasir. */
	@Test
	void traceCrossesTheFactoryBorder() {
		JsonNode oil = source("bulk");
		long sourceMaterial = oil.get("material_id").asLong();
		long tank = tank(akhisar);
		long id = departed(toFactory(AKHISAR, List.of(bulk(oil, "4"))), Map.of());
		Map<String, Object> body = received(Api.data(akhisar.get("/api/shipments/" + id)), "4");
		intoTank(body, 0, tank);
		Api.data(akhisar.post("/api/shipments/" + id + "/deliver", body));
		long partner = Api.id(ayvalik.post("/api/partners", Map.of("name", "İz Gıda", "code", "IZ-S", "is_buyer", true)));
		Map<String, Object> sale = shipment(List.of(bulk(oil, "2")));
		sale.put("to_partner_id", partner);
		long sold = departed(sale, Map.of());

		JsonNode entry = history(akhisar, tank).get(0);
		long mix = entry.get("material_id").asLong();
		long arrived = entry.get("source_material_id").asLong();
		TenantContext.Company company = companies.findBySlug("anadoluzeytin").orElseThrow();
		Set<Long> origins = TenantContext.allFactories(company, () -> materials.originBatchIds(0, List.of(sourceMaterial)));
		assertThat(origins).isNotEmpty();
		assertThat(TenantContext.allFactories(company, () -> materials.originBatchIds(0, List.of(mix)))).isEqualTo(origins);

		JsonNode lineage = Api.data(akhisar.get("/api/materials/" + arrived + "/lineage"));
		JsonNode from = node(lineage, sourceMaterial);
		assertThat(from.get("factory_name").asString()).isEqualTo(Api.data(akhisar.get("/api/shipments/" + id))
			.get("from").get("name").asString());
		assertThat(node(lineage, arrived).get("factory_name").isNull()).isTrue();
		assertThat(node(lineage, arrived).get("shipment_number").asString()).startsWith("SVK-");
		assertThat(node(lineage, mix)).isNotNull();
		// obur fabrikanin materyali yalniz agacta gorunur
		assertThat(akhisar.get("/api/materials/" + sourceMaterial).status()).isEqualTo(404);
		assertThat(akhisar.get("/api/materials/" + sourceMaterial + "/lineage").status()).isEqualTo(404);

		JsonNode trace = Api.data(ayvalik.post("/api/quality/recalls", Map.of("kind", "recall", "source_type", "tank_material",
			"source_id", sourceMaterial, "reason", "Sevkiyat izi"))).get("trace");
		assertThat(trace.get("tanks").toString()).contains("\"material_id\":" + mix + ",");
		boolean partnerFound = false;
		for (JsonNode shipped : trace.get("shipments")) {
			partnerFound |= shipped.get("shipment_id").asLong() == sold && shipped.get("to_partner").asBoolean();
		}
		assertThat(partnerFound).isTrue();
	}

	/** Hazir urun raftan rafa, ambalaj lottan ayni numarali lota; yolda eksilen sise sirket stogundan da duser. */
	@Test
	void productsAndPackagingChangeFactories() {
		JsonNode shelf = source("product");
		long product = shelf.get("finished_product_id").asLong();
		long slot = shelf.get("slot_id").asLong();
		JsonNode lot = source("packaging");
		long lotId = lot.get("packaging_lot_id").asLong();
		JsonNode before = product(ayvalik, product);
		JsonNode lotBefore = Api.data(ayvalik.get("/api/packaging-lots/" + lotId));
		long item = lotBefore.get("packaging_item").get("id").asLong();
		int itemHere = itemStock(ayvalik, item);
		int itemThere = itemStock(akhisar, item);

		long id = departed(toFactory(AKHISAR, List.of(
			line("product", "3", Map.of("finished_product_id", product, "slot_id", slot)),
			line("packaging", "5", Map.of("packaging_lot_id", lotId)))), Map.of());

		// yolda: raftan dustu, sirketin stogu ayni, "rafa konmamis" gorunmez
		assertThat(onShelf(slot, product)).isEqualTo(shelf.get("available").asInt() - 3);
		JsonNode onTheWay = product(ayvalik, product);
		assertThat(onTheWay.get("total_stock")).isEqualTo(before.get("total_stock"));
		assertThat(onTheWay.get("unstored_stock")).isEqualTo(before.get("unstored_stock"));
		assertThat(itemStock(ayvalik, item)).isEqualTo(itemHere - 5);

		List<Long> slots = slots(akhisar, before.get("volume_litre").decimalValue());
		JsonNode receiving = Api.data(akhisar.get("/api/shipments/" + id + "/receiving"));
		assertThat(receiving.get(0).get("slots").toString()).contains("\"id\":" + slots.get(0) + ",");
		assertThat(receiving.get(1).get("needs_lot_code").asBoolean()).isFalse();
		JsonNode incoming = Api.data(akhisar.get("/api/shipments/" + id));
		Map<String, Object> body = received(incoming, "2", "5");
		body.put("reason", "Bir şişe kırık");
		lineOf(body, 0).put("placements", List.of(Map.of("slot_id", slots.get(0), "quantity", 1)));
		Response missing = akhisar.post("/api/shipments/" + id + "/deliver", body);
		assertThat(missing.status()).isEqualTo(422);
		assertThat(missing.body()).contains("lines.0.placements");
		lineOf(body, 0).put("placements", List.of(Map.of("slot_id", slots.get(0), "quantity", 1),
			Map.of("slot_id", slots.get(1), "quantity", 1)));
		JsonNode delivered = Api.data(akhisar.post("/api/shipments/" + id + "/deliver", body));
		assertThat(delivered.get("lines").get(0).get("target_label").asString()).contains("Sevkiyat deposu · R1");
		assertThat(delivered.get("lines").get(1).get("target_label").asString())
			.isEqualTo("Lot " + lotBefore.get("lot_code").asString());

		JsonNode after = product(akhisar, product);
		assertThat(after.get("total_stock").asInt()).isEqualTo(before.get("total_stock").asInt() - 1);
		assertThat(product(ayvalik, product).get("unstored_stock")).isEqualTo(before.get("unstored_stock"));
		assertThat(itemStock(akhisar, item)).isEqualTo(itemThere + 5);
		assertThat(itemStock(ayvalik, item)).isEqualTo(itemHere - 5);

		// hic gelmeyen: raf yazilsa da girmez, sirket stogundan duser
		long lost = departed(toFactory(AKHISAR, List.of(
			line("product", "1", Map.of("finished_product_id", product, "slot_id", slot)))), Map.of());
		Map<String, Object> nothing = received(Api.data(akhisar.get("/api/shipments/" + lost)), "0");
		nothing.put("reason", "Yolda kayboldu");
		lineOf(nothing, 0).put("placements", List.of(Map.of("slot_id", slots.get(0), "quantity", 1)));
		Api.data(akhisar.post("/api/shipments/" + lost + "/deliver", nothing));
		assertThat(product(akhisar, product).get("total_stock").asInt())
			.isEqualTo(before.get("total_stock").asInt() - 2);
		assertThat(product(akhisar, product).get("unstored_stock")).isEqualTo(before.get("unstored_stock"));

		// ayni lotun ikinci sevkiyati ayni lota eklenir
		long second = departed(toFactory(AKHISAR, List.of(line("packaging", "2", Map.of("packaging_lot_id", lotId)))),
			Map.of());
		Api.data(akhisar.post("/api/shipments/" + second + "/deliver",
			received(Api.data(akhisar.get("/api/shipments/" + second)), "2")));
		assertThat(itemStock(akhisar, item)).isEqualTo(itemThere + 7);
	}

	/** Firmaya giden sise stoktan hemen duser; firmadan gelende urun ve lot numarasi yazilir. */
	@Test
	void countedGoodsWithPartners() {
		long partner = Api.id(ayvalik.post("/api/partners", Map.of("name", "Sayılı Gıda", "code", "SAY-S", "is_buyer", true)));
		JsonNode shelf = source("product");
		long product = shelf.get("finished_product_id").asLong();
		int total = product(ayvalik, product).get("total_stock").asInt();
		Map<String, Object> sale = shipment(List.of(line("product", "2",
			Map.of("finished_product_id", product, "slot_id", shelf.get("slot_id").asLong()))));
		sale.put("to_partner_id", partner);
		long sold = departed(sale, Map.of());
		assertThat(product(ayvalik, product).get("total_stock").asInt()).isEqualTo(total - 2);
		Api.data(ayvalik.post("/api/shipments/" + sold + "/deliver",
			received(Api.data(ayvalik.get("/api/shipments/" + sold)), "2")));
		assertThat(product(ayvalik, product).get("total_stock").asInt()).isEqualTo(total - 2);

		long item = Api.data(ayvalik.get("/api/shipment-options")).get("packaging_items").get(0).get("id").asLong();
		int itemBefore = itemStock(ayvalik, item);
		assertThat(ayvalik.post("/api/shipments", Map.of("from_partner_id", partner, "lines",
			List.of(line("product", "1", Map.of("description", "Şişe"))))).body()).contains("lines.0.finished_product_id");
		JsonNode incoming = Api.data(ayvalik.post("/api/shipments", Map.of("from_partner_id", partner, "lines", List.of(
			line("product", "1", Map.of("finished_product_id", product)),
			line("packaging", "40", Map.of("packaging_item_id", item))))));
		String deliver = "/api/shipments/" + incoming.get("id").asLong() + "/deliver";
		List<Long> slots = slots(ayvalik, product(ayvalik, product).get("volume_litre").decimalValue());
		Map<String, Object> body = received(incoming, "1", "40");
		lineOf(body, 0).put("placements", List.of(Map.of("slot_id", slots.get(0), "quantity", 1)));
		assertThat(ayvalik.post(deliver, body).body()).contains("lines.1.lot_code");
		lineOf(body, 1).put("lot_code", "FIRMA-" + CODES.incrementAndGet());
		Api.data(ayvalik.post(deliver, body));
		assertThat(product(ayvalik, product).get("total_stock").asInt()).isEqualTo(total - 1);
		assertThat(itemStock(ayvalik, item)).isEqualTo(itemBefore + 40);
	}

	/** Dolumun siseleri baska fabrikanin rafina ve firmaya gittiyse geri cagirma ikisini de bulur. */
	@Test
	void recallFollowsBottlesOnTheRoad() {
		TenantContext.Company company = companies.findBySlug("anadoluzeytin").orElseThrow();
		Map<String, Object> bottles = TenantContext.allFactories(company, () -> jdbc.sql("""
			select m.finished_product_run_id as run, m.finished_product_storage_slot_id as slot,
				m.finished_product_id as product
			from finished_product_stock_movements m
			join finished_product_storage_slot_stocks k on k.finished_product_id = m.finished_product_id
				and k.finished_product_storage_slot_id = m.finished_product_storage_slot_id and k.quantity >= 2
			where m.movement_type = 'stock_in' and m.finished_product_run_id is not null and m.factory_id = 1
			order by m.moved_at desc, m.id desc limit 1
			""").query().singleRow());
		long product = ((Number) bottles.get("product")).longValue();
		long partner = Api.id(ayvalik.post("/api/partners", Map.of("name", "Son Alıcı", "code", "SON-S", "is_buyer", true)));
		long moved = departed(toFactory(AKHISAR, List.of(line("product", "1", Map.of("finished_product_id", product,
			"slot_id", bottles.get("slot"))))), Map.of());
		List<Long> slots = slots(akhisar, product(ayvalik, product).get("volume_litre").decimalValue());
		Map<String, Object> body = received(Api.data(akhisar.get("/api/shipments/" + moved)), "1");
		lineOf(body, 0).put("placements", List.of(Map.of("slot_id", slots.get(0), "quantity", 1)));
		Api.data(akhisar.post("/api/shipments/" + moved + "/deliver", body));
		Map<String, Object> onward = shipment(List.of(line("product", "1",
			Map.of("finished_product_id", product, "slot_id", slots.get(0)))));
		onward.put("to_partner_id", partner);
		long sold = Api.id(akhisar.post("/api/shipments", onward));
		Api.data(akhisar.post("/api/shipments/" + sold + "/depart", Map.of()));

		JsonNode trace = Api.data(ayvalik.post("/api/quality/recalls", Map.of("kind", "recall", "source_type", "run",
			"source_id", bottles.get("run"), "reason", "Şişe izi"))).get("trace");
		List<Long> found = trace.get("shipments").valueStream().map(line -> line.get("shipment_id").asLong()).toList();
		assertThat(found).contains(moved, sold);
	}

	/** Hazir siparis iki sevkiyatla parca parca gider; sonuncusu yola cikinca gonderildi, teslimde teslim edildi. */
	@Test
	void orderLeavesInPartsAndIsDelivered() {
		JsonNode shelf = source("product");
		long product = shelf.get("finished_product_id").asLong();
		JsonNode lot = source("packaging");
		long lotId = lot.get("packaging_lot_id").asLong();
		long item = Api.data(ayvalik.get("/api/packaging-lots/" + lotId)).get("packaging_item").get("id").asLong();
		int lots = itemStock(ayvalik, item);
		long customer = Api.id(ayvalik.post("/api/customers", Map.of("name", "Parça Alıcı", "phone", "0500")));
		long address = Api.id(ayvalik.post("/api/customers/" + customer + "/addresses",
			Map.of("label", "Merkez", "city", "İzmir", "full_address", "Liman 1")));
		JsonNode order = Api.data(ayvalik.post("/api/orders", Map.of("customer_id", customer, "delivery_address_id",
			address, "order_date", "2026-12-01", "items", List.of(
				Map.of("finished_product_id", product, "quantity", 3),
				Map.of("kind", "packaging", "packaging_item_id", item, "quantity", 4, "vat_rate", 20)))));
		long orderId = order.get("id").asLong();
		long bottles = order.get("items").get(0).get("id").asLong();
		long caps = order.get("items").get(1).get("id").asLong();
		Map<String, Object> first = shipment(List.of(
			line("product", "2", Map.of("order_item_id", bottles)),
			line("packaging", "4", Map.of("order_item_id", caps, "packaging_lot_id", lotId))));
		first.put("order_id", orderId);
		assertThat(ayvalik.post("/api/shipments", first).status()).isEqualTo(422);
		for (String status : List.of("confirmed", "stock_check", "ready")) {
			Api.data(ayvalik.patch("/api/orders/" + orderId + "/status", Map.of("status", status)));
		}
		JsonNode before = product(ayvalik, product);
		assertThat(before.get("awaiting_shipment_stock").asInt()).isGreaterThanOrEqualTo(3);

		// varis yazilmadan musterinin firmasi acilir; kalandan fazlasi yazilmaz
		long one = Api.id(ayvalik.post("/api/shipments", first));
		JsonNode created = Api.data(ayvalik.get("/api/shipments/" + one));
		assertThat(created.get("to").get("name").asString()).isEqualTo("Parça Alıcı");
		JsonNode plan = Api.data(ayvalik.get("/api/shipment-orders/" + orderId));
		assertThat(plan.get("customer_name").asString()).isEqualTo("Parça Alıcı");
		assertThat(source("packaging").get("packaging_item_id").isNull()).isFalse();
		assertThat(plan.get("partner_id").asLong()).isEqualTo(created.get("to").get("partner_id").asLong());
		assertThat(plan.get("lines").get(0).get("remaining").decimalValue()).isEqualByComparingTo("1");
		Map<String, Object> second = shipment(List.of(line("product", "2", Map.of("order_item_id", bottles))));
		second.put("order_id", orderId);
		assertThat(ayvalik.post("/api/shipments", second).body()).contains("lines.0.quantity");
		second.put("lines", List.of(line("product", "1", Map.of("order_item_id", bottles))));
		assertThat(ayvalik.patch("/api/orders/" + orderId + "/status", Map.of("status", "cancelled")).status())
			.isEqualTo(422);

		Api.data(ayvalik.post("/api/shipments/" + one + "/depart", Map.of()));
		JsonNode partly = Api.data(ayvalik.get("/api/orders/" + orderId));
		assertThat(partly.get("status").asString()).isEqualTo("ready");
		assertThat(partly.get("items").get(0).get("shipped_quantity").asInt()).isEqualTo(2);
		JsonNode half = product(ayvalik, product);
		assertThat(half.get("total_stock").asInt()).isEqualTo(before.get("total_stock").asInt() - 2);
		assertThat(half.get("awaiting_shipment_stock").asInt())
			.isEqualTo(before.get("awaiting_shipment_stock").asInt() - 2);
		assertThat(half.get("unstored_stock")).isEqualTo(before.get("unstored_stock"));
		assertThat(itemStock(ayvalik, item)).isEqualTo(lots - 4);
		assertThat(ayvalik.patch("/api/orders/" + orderId + "/status", Map.of("status", "shipped")).status())
			.isEqualTo(422);

		long two = departed(second, Map.of());
		assertThat(Api.data(ayvalik.get("/api/orders/" + orderId)).get("status").asString()).isEqualTo("shipped");
		assertThat(ids(ayvalik.get("/api/shipments?order_id=" + orderId))).containsExactlyInAnyOrder(one, two);
		Api.data(ayvalik.post("/api/shipments/" + one + "/deliver", received(created, "2", "4")));
		assertThat(Api.data(ayvalik.get("/api/orders/" + orderId)).get("status").asString()).isEqualTo("shipped");
		Api.data(ayvalik.post("/api/shipments/" + two + "/deliver",
			received(Api.data(ayvalik.get("/api/shipments/" + two)), "1")));
		JsonNode done = Api.data(ayvalik.get("/api/orders/" + orderId));
		assertThat(done.get("status").asString()).isEqualTo("delivered");
		assertThat(done.get("status_history")).hasSize(6);
	}

	private static JsonNode product(Api factory, long id) {
		return Api.data(factory.get("/api/finished-products/" + id));
	}

	private static int itemStock(Api factory, long item) {
		return Api.data(factory.get("/api/packaging-items/" + item)).get("current_stock").asInt();
	}

	private int onShelf(long slot, long product) {
		for (JsonNode source : Api.data(ayvalik.get("/api/shipment-sources?kind=product"))) {
			if (source.get("slot_id").asLong() == slot && source.get("finished_product_id").asLong() == product) {
				return source.get("available").asInt();
			}
		}
		return 0;
	}

	/** Iki rafli yeni depo. */
	private static List<Long> slots(Api factory, BigDecimal volume) {
		long storage = Api.id(factory.post("/api/finished-product-storages", Map.of("name", "Sevkiyat deposu")));
		return List.of("R1", "R2").stream().map(name -> Api.id(factory.post("/api/finished-product-storages/" + storage
			+ "/slots", Map.of("name", name, "volume_litre", volume, "max_quantity", 10)))).toList();
	}

	/** Yola cikista reddedilenler stogu degistirmez: zorunlu olcumu eksik materyal, sonradan karisan tank. */
	@Test
	void unmeasuredAndMixedTanksDoNotLeave() {
		long tank = Api.id(ayvalik.post("/api/storage-units", Map.of("name", "Karışık tank", "code",
			"SVK-T" + CODES.incrementAndGet(), "capacity", 50000, "capacity_unit", "KG",
			"allow_multiple_production_product_types", true)));
		long material = open(tank, 3);
		JsonNode created = Api.data(ayvalik.post("/api/shipments", toFactory(AKHISAR, List.of(line("bulk", "5",
			Map.of("material_id", material))))));
		String depart = "/api/shipments/" + created.get("id").asLong() + "/depart";

		acidityRequired(true);
		try {
			assertThat(ayvalik.post(depart, Map.of()).status()).isEqualTo(422);
		} finally {
			acidityRequired(false);
		}
		assertThat(available(material)).isEqualByComparingTo("100");

		open(tank, 4);
		Response mixed = ayvalik.post(depart, Map.of());
		assertThat(mixed.status()).as(mixed.body()).isEqualTo(422);
		assertThat(history(ayvalik, tank)).hasSize(2);
	}

	/** Zeytinyaginin asitligi (eslesme 4) zorunlu mu. */
	private void acidityRequired(boolean required) {
		int updated = TenantContext.allFactories(companies.findBySlug("anadoluzeytin").orElseThrow(), () -> jdbc
			.sql("update production_product_attribute_definitions set is_required = :required where id = 4")
			.param("required", required).update());
		assertThat(updated).isEqualTo(1);
	}

	private long open(long tank, long type) {
		return Api.data(ayvalik.post("/api/storage-movements/opening", Map.of("storage_unit_id", tank,
			"production_product_type_id", type, "quantity", 100, "unit", "KG"))).get("material_id").asLong();
	}

	@Test
	void limitsAndWeighingDecideTheWarning() {
		assertThat(ayvalik.put("/api/shipment-limits", Map.of("loss_percent", 101, "loss_pieces", 0)).status())
			.isEqualTo(422);
		Api.data(ayvalik.put("/api/shipment-limits", Map.of("loss_percent", 2, "loss_pieces", 1)));
		assertThat(Api.data(akhisar.get("/api/shipment-limits")).get("loss_percent").decimalValue())
			.isEqualByComparingTo("0.5");

		List<Map<String, Object>> lines = List.of(other("Kasa", "100", "KG"), other("Palet", "10", "adet"));
		long within = departed(toFactory(AKHISAR, lines), Map.of("gross_kg", 1100, "tare_kg", 1000));
		Map<String, Object> body = received(Api.data(akhisar.get("/api/shipments/" + within)), "98", "9");
		body.putAll(Map.of("gross_kg", 1098, "tare_kg", 1000));
		assertThat(Api.data(akhisar.post("/api/shipments/" + within + "/deliver", body)).get("is_discrepant")
			.asBoolean()).isFalse();

		// satirlar tam, tartim eksik: yine uyari
		long light = departed(toFactory(AKHISAR, lines), Map.of("gross_kg", 1100, "tare_kg", 1000));
		body = received(Api.data(akhisar.get("/api/shipments/" + light)), "100", "10");
		body.putAll(Map.of("gross_kg", 1090, "tare_kg", 1000));
		assertThat(akhisar.post("/api/shipments/" + light + "/deliver", body).body()).contains("tartım 10 KG");
		body.remove("lines");
		assertThat(akhisar.post("/api/shipments/" + light + "/deliver", body).status()).isEqualTo(422);
	}

	@Test
	void sourcesBelongToTheSender() {
		JsonNode oil = source("bulk");
		String tooMuch = oil.get("available").decimalValue().add(BigDecimal.ONE).toPlainString();
		assertThat(ayvalik.post("/api/shipments", toFactory(AKHISAR, List.of(bulk(oil, tooMuch)))).status())
			.isEqualTo(422);
		// ayni kaynak iki satirda: toplam sayilir
		String all = oil.get("available").decimalValue().toPlainString();
		assertThat(ayvalik.post("/api/shipments", toFactory(AKHISAR, List.of(bulk(oil, all), bulk(oil, "1")))).status())
			.isEqualTo(422);
		assertThat(akhisar.post("/api/shipments", toFactory(AYVALIK, List.of(bulk(oil, "1")))).status())
			.isEqualTo(422);
		assertThat(ayvalik.post("/api/shipments", toFactory(AYVALIK, List.of())).status()).isEqualTo(422);

		JsonNode product = source("product");
		Map<String, Object> cans = line("product", "2", Map.of("finished_product_id",
			product.get("finished_product_id").asLong(), "slot_id", product.get("slot_id").asLong()));
		JsonNode lot = source("packaging");
		Map<String, Object> caps = line("packaging", "5", Map.of("packaging_lot_id",
			lot.get("packaging_lot_id").asLong()));
		JsonNode mixed = Api.data(ayvalik.post("/api/shipments", toFactory(AKHISAR, List.of(cans, caps))));
		assertThat(mixed.get("line_count").asInt()).isEqualTo(2);
		assertThat(mixed.get("lines").get(1).get("unit").asString()).isEqualTo("ADET");
		caps.put("quantity", "1.5");
		assertThat(ayvalik.post("/api/shipments", toFactory(AKHISAR, List.of(caps))).status()).isEqualTo(422);
		assertThat(ayvalik.get("/api/shipment-sources?kind=other").status()).isEqualTo(422);
	}

	@Test
	void partnersOnEitherEnd() {
		long partner = Api.id(ayvalik.post("/api/partners", Map.of("name", "Ege Gıda", "code", "EGE-S",
			"is_buyer", true, "is_sender", true)));
		long site = Api.id(ayvalik.post("/api/partners/" + partner + "/sites", Map.of("name", "İzmir depo")));

		JsonNode options = Api.data(ayvalik.get("/api/shipment-options"));
		assertThat(options.get("factories")).hasSize(1);
		assertThat(options.get("factories").get(0).get("id").asLong()).isEqualTo(AKHISAR);
		assertThat(options.get("partners").toString()).contains("Ege Gıda", "İzmir depo");

		// firmaya: teslimi gonderen isaretler, obur fabrika gormez
		Map<String, Object> out = shipment(List.of(other("Numune", "1", "koli")));
		out.putAll(Map.of("to_partner_id", partner, "to_site_id", site));
		long outgoing = departed(out, Map.of());
		assertThat(akhisar.get("/api/shipments/" + outgoing).status()).isEqualTo(404);
		JsonNode sent = Api.data(ayvalik.get("/api/shipments/" + outgoing));
		assertThat(sent.get("to").get("site_name").asString()).isEqualTo("İzmir depo");
		assertThat(Api.data(ayvalik.post("/api/shipments/" + outgoing + "/deliver", received(sent, "1")))
			.get("status").asString()).isEqualTo("delivered");

		// firmadan: kaynak yok, dokmede urun tipi zorunlu; yola cikisi gorulmeden teslim alinir, ozellikler teslimde
		JsonNode type = options.get("product_types").get(0);
		for (JsonNode candidate : options.get("product_types")) {
			if (candidate.get("name").asString().contains("Zeytinyağı")) {
				type = candidate;
			}
		}
		Map<String, Object> in = new HashMap<>(Map.of("from_partner_id", partner, "lines",
			List.of(line("bulk", "500", Map.of("production_product_type_id", type.get("id").asLong())))));
		JsonNode incoming = Api.data(ayvalik.post("/api/shipments", in));
		assertThat(incoming.get("direction").asString()).isEqualTo("incoming");
		assertThat(incoming.get("to").get("factory_id").asLong()).isEqualTo(AYVALIK);
		assertThat(incoming.get("lines").get(0).get("description")).isEqualTo(type.get("name"));
		assertThat(incoming.get("lines").get(0).get("unit")).isEqualTo(type.get("unit"));
		String deliver = "/api/shipments/" + incoming.get("id").asLong();
		JsonNode acidity = null;
		for (JsonNode field : Api.data(ayvalik.get(deliver + "/receiving")).get(0).get("attributes")) {
			acidity = field.get("label").asString().equals("Asitlik") ? field : acidity;
		}
		assertThat(acidity).isNotNull();
		long tank = tank(ayvalik);
		Map<String, Object> arrival = received(incoming, "500");
		intoTank(arrival, 0, tank);
		lineOf(arrival, 0).put("attribute_values", List.of(Map.of("production_product_attribute_definition_id",
			acidity.get("id").asLong(), "value_decimal", 0.6)));
		Api.data(ayvalik.post(deliver + "/deliver", arrival));
		JsonNode entry = history(ayvalik, tank).get(0);
		assertThat(entry.get("shipment").get("counterparty").asString()).isEqualTo("Ege Gıda");
		assertThat(entry.get("mix_after").get(0).get("value").decimalValue()).isEqualByComparingTo("0.6");

		// baglanan gelis yolu tank defterinde ve soy agacinda isaretli
		assertThat(entry.get("shipment").get("has_origin").asBoolean()).isFalse();
		String url = Api.data(ayvalik.put("/api/shipments/" + outgoing + "/share", Map.of())).get("url").asString();
		Api.data(ayvalik.put(deliver + "/origin", Map.of("url", url)));
		assertThat(history(ayvalik, tank).get(0).get("shipment").get("has_origin").asBoolean()).isTrue();
		long arrived = entry.get("source_material_id").asLong();
		assertThat(node(Api.data(ayvalik.get("/api/materials/" + arrived + "/lineage")), arrived)
			.get("origin_shipment_id").asLong()).isEqualTo(incoming.get("id").asLong());
		in.put("lines", List.of(line("bulk", "500", Map.of())));
		assertThat(ayvalik.post("/api/shipments", in).status()).isEqualTo(422);

		// kullanilan firma ve tesis silinmez (baska fabrikadan bakarken de)
		assertThat(akhisar.delete("/api/partners/" + partner + "/sites/" + site).status()).isEqualTo(422);
		assertThat(akhisar.delete("/api/partners/" + partner).status()).isEqualTo(422);
	}

	@Test
	void vehicleAndDriver() {
		long type = Api.data(ayvalik.get("/api/vehicle-types")).get(0).get("id").asLong();
		long vehicle = Api.id(ayvalik.post("/api/vehicles", Map.of("plate", "35 SVK 01", "vehicle_type_id", type,
			"owner_type", "company")));
		Map<String, Object> body = toFactory(AKHISAR, List.of(other("Parça", "1", "adet")));
		body.remove("vehicle_plate");
		body.remove("driver_name");
		long bare = Api.id(ayvalik.post("/api/shipments", body));
		assertThat(ayvalik.post("/api/shipments/" + bare + "/depart", Map.of()).status()).isEqualTo(422);
		body.put("vehicle_id", vehicle);
		JsonNode updated = Api.data(ayvalik.put("/api/shipments/" + bare, body));
		assertThat(updated.get("vehicle_plate").asString()).isEqualTo("35 SVK 01");
		assertThat(updated.get("driver").isNull()).isTrue();
		assertThat(ayvalik.post("/api/shipments/" + bare + "/depart", Map.of()).status()).isEqualTo(422);

		// sofor kabin QR'ini okutunca yola cikarken kendiliginden yazilir
		String code = Api.data(ayvalik.get("/api/vehicles/" + vehicle + "/qr")).get("code").asString();
		Api.data(ayvalik.post("/api/me/vehicle/board", Map.of("code", code)));
		JsonNode departed = Api.data(ayvalik.post("/api/shipments/" + bare + "/depart", Map.of()));
		assertThat(departed.get("driver").get("user_id").isNull()).isFalse();

		// formun soforleri: hesapli olan bindigi aracla, hesapsiz olan son seferindeki bilgilerle gelir
		long userId = departed.get("driver").get("user_id").asLong();
		Map<String, Object> guest = toFactory(AKHISAR, List.of(other("Parça", "1", "adet")));
		guest.putAll(Map.of("driver_name", "Misafir Şoför", "driver_phone", "0555 111 22 33", "vehicle_plate",
			"35 MSF 35", "carrier_name", "Ege Nakliye"));
		Api.data(ayvalik.post("/api/shipments", guest));
		guest.put("driver_name", "misafir Şoför");
		guest.remove("driver_phone");
		Api.data(ayvalik.post("/api/shipments", guest));
		List<JsonNode> guests = new ArrayList<>();
		JsonNode account = null;
		for (JsonNode driver : Api.data(ayvalik.get("/api/shipment-options")).get("drivers")) {
			if (driver.get("name").asString().equalsIgnoreCase("misafir şoför")) {
				guests.add(driver);
			}
			account = driver.get("user_id").asLong(0) == userId ? driver : account;
		}
		assertThat(account.get("vehicle_id").asLong()).isEqualTo(vehicle);
		assertThat(guests).hasSize(1);
		assertThat(guests.getFirst().get("user_id").isNull()).isTrue();
		assertThat(guests.getFirst().get("phone").asString()).isEqualTo("0555 111 22 33");
		assertThat(guests.getFirst().get("vehicle_plate").asString()).isEqualTo("35 MSF 35");
		assertThat(guests.getFirst().get("carrier_name").asString()).isEqualTo("Ege Nakliye");
	}

	@Test
	void listAndPermissions() {
		long first = Api.id(ayvalik.post("/api/shipments", toFactory(AKHISAR, List.of())));
		long second = Api.id(akhisar.post("/api/shipments", toFactory(AYVALIK, List.of())));
		assertThat(ids(ayvalik.get("/api/shipments?direction=outgoing"))).contains(first).doesNotContain(second);
		assertThat(ids(ayvalik.get("/api/shipments?direction=incoming"))).contains(second).doesNotContain(first);
		assertThat(ayvalik.post("/api/shipments/" + first + "/depart", Map.of()).status()).isEqualTo(422);
		Api.data(ayvalik.post("/api/shipments/" + first + "/cancel", Map.of()));
		assertThat(ids(ayvalik.get("/api/shipments?status=open"))).contains(second).doesNotContain(first);
		assertThat(ids(ayvalik.get("/api/shipments?status=cancelled&search=34%20tst"))).contains(first);
		assertThat(ids(ayvalik.get("/api/shipments?status=preparing,cancelled"))).contains(first, second);
		assertThat(ids(ayvalik.get("/api/shipments?status=delivered,cancelled"))).contains(first)
			.doesNotContain(second);
		assertThat(ayvalik.get("/api/shipments?status=nope").status()).isEqualTo(422);
		assertThat(ayvalik.get("/api/shipments?status=preparing,nope").status()).isEqualTo(422);

		Api planner = ayvalik.as(PLANNER);
		assertThat(planner.get("/api/shipments").status()).isEqualTo(403);
		assertThat(planner.get("/api/shipment-options").status()).isEqualTo(403);
		assertThat(planner.post("/api/shipments", toFactory(AKHISAR, List.of())).status()).isEqualTo(403);
	}

	/** Gelis yolu: yalniz secilenler gorunur; alan sirket QR'i kendi sevkiyatina baglar, gonderen kapatinca biter. */
	@Test
	void originIsSharedByQr() {
		long partner = Api.id(ayvalik.post("/api/partners", Map.of("name", "Gizli Alıcı", "code", "GIZ-"
			+ CODES.incrementAndGet(), "is_buyer", true)));
		JsonNode oil = source("bulk");
		JsonNode shelf = source("product");
		Map<String, Object> sale = shipment(List.of(bulk(oil, "10"), line("product", "2", Map.of("finished_product_id",
			shelf.get("finished_product_id").asLong(), "slot_id", shelf.get("slot_id").asLong()))));
		sale.put("to_partner_id", partner);
		long id = Api.id(ayvalik.post("/api/shipments", sale));
		String share = "/api/shipments/" + id + "/share";
		assertThat(ayvalik.get(share).status()).isEqualTo(422);
		Api.data(ayvalik.post("/api/shipments/" + id + "/depart", Map.of()));
		JsonNode closed = Api.data(ayvalik.get(share));
		assertThat(closed.get("url").isNull()).isTrue();
		assertThat(closed.get("measurements").asBoolean()).isTrue();
		assertThat(closed.get("suppliers").asBoolean()).isFalse();
		assertThat(ayvalik.as(PLANNER).get(share).status()).isEqualTo(403);

		String url = Api.data(ayvalik.put(share, Map.of("measurements", true, "harvest", true))).get("url").asString();
		String path = url.substring(url.indexOf("/api/"));
		String page = ayvalik.as(null).get(path).body();
		assertThat(page).contains("Anadolu", oil.get("description").asString(), "Dolum #", "Çeşit", "Hasat dönemi")
			.doesNotContain("Geldiği yer", "İşlem adımları", "Gizli Alıcı", "Çıktığı yer", "34 TST 1");
		// QR ayni kalir, gorunen artar
		assertThat(Api.data(ayvalik.put(share, Map.of("suppliers", true, "steps", true))).get("url").asString())
			.isEqualTo(url);
		assertThat(ayvalik.as(null).get(path).body()).contains("Geldiği yer", "İşlem adımları", "Çıktığı yer")
			.doesNotContain("Çeşit", "Hasat dönemi", "Gizli Alıcı");

		// OleOS kullanan alici: baska sirket
		Api buyer = admin.as(Api.ADMIN).inFactory(null);
		long seller = Api.id(buyer.post("/api/partners", Map.of("name", "Anadolu", "code", "ANA-"
			+ CODES.incrementAndGet(), "is_sender", true)));
		JsonNode incoming = Api.data(buyer.post("/api/shipments", Map.of("from_partner_id", seller, "lines",
			List.of(other("Dökme yağ", "10", "KG")))));
		String origin = "/api/shipments/" + incoming.get("id").asLong() + "/origin";
		assertThat(incoming.get("has_origin").asBoolean()).isFalse();
		assertThat(buyer.get(origin).status()).isEqualTo(422);
		assertThat(buyer.put(origin, Map.of("url", "http://baska.test/x")).status()).isEqualTo(422);
		assertThat(buyer.put(origin, Map.of("url", url + "x")).status()).isEqualTo(422);
		assertThat(Api.data(buyer.put(origin, Map.of("url", url))).get("has_origin").asBoolean()).isTrue();
		JsonNode read = Api.data(buyer.get(origin));
		assertThat(read.get("company").asString()).startsWith("Anadolu");
		assertThat(read.get("items")).hasSize(2);
		assertThat(read.get("items").get(0).get("places")).isNotEmpty();
		// giden sevkiyata baglanmaz
		assertThat(ayvalik.put("/api/shipments/" + id + "/origin", Map.of("url", url)).status()).isEqualTo(422);

		assertThat(ayvalik.delete(share).status()).isEqualTo(204);
		assertThat(ayvalik.as(null).get(path).status()).isEqualTo(404);
		assertThat(buyer.get(origin).body()).contains("kapatmış");
		assertThat(Api.data(buyer.delete(origin)).get("has_origin").asBoolean()).isFalse();
	}

	private long departed(Map<String, Object> body, Map<String, Object> weighing) {
		long id = Api.id(ayvalik.post("/api/shipments", body));
		Api.data(ayvalik.post("/api/shipments/" + id + "/depart", weighing));
		return id;
	}

	private BigDecimal available(long materialId) {
		for (JsonNode source : Api.data(ayvalik.get("/api/shipment-sources?kind=bulk"))) {
			if (source.get("material_id").asLong() == materialId) {
				return source.get("available").decimalValue();
			}
		}
		return BigDecimal.ZERO;
	}

	private static long tank(Api factory) {
		return Api.id(factory.post("/api/storage-units", Map.of("name", "Sevkiyat tankı", "code",
			"SVK-T" + CODES.incrementAndGet(), "capacity", 50000, "capacity_unit", "KG")));
	}

	private static JsonNode history(Api factory, long tank) {
		return factory.get("/api/storage-units/" + tank + "/movement-history").json().get("content");
	}

	private static JsonNode node(JsonNode lineage, long materialId) {
		for (JsonNode node : lineage.get("nodes")) {
			if (node.get("key").asString().equals("material:" + materialId)) {
				return node;
			}
		}
		throw new AssertionError("Agacta yok: " + materialId + " " + lineage);
	}

	private static void intoTank(Map<String, Object> delivery, int line, long tank) {
		lineOf(delivery, line).put("storage_unit_id", tank);
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> lineOf(Map<String, Object> delivery, int line) {
		return ((List<Map<String, Object>>) delivery.get("lines")).get(line);
	}

	private JsonNode source(String kind) {
		JsonNode sources = Api.data(ayvalik.get("/api/shipment-sources?kind=" + kind));
		for (JsonNode source : sources) {
			if (source.get("available").decimalValue().compareTo(BigDecimal.TEN) >= 0) {
				return source;
			}
		}
		throw new AssertionError("Demo veride " + kind + " kaynagi yok");
	}

	private static Map<String, Object> toFactory(long factoryId, List<Map<String, Object>> lines) {
		Map<String, Object> body = shipment(lines);
		body.put("to_factory_id", factoryId);
		return body;
	}

	private static Map<String, Object> shipment(List<Map<String, Object>> lines) {
		return new HashMap<>(Map.of("vehicle_plate", "34 tst 1", "driver_name", "Ali", "lines", lines));
	}

	private static Map<String, Object> bulk(JsonNode source, String quantity) {
		return line("bulk", quantity, Map.of("material_id", source.get("material_id").asLong()));
	}

	private static Map<String, Object> other(String description, String quantity, String unit) {
		return line("other", quantity, Map.of("description", description, "unit", unit));
	}

	private static Map<String, Object> line(String kind, String quantity, Map<String, Object> extra) {
		Map<String, Object> line = new HashMap<>(extra);
		line.put("kind", kind);
		line.put("quantity", quantity);
		return line;
	}

	private static Map<String, Object> received(JsonNode shipment, String... quantities) {
		List<Map<String, Object>> lines = new ArrayList<>();
		for (int i = 0; i < quantities.length; i++) {
			lines.add(new HashMap<>(Map.of("id", shipment.get("lines").get(i).get("id").asLong(),
				"received_quantity", quantities[i])));
		}
		return new HashMap<>(Map.of("lines", lines));
	}

	private static List<Long> ids(Response response) {
		List<Long> ids = new ArrayList<>();
		Api.data(response).forEach(row -> ids.add(row.get("id").asLong()));
		return ids;
	}

}
