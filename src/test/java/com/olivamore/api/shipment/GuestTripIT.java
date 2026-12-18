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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Hesabi olmayan sofor (docs/FACTORY_NETWORK.md 6): baglantiyla yalniz kendi seferini gorur ve yurutur, stok kaynagini
 * ve fire sinirini gormez; baglanti sofor degisince, kapatilinca ve seferden bir gun sonra gecersizdir. Takip
 * numarali kargoda plaka ve sofor aranmaz.
 */
@ApiIntegrationTest
class GuestTripIT {

	private static final long AYVALIK = 1;
	private static final long AKHISAR = 2;
	private static final AtomicInteger CODES = new AtomicInteger();

	private static Api admin;

	@LocalServerPort
	int port;

	@Autowired
	CompanyDirectory companies;

	@Autowired
	JdbcClient jdbc;

	private Api ayvalik;
	private Api guest;

	@BeforeEach
	void setUp() {
		if (admin == null) {
			admin = Api.on(port).as("admin@anadoluzeytin.test");
		}
		ayvalik = admin.inFactory(AYVALIK);
		guest = admin.as(null);
	}

	@Test
	void guestDeliversToPartner() {
		long id = shipment(partner(), Map.of());
		JsonNode link = Api.data(ayvalik.put("/api/shipments/" + id + "/driver-link", Map.of()));
		String trip = path(link);
		assertThat(link.get("opened_at").isNull()).isTrue();
		// ayni baglanti kalir; baska fabrika veremez
		assertThat(path(Api.data(ayvalik.put("/api/shipments/" + id + "/driver-link", Map.of())))).isEqualTo(trip);
		assertThat(admin.inFactory(AKHISAR).put("/api/shipments/" + id + "/driver-link", Map.of()).status())
			.isEqualTo(404);
		assertThat(ayvalik.put("/api/pickups/" + id + "/driver-link", Map.of()).status()).isEqualTo(404);

		// sayfa tek basina baglantiyi acilmis saymaz
		Response page = guest.get(trip);
		assertThat(page.status()).isEqualTo(200);
		assertThat(page.body()).contains("<!doctype html>");
		assertThat(opened(id)).isFalse();

		Response seen = guest.get(trip + "/trip");
		JsonNode data = Api.data(seen);
		assertThat(opened(id)).isTrue();
		assertThat(data.get("driver").get("name").asString()).isEqualTo("Nakliyeci Veli");
		assertThat(data.get("lines").get(0).get("description").asString()).isEqualTo("Numune");
		assertThat(data.get("loss_percent_limit").asInt()).isZero();
		assertThat(guest.get("/api/public/olivamore" + trip.substring(trip.indexOf("/trips")) + "/trip").status())
			.isEqualTo(404);
		assertThat(guest.get("/api/public/anadoluzeytin/trips/yokyokyokyokyokyokyok/trip").status()).isEqualTo(404);

		JsonNode departed = Api.data(guest.post(trip + "/depart", Map.of()));
		assertThat(departed.get("status").asString()).isEqualTo("in_transit");
		assertThat(Api.data(ayvalik.get("/api/shipments/" + id)).get("departed_by_name").isNull()).isTrue();
		assertThat(guest.post(trip + "/deliver", Map.of()).status()).isEqualTo(422);
		long line = departed.get("lines").get(0).get("id").asLong();
		JsonNode delivered = Api.data(guest.post(trip + "/deliver", Map.of("receiver_name", "Ayşe", "lines",
			List.of(Map.of("id", line, "received_quantity", 4)), "reason", "Biri ezildi")));
		assertThat(delivered.get("status").asString()).isEqualTo("delivered");
		JsonNode stored = Api.data(ayvalik.get("/api/shipments/" + id));
		assertThat(stored.get("receiver_name").asString()).isEqualTo("Ayşe");
		assertThat(stored.get("discrepancy_reason").asString()).isEqualTo("Biri ezildi");
		assertThat(stored.get("delivered_by_name").isNull()).isTrue();

		// bir gun daha gorunur, sonra kapanir
		assertThat(guest.get(trip + "/trip").status()).isEqualTo(200);
		asOwner("update shipments set delivered_at = delivered_at - interval '25 hours' where id = " + id);
		assertThat(guest.get(trip + "/trip").status()).isEqualTo(404);
		assertThat(ayvalik.put("/api/shipments/" + id + "/driver-link", Map.of()).status()).isEqualTo(422);
	}

	@Test
	void guestSharesLocation() {
		long id = shipment(Map.of("to_factory_id", AKHISAR), Map.of());
		long other = shipment(partner(), Map.of());
		String trip = path(Api.data(ayvalik.put("/api/shipments/" + id + "/driver-link", Map.of())));
		Api.data(guest.post(trip + "/depart", Map.of()));
		Api.data(ayvalik.post("/api/shipments/" + other + "/depart", Map.of()));
		Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
		asOwner("update shipments set departed_at = departed_at - interval '1 hour' where id in (" + id + "," + other
			+ ")");
		Map<String, Object> points = Map.of("points", List.of(
			Map.of("lat", 39.30, "lon", 26.70, "accuracy", 8, "at", now.minusSeconds(60).toString()),
			Map.of("lat", 39.35, "lon", 26.70, "accuracy", 8, "at", now.minusSeconds(5).toString())));
		assertThat(guest.post(trip + "/positions", points).status()).isEqualTo(422);
		JsonNode notice = Api.data(guest.put(trip + "/notice", Map.of()));
		assertThat(notice.get("text").asString()).contains("Anadolu", "ekran açıkken");
		JsonNode sent = Api.data(guest.post(trip + "/positions", points));
		assertThat(sent.get("stored").asInt()).isEqualTo(2);
		assertThat(sent.get("tracking").asBoolean()).isTrue();
		assertThat(Api.data(ayvalik.get("/api/shipments/" + id + "/route")).get("point_count").asInt()).isEqualTo(2);
		assertThat(Api.data(ayvalik.get("/api/shipments/" + other + "/route")).get("point_count").asInt()).isZero();
		assertThat(Api.data(guest.get(trip + "/route")).get("points")).hasSize(2);
		assertThat(Api.data(ayvalik.get("/api/shipments/" + id + "/driver-link")).get("accepted_at").isNull())
			.isFalse();

		Api.data(guest.delete(trip + "/notice"));
		assertThat(guest.post(trip + "/positions", points).status()).isEqualTo(422);
		assertThat(guest.post(trip + "/deliver", Map.of("receiver_name", "X")).status()).isEqualTo(422);
		assertThat(Api.data(guest.post(trip + "/arrive", Map.of())).get("arrived_at").isNull()).isFalse();
	}

	@Test
	void linkFollowsDriver() {
		Map<String, Object> destination = partner();
		long id = shipment(destination, Map.of());
		String trip = path(Api.data(ayvalik.put("/api/shipments/" + id + "/driver-link", Map.of())));
		Api.data(ayvalik.put("/api/shipments/" + id, body(destination, Map.of("driver_name", "Başka Şoför"))));
		assertThat(guest.get(trip + "/trip").status()).isEqualTo(404);
		assertThat(Api.data(ayvalik.get("/api/shipments/" + id + "/driver-link")).get("url").isNull()).isTrue();
		String renewed = path(Api.data(ayvalik.put("/api/shipments/" + id + "/driver-link", Map.of())));
		assertThat(renewed).isNotEqualTo(trip);
		assertThat(guest.get(renewed + "/trip").status()).isEqualTo(200);
		assertThat(ayvalik.delete("/api/shipments/" + id + "/driver-link").status()).isEqualTo(204);
		assertThat(guest.get(renewed + "/trip").status()).isEqualTo(404);
		assertThat(guest.post(renewed + "/depart", Map.of()).status()).isEqualTo(404);
	}

	@Test
	void cargoWithTrackingNumber() {
		Map<String, Object> destination = partner();
		Map<String, Object> cargo = new HashMap<>();
		cargo.put("vehicle_plate", null);
		cargo.put("driver_name", null);
		cargo.put("tracking_number", "123456789");
		assertThat(ayvalik.post("/api/shipments", body(destination, cargo)).status()).isEqualTo(422);
		cargo.put("carrier_name", "Hızlı Kargo");
		long id = shipment(destination, cargo);
		assertThat(ayvalik.put("/api/shipments/" + id + "/driver-link", Map.of()).status()).isEqualTo(422);
		JsonNode departed = Api.data(ayvalik.post("/api/shipments/" + id + "/depart", Map.of()));
		assertThat(departed.get("status").asString()).isEqualTo("in_transit");
		assertThat(departed.get("carrier_name").asString()).isEqualTo("Hızlı Kargo");
		assertThat(departed.get("tracking_number").asString()).isEqualTo("123456789");
		cargo.put("tracking_number", null);
		long truck = shipment(destination, cargo);
		assertThat(ayvalik.post("/api/shipments/" + truck + "/depart", Map.of()).status()).isEqualTo(422);
	}

	private boolean opened(long id) {
		return !Api.data(ayvalik.get("/api/shipments/" + id + "/driver-link")).get("opened_at").isNull();
	}

	private static String path(JsonNode link) {
		String url = link.get("url").asString();
		return url.substring(url.indexOf("/api/public/"));
	}

	private long shipment(Map<String, Object> destination, Map<String, Object> extra) {
		return Api.id(ayvalik.post("/api/shipments", body(destination, extra)));
	}

	private static Map<String, Object> body(Map<String, Object> destination, Map<String, Object> extra) {
		Map<String, Object> body = new HashMap<>(destination);
		body.put("vehicle_plate", "34 MSF 01");
		body.put("driver_name", "Nakliyeci Veli");
		body.put("driver_phone", "0532 000 00 00");
		body.put("lines", new ArrayList<>(List.of(Map.of("kind", "other", "description", "Numune", "quantity", 5,
			"unit", "koli"))));
		body.putAll(extra);
		return body;
	}

	private Map<String, Object> partner() {
		int code = CODES.incrementAndGet();
		return Map.of("to_partner_id", Api.id(ayvalik.post("/api/partners", Map.of("name", "Misafir Alıcı " + code,
			"code", "MSF-" + code, "is_buyer", true))));
	}

	private void asOwner(String sql) {
		TenantContext.asOwner(companies.findBySlug("anadoluzeytin").orElseThrow(), () -> jdbc.sql(sql).update());
	}

}
