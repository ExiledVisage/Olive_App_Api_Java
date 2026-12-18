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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sofor ekrani ve konum (docs/FACTORY_NETWORK.md 6): sofor yalniz kendi seferlerini gorur ve yurutur, secili
 * fabrikasi baska olsa da; konum yalniz yoldayken ve onaylanmis metinle yazilir; canli harita ve rota
 * {@code vehicle.track} ister; saklama suresi dolunca rotanin ozeti kalir. Demo: Anadolu Zeytin, sofor planlamaci.
 */
@ApiIntegrationTest
class TripIT {

	private static final long AYVALIK = 1;
	private static final long AKHISAR = 2;
	private static final String PLANNER = "planner@anadoluzeytin.test";
	private static final AtomicInteger CODES = new AtomicInteger();

	private static Api admin;
	private static Api planner;

	@LocalServerPort
	int port;

	@Autowired
	CompanyDirectory companies;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	VehicleTracking tracking;

	private Api ayvalik;
	private Api driver;
	private long driverId;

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
	}

	@Test
	void driverDeliversToPartner() {
		long id = trip(partner());
		long line = Api.data(ayvalik.get("/api/shipments/" + id)).get("lines").get(0).get("id").asLong();
		assertThat(ids(driver.get("/api/me/trips"))).contains(id);
		// baskasinin seferi gorunmez
		assertThat(ayvalik.get("/api/me/trips/" + id).status()).isEqualTo(404);
		assertThat(ayvalik.post("/api/me/trips/" + id + "/depart", Map.of()).status()).isEqualTo(404);
		// sofor sevkiyat ekranlarini goremez
		assertThat(driver.get("/api/shipments/" + id).status()).isEqualTo(403);
		assertThat(driver.get("/api/vehicle-positions").status()).isEqualTo(403);
		assertThat(driver.get("/api/shipments/" + id + "/route").status()).isEqualTo(403);

		JsonNode departed = Api.data(driver.post("/api/me/trips/" + id + "/depart",
			Map.of("gross_kg", 110, "tare_kg", 100)));
		assertThat(departed.get("status").asString()).isEqualTo("in_transit");
		assertThat(departed.get("departure").get("net_kg").asInt()).isEqualTo(10);
		assertThat(driver.post("/api/me/trips/" + id + "/arrive", Map.of()).status()).isEqualTo(422);

		String deliver = "/api/me/trips/" + id + "/deliver";
		Response nameless = driver.post(deliver, Map.of());
		assertThat(nameless.status()).isEqualTo(422);
		assertThat(nameless.body()).contains("receiver_name");
		assertThat(driver.post(deliver, Map.of("receiver_name", "Ayşe", "lines", List.of(Map.of("id", line,
			"received_quantity", 3)))).status()).isEqualTo(422);
		// fotograf gecersizse teslim de olmaz
		assertThat(driver.post(deliver, Map.of("receiver_name", "Ayşe", "photo",
			Base64.getEncoder().encodeToString("metin".getBytes()))).status()).isEqualTo(422);
		assertThat(Api.data(driver.get("/api/me/trips/" + id)).get("status").asString()).isEqualTo("in_transit");

		String photo = Base64.getEncoder().encodeToString(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2});
		JsonNode delivered = Api.data(driver.post(deliver, Map.of("receiver_name", " Ayşe ", "photo", photo)));
		assertThat(delivered.get("status").asString()).isEqualTo("delivered");
		assertThat(delivered.get("receiver_name").asString()).isEqualTo("Ayşe");
		assertThat(delivered.get("has_photo").asBoolean()).isTrue();
		assertThat(delivered.get("lines").get(0).get("received_quantity").asInt()).isEqualTo(5);
		JsonNode stored = Api.data(ayvalik.get("/api/shipments/" + id + "/photo"));
		assertThat(stored.get("data").asString()).isEqualTo(photo);
		assertThat(stored.get("content_type").asString()).isEqualTo("image/jpeg");
		assertThat(ids(driver.get("/api/me/trips"))).contains(id);
	}

	@Test
	void driverArrivesAtOwnFactory() {
		long id = trip(Map.of("to_factory_id", AKHISAR));
		// secili fabrika seferin gonderen fabrikasi degil
		Api elsewhere = planner.inFactory(AKHISAR);
		Api.data(elsewhere.post("/api/me/trips/" + id + "/depart", Map.of()));
		assertThat(driver.post("/api/me/trips/" + id + "/deliver", Map.of("receiver_name", "X")).status())
			.isEqualTo(422);
		JsonNode arrived = Api.data(elsewhere.post("/api/me/trips/" + id + "/arrive", Map.of()));
		assertThat(arrived.get("status").asString()).isEqualTo("in_transit");
		assertThat(arrived.get("arrived_at").isNull()).isFalse();
		assertThat(driver.post("/api/me/trips/" + id + "/arrive", Map.of()).status()).isEqualTo(422);

		long line = arrived.get("lines").get(0).get("id").asLong();
		JsonNode delivered = Api.data(admin.inFactory(AKHISAR).post("/api/shipments/" + id + "/deliver",
			Map.of("lines", List.of(Map.of("id", line, "received_quantity", 5)))));
		assertThat(delivered.get("status").asString()).isEqualTo("delivered");
	}

	@Test
	void positionsAndRoute() {
		long id = trip(partner());
		Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
		Api.data(driver.delete("/api/me/location-notice"));
		Api.data(driver.post("/api/me/trips/" + id + "/depart", Map.of()));
		backdate(id, "departed_at", now.minus(1, ChronoUnit.HOURS));
		assertThat(send(point(39.30, 26.70, now)).status()).isEqualTo(422);

		JsonNode notice = Api.data(driver.put("/api/me/location-notice", Map.of()));
		assertThat(notice.get("accepted_at").isNull()).isFalse();
		assertThat(notice.get("text").asString()).contains("Anadolu", "365 gün");

		// duz kuzeye ~11 km; ortadaki nokta rotada gereksiz, yola cikmadan onceki ve bozuk olan yazilmaz
		Response sent = send(point(39.30, 26.70, now.minusSeconds(600)), point(39.35, 26.70, now.minusSeconds(300)),
			point(39.40, 26.70, now.minusSeconds(10)), point(38.00, 26.70, now.minus(2, ChronoUnit.HOURS)),
			point(390, 26.70, now.minusSeconds(5)));
		assertThat(Api.data(sent).get("stored").asInt()).isEqualTo(3);
		assertThat(Api.data(sent).get("tracking").asBoolean()).isTrue();
		assertThat(Api.data(send(point(39.40, 26.70, now.minusSeconds(10)))).get("stored").asInt()).isZero();

		JsonNode live = find(Api.data(admin.inFactory(AKHISAR).get("/api/vehicle-positions")), id);
		assertThat(live.get("lat").asDouble()).isEqualTo(39.40);
		assertThat(live.get("speed_kmh").asInt()).isEqualTo(72);
		JsonNode route = Api.data(ayvalik.get("/api/shipments/" + id + "/route"));
		assertThat(route.get("live").asBoolean()).isTrue();
		assertThat(route.get("point_count").asInt()).isEqualTo(3);
		assertThat(route.get("points")).hasSize(2);
		assertThat(route.get("distance_km").asDouble()).isBetween(11.0, 11.3);
		assertThat(Api.data(driver.get("/api/me/trips/" + id + "/route")).get("points")).hasSize(2);
		assertThat(ayvalik.get("/api/me/trips/" + id + "/route").status()).isEqualTo(404);

		// teslimden sonra alinan nokta yazilmaz, yoldayken alinip gec gelen yazilir
		Api.data(driver.post("/api/me/trips/" + id + "/deliver", Map.of("receiver_name", "Ayşe")));
		backdate(id, "delivered_at", now.minusSeconds(5));
		Api.data(send(point(39.41, 26.70, now.minusSeconds(7)), point(39.50, 26.70, now)));
		JsonNode late = Api.data(ayvalik.get("/api/shipments/" + id + "/route"));
		assertThat(late.get("point_count").asInt()).isEqualTo(4);

		// saklama suresi: ham noktalar gider, ozet kalir
		assertThat(ayvalik.put("/api/tracking-settings", Map.of("retention_days", 5)).status()).isEqualTo(422);
		Api.data(ayvalik.put("/api/tracking-settings", Map.of("retention_days", 30)));
		double distance = Api.data(ayvalik.get("/api/shipments/" + id + "/route")).get("distance_km").asDouble();
		asOwner(() -> jdbc.sql("update vehicle_positions set recorded_at = recorded_at - interval '31 days'"
			+ " where shipment_id = :id").param("id", id).update());
		assertThat(TenantContext.allFactories(company(), tracking::purge)).isEqualTo(1);
		assertThat(asOwner(() -> jdbc.sql("select count(*) from vehicle_positions where shipment_id = :id")
			.param("id", id).query(Integer.class).single())).isZero();
		JsonNode kept = Api.data(ayvalik.get("/api/shipments/" + id + "/route"));
		assertThat(kept.get("distance_km").asDouble()).isEqualTo(distance);
		assertThat(kept.get("points")).hasSize(2);
		assertThat(kept.get("live").asBoolean()).isFalse();
		Api.data(ayvalik.put("/api/tracking-settings", Map.of("retention_days", 365)));
	}

	private long trip(Map<String, Object> destination) {
		Map<String, Object> body = new HashMap<>(destination);
		body.put("vehicle_plate", "34 SFR " + CODES.incrementAndGet());
		body.put("driver_user_id", driverId);
		body.put("lines", List.of(Map.of("kind", "other", "description", "Numune", "quantity", 5, "unit", "koli")));
		return Api.id(ayvalik.post("/api/shipments", body));
	}

	private Map<String, Object> partner() {
		int code = CODES.incrementAndGet();
		return Map.of("to_partner_id", Api.id(ayvalik.post("/api/partners", Map.of("name", "Sefer Alıcı " + code,
			"code", "SFR-" + code, "is_buyer", true))));
	}

	private static Map<String, Object> point(double lat, double lon, Instant at) {
		return Map.of("lat", lat, "lon", lon, "speed", 20, "accuracy", 8, "at", at.toString());
	}

	@SafeVarargs
	private Response send(Map<String, Object>... points) {
		return driver.post("/api/me/positions", Map.of("points", List.of(points)));
	}

	private void backdate(long id, String column, Instant at) {
		asOwner(() -> jdbc.sql("update shipments set " + column + " = cast(:at as timestamptz) at time zone 'UTC'"
			+ " where id = :id").param("at", at.toString()).param("id", id).update());
	}

	private TenantContext.Company company() {
		return companies.findBySlug("anadoluzeytin").orElseThrow();
	}

	private <T> T asOwner(Supplier<T> work) {
		return TenantContext.asOwner(company(), work);
	}

	private static JsonNode find(JsonNode rows, long shipmentId) {
		for (JsonNode node : rows) {
			if (node.get("shipment_id").asLong() == shipmentId) {
				return node;
			}
		}
		throw new AssertionError("sevkiyat yok: " + shipmentId);
	}

	private static List<Long> ids(Response response) {
		List<Long> ids = new ArrayList<>();
		Api.data(response).forEach(node -> ids.add(node.get("id").asLong()));
		return ids;
	}

}
