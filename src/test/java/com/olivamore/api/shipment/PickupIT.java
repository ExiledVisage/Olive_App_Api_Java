package com.olivamore.api.shipment;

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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Zeytin toplama seferi (docs/FACTORY_NETWORK.md 7): duraklar {@code on_road} parti acar, varis tartimiyla uretime
 * girer; alinmayan duragin partisi silinir; toplam tartim duraklara bolunur; "hepsi gelince" seferde partiler birlikte
 * acilir. Demo: Anadolu Zeytin, sofor planlamaci.
 */
@ApiIntegrationTest
class PickupIT {

	private static final long AYVALIK = 1;
	private static final String PLANNER = "planner@anadoluzeytin.test";
	private static final AtomicInteger CODES = new AtomicInteger();

	private record Olive(long lineId, long typeId) {
	}

	private static Api admin;
	private static Api planner;

	@LocalServerPort
	int port;

	@Autowired
	CompanyDirectory companies;

	@Autowired
	JdbcClient jdbc;

	private Api ayvalik;
	private Api driver;
	private long driverId;
	private Olive olive;

	@BeforeEach
	void setUp() {
		if (admin == null) {
			admin = Api.on(port).as("admin@anadoluzeytin.test");
			planner = admin.as(PLANNER);
		}
		ayvalik = admin.inFactory(AYVALIK);
		driver = planner.inFactory(AYVALIK);
		asOwner(() -> jdbc.sql("""
			insert into role_permissions (role_id, permission_id) select r.id, p.id from roles r, permissions p
			where r.name = 'planner' and p.name = 'shipment.drive' on conflict do nothing
			""").update());
		driverId = asOwner(() -> jdbc.sql("select id from users where email = :email").param("email", PLANNER)
			.query(Long.class).single());
		olive = asOwner(() -> jdbc.sql("""
			select b.production_line_id as line_id, i.production_product_type_id as type_id
			from production_batches b join production_batch_input_production_product_types i
				on i.production_batch_id = b.id
			where b.factory_id = :factory and b.parent_batch_id is null order by b.id limit 1
			""").param("factory", AYVALIK).query(Olive.class).single());
	}

	@Test
	void stopsBecomeDeliveriesAsTheyAreWeighed() {
		JsonNode pickup = Api.data(ayvalik.post("/api/pickups", body(stop(supplier(), 1000), stop(supplier(), 500),
			stop(supplier(), null))));
		long id = pickup.get("id").asLong();
		String number = pickup.get("number").asString();
		assertThat(number).startsWith("TPL-");
		assertThat(pickup.get("from").get("name").asString()).isEqualTo("Zeytin toplama");
		JsonNode stops = stops(pickup);
		assertThat(stops.get(0).get("batch_code").asString()).isEqualTo(number + "-1");
		long first = stops.get(0).get("batch_id").asLong();
		long second = stops.get(1).get("batch_id").asLong();
		long third = stops.get(2).get("batch_id").asLong();

		// yoldaki parti: varisi ve kilosu yok, asama yurumez, silinmez; sevkiyat listesinde gorunmez
		JsonNode onRoad = batch(first);
		assertThat(onRoad.get("status").asString()).isEqualTo("on_road");
		assertThat(onRoad.get("received_at").isNull()).isTrue();
		long process = onRoad.get("processes").get(0).get("id").asLong();
		assertRefused(ayvalik.patch("/api/batch-processes/" + process, Map.of("status", "in_progress")), "yolda");
		assertRefused(ayvalik.patch("/api/production-batches/" + first, Map.of("status", "pending")), "yolda");
		assertRefused(ayvalik.post("/api/production-batches/" + first + "/groups", Map.of("all_remaining", true)),
			"yolda");
		assertRefused(ayvalik.delete("/api/production-batches/" + first), "yolda");
		assertThat(ids(ayvalik.get("/api/shipments"))).doesNotContain(id);
		assertThat(ids(ayvalik.get("/api/pickups?status=open"))).contains(id);
		assertRefused(ayvalik.post("/api/shipments/" + id + "/depart", Map.of()), "toplama");
		assertRefused(ayvalik.post("/api/pickups/" + id + "/weigh", weigh(stops, 0, 900)), "yoldaki");

		// sofor
		assertThat(ids(driver.get("/api/me/trips"))).contains(id);
		String trip = "/api/me/trips/" + id;
		assertThat(ayvalik.post(trip + "/stops/" + stopId(stops, 0) + "/collect", Map.of()).status()).isEqualTo(404);
		assertThat(Api.data(driver.post(trip + "/depart", Map.of())).get("status").asString()).isEqualTo("in_transit");
		JsonNode collected = Api.data(driver.post(trip + "/stops/" + stopId(stops, 0) + "/collect",
			Map.of("estimated_kg", 950)));
		assertThat(stops(collected).get(0).get("collected_kg").asInt()).isEqualTo(950);
		assertThat(driver.post(trip + "/stops/" + stopId(stops, 2) + "/skip", Map.of()).status()).isEqualTo(422);
		JsonNode skipped = Api.data(driver.post(trip + "/stops/" + stopId(stops, 2) + "/skip",
			Map.of("reason", "Hasat bitmemiş")));
		assertThat(stops(skipped).get(2).get("batch_id").isNull()).isTrue();
		assertThat(ayvalik.get("/api/production-batches/" + third).status()).isEqualTo(404);
		Api.data(driver.post(trip + "/arrive", Map.of()));
		assertThat(Api.data(ayvalik.get("/api/pickups/" + id)).get("arrived_at").isNull()).isFalse();
		assertThat(batch(second).get("status").asString()).isEqualTo("on_road");
	}

	@Test
	void weighingReleasesEachBatchAndEndsTheTrip() {
		JsonNode pickup = departed(body(stop(supplier(), 1000), stop(supplier(), 500)));
		long id = pickup.get("id").asLong();
		JsonNode stops = stops(pickup);
		long first = stops.get(0).get("batch_id").asLong();

		JsonNode half = Api.data(ayvalik.post("/api/pickups/" + id + "/weigh", weigh(stops, 0, 980)));
		assertThat(half.get("status").asString()).isEqualTo("in_transit");
		assertThat(half.get("arrived_at").isNull()).isFalse();
		JsonNode batch = batch(first);
		assertThat(batch.get("status").asString()).isEqualTo("in_progress");
		assertThat(batch.get("quantity_kg").asInt()).isEqualTo(980);
		assertThat(batch.get("weighing_slip_no").asString()).isEqualTo("F-1");
		assertThat(batch.get("truck_plate").asString()).startsWith("10 TPL");
		assertThat(batch.get("received_at").isNull()).isFalse();
		assertThat(batch.get("processes").get(0).get("status").asString()).isEqualTo("completed");
		// tartilan durak yeniden tartilmaz, sefer iptal edilmez
		assertThat(ayvalik.post("/api/pickups/" + id + "/weigh", weigh(stops, 0, 1)).status()).isEqualTo(422);
		assertRefused(ayvalik.post("/api/pickups/" + id + "/cancel", Map.of()), "iptal edilemez");

		JsonNode done = Api.data(ayvalik.post("/api/pickups/" + id + "/weigh", weigh(stops, 1, 510)));
		assertThat(done.get("status").asString()).isEqualTo("delivered");
		assertThat(ids(ayvalik.get("/api/pickups?status=open"))).doesNotContain(id);
	}

	@Test
	void totalWeightIsSplitAndReleasedTogether() {
		Map<String, Object> body = body(stop(supplier(), 2000), stop(supplier(), 1000));
		body.put("release_mode", "all");
		body.put("weighing_mode", "total");
		JsonNode pickup = departed(body);
		long id = pickup.get("id").asLong();
		JsonNode stops = stops(pickup);
		String weigh = "/api/pickups/" + id + "/weigh";

		assertThat(ayvalik.post(weigh, Map.of()).status()).isEqualTo(422);
		assertRefused(ayvalik.post("/api/pickups/" + id + "/complete", Map.of()), "Tartılmamış");
		JsonNode split = stops(Api.data(ayvalik.post(weigh, Map.of("total_kg", 3100))));
		assertThat(split.get(0).get("weighed_kg").asDouble()).isEqualTo(2066.67);
		assertThat(split.get(1).get("weighed_kg").asDouble()).isEqualTo(1033.33);
		assertThat(split.get(0).get("batch_status").asString()).isEqualTo("on_road");
		// uretime acilmadan duzeltilebilir; toplam tutmali
		Map<String, Object> manual = new HashMap<>(Map.of("total_kg", 3100));
		manual.put("stops", List.of(Map.of("id", stopId(stops, 0), "quantity_kg", 2000),
			Map.of("id", stopId(stops, 1), "quantity_kg", 1000)));
		assertRefused(ayvalik.post(weigh, manual), "eşit");
		manual.put("total_kg", 3000);
		Api.data(ayvalik.post(weigh, manual));

		JsonNode done = Api.data(ayvalik.post("/api/pickups/" + id + "/complete", Map.of()));
		assertThat(done.get("status").asString()).isEqualTo("delivered");
		assertThat(batch(stops.get(1).get("batch_id").asLong()).get("quantity_kg").asInt()).isEqualTo(1000);
	}

	@Test
	void editingAndCancellingRemovesBatches() {
		JsonNode pickup = Api.data(ayvalik.post("/api/pickups", body(stop(supplier(), 10), stop(supplier(), 20))));
		long id = pickup.get("id").asLong();
		JsonNode stops = stops(pickup);
		Map<String, Object> kept = stop(stops.get(1).get("supplier_id").asLong(), 25);
		kept.put("id", stopId(stops, 1));
		JsonNode edited = stops(Api.data(ayvalik.put("/api/pickups/" + id, body(kept, stop(supplier(), 30)))));
		assertThat(edited).hasSize(2);
		assertThat(edited.get(0).get("estimated_kg").asInt()).isEqualTo(25);
		assertThat(edited.get(0).get("batch_id").asLong()).isEqualTo(stops.get(1).get("batch_id").asLong());
		assertThat(edited.get(1).get("batch_code").asString()).isEqualTo(pickup.get("number").asString() + "-3");
		assertThat(ayvalik.get("/api/production-batches/" + stops.get(0).get("batch_id").asLong()).status())
			.isEqualTo(404);

		Api.data(ayvalik.post("/api/pickups/" + id + "/depart", Map.of()));
		assertThat(ayvalik.put("/api/pickups/" + id, body(stop(supplier(), 1))).status()).isEqualTo(422);
		JsonNode cancelled = Api.data(ayvalik.post("/api/pickups/" + id + "/cancel", Map.of()));
		assertThat(cancelled.get("status").asString()).isEqualTo("cancelled");
		assertThat(ayvalik.get("/api/production-batches/" + edited.get(1).get("batch_id").asLong()).status())
			.isEqualTo(404);
	}

	@Test
	void rulesAndSettings() {
		assertThat(ayvalik.post("/api/pickups", body()).status()).isEqualTo(422);
		Response unknown = ayvalik.post("/api/pickups", body(stop(supplier(), 1), stop(999_999, 1)));
		assertThat(unknown.status()).isEqualTo(422);
		assertThat(unknown.body()).contains("stops.1.supplier_id");
		assertThat(ayvalik.put("/api/pickup-settings", Map.of("release_mode", "x", "weighing_mode", "total"))
			.status()).isEqualTo(422);
		Api.data(ayvalik.put("/api/pickup-settings", Map.of("release_mode", "all", "weighing_mode", "total")));
		JsonNode pickup = Api.data(ayvalik.post("/api/pickups", body(stop(supplier(), 1))));
		assertThat(pickup.get("pickup").get("release_mode").asString()).isEqualTo("all");
		Api.data(ayvalik.put("/api/pickup-settings", Map.of("release_mode", "each", "weighing_mode", "per_stop")));
		JsonNode options = Api.data(ayvalik.get("/api/pickup-options"));
		assertThat(options.get("settings").get("release_mode").asString()).isEqualTo("each");
		Api.data(ayvalik.post("/api/pickups/" + pickup.get("id").asLong() + "/cancel", Map.of()));
		// baska fabrika goremez
		assertThat(admin.inFactory(2L).get("/api/pickups/" + pickup.get("id").asLong()).status()).isEqualTo(404);
	}

	private JsonNode departed(Map<String, Object> body) {
		long id = Api.id(ayvalik.post("/api/pickups", body));
		return Api.data(ayvalik.post("/api/pickups/" + id + "/depart", Map.of()));
	}

	@SafeVarargs
	private Map<String, Object> body(Map<String, Object>... stops) {
		Map<String, Object> body = new HashMap<>();
		body.put("vehicle_plate", "10 TPL " + CODES.incrementAndGet());
		body.put("driver_user_id", driverId);
		body.put("stops", Arrays.asList(stops));
		return body;
	}

	private Map<String, Object> stop(long supplierId, Integer estimatedKg) {
		Map<String, Object> stop = new HashMap<>();
		stop.put("supplier_id", supplierId);
		stop.put("production_line_id", olive.lineId());
		stop.put("production_product_type_id", olive.typeId());
		stop.put("estimated_kg", estimatedKg);
		return stop;
	}

	private static Map<String, Object> weigh(JsonNode stops, int index, int kg) {
		return Map.of("stops", List.of(Map.<String, Object>of("id", stopId(stops, index), "quantity_kg", kg, "weighing_slip_no",
			"F-1")));
	}

	private long supplier() {
		int code = CODES.incrementAndGet();
		return Api.id(ayvalik.post("/api/suppliers", Map.of("name", "Toplama " + code, "code", "TPL-" + code)));
	}

	private JsonNode batch(long id) {
		return Api.data(ayvalik.get("/api/production-batches/" + id));
	}

	private static JsonNode stops(JsonNode pickup) {
		return pickup.get("pickup").get("stops");
	}

	private static long stopId(JsonNode stops, int index) {
		return stops.get(index).get("id").asLong();
	}

	private static void assertRefused(Response response, String message) {
		assertThat(response.status()).as(response.body()).isEqualTo(422);
		assertThat(response.body()).contains(message);
	}

	private <T> T asOwner(Supplier<T> work) {
		return TenantContext.asOwner(companies.findBySlug("anadoluzeytin").orElseThrow(), work);
	}

	private static List<Long> ids(Response response) {
		List<Long> ids = new ArrayList<>();
		Api.data(response).forEach(node -> ids.add(node.get("id").asLong()));
		return ids;
	}

}
