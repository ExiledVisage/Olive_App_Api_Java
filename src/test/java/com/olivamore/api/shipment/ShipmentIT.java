package com.olivamore.api.shipment;

import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiClient.Response;
import com.olivamore.api.support.ApiIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sevkiyat kaydi (docs/FACTORY_NETWORK.md 4): iki fabrika arasinda cikis ve kabul, firmaya ve firmadan sevkiyat,
 * yuk kaynaklari, tartim, fire siniri, hangi ucun neyi yapabildigi. Demo: Anadolu Zeytin, Ayvalik (1) ve Akhisar (2).
 */
@ApiIntegrationTest
class ShipmentIT {

	private static final long AYVALIK = 1;
	private static final long AKHISAR = 2;
	private static final String ADMIN = "admin@anadoluzeytin.test";
	private static final String PLANNER = "planner@anadoluzeytin.test";

	@LocalServerPort
	int port;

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
		Map<String, Object> short1 = received(incoming, "9", "3");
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

		// stok bu asamada degismez
		assertThat(source("bulk").get("available").decimalValue()).isEqualByComparingTo(stock);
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

		// firmadan: kaynak yok, aciklama zorunlu; yola cikisi gorulmeden teslim alinir
		Map<String, Object> in = new HashMap<>(Map.of("from_partner_id", partner, "lines",
			List.of(line("bulk", "500", Map.of("description", "Ham yağ", "unit", "KG")))));
		JsonNode incoming = Api.data(ayvalik.post("/api/shipments", in));
		assertThat(incoming.get("direction").asString()).isEqualTo("incoming");
		assertThat(incoming.get("to").get("factory_id").asLong()).isEqualTo(AYVALIK);
		Api.data(ayvalik.post("/api/shipments/" + incoming.get("id").asLong() + "/deliver", received(incoming, "500")));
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
		assertThat(ayvalik.get("/api/shipments?status=nope").status()).isEqualTo(422);

		Api planner = ayvalik.as(PLANNER);
		assertThat(planner.get("/api/shipments").status()).isEqualTo(403);
		assertThat(planner.get("/api/shipment-options").status()).isEqualTo(403);
		assertThat(planner.post("/api/shipments", toFactory(AKHISAR, List.of())).status()).isEqualTo(403);
	}

	private long departed(Map<String, Object> body, Map<String, Object> weighing) {
		long id = Api.id(ayvalik.post("/api/shipments", body));
		Api.data(ayvalik.post("/api/shipments/" + id + "/depart", weighing));
		return id;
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
			lines.add(Map.of("id", shipment.get("lines").get(i).get("id").asLong(), "received_quantity",
				quantities[i]));
		}
		return new HashMap<>(Map.of("lines", lines));
	}

	private static List<Long> ids(Response response) {
		List<Long> ids = new ArrayList<>();
		Api.data(response).forEach(row -> ids.add(row.get("id").asLong()));
		return ids;
	}

}
