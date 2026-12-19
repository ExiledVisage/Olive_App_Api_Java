package com.olivamore.api.shipment;

import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Arac durum paneli (docs/FACTORY_NETWORK.md 12): garaj, sofor aracta, yolda, vardi, donuste. Demo: Anadolu Zeytin,
 * sofor admin.
 */
@ApiIntegrationTest
class VehicleStatusIT {

	@LocalServerPort
	int port;

	@Test
	void theBoardFollowsTheVehicle() {
		Api admin = Api.on(port).as("admin@anadoluzeytin.test");
		Api ayvalik = admin.inFactory(1L);
		Api akhisar = admin.inFactory(2L);
		long me = Api.data(admin.get("/api/auth/me")).get("id").asLong();
		long type = Api.data(admin.get("/api/vehicle-types")).get(0).get("id").asLong();
		long truck = Api.id(admin.post("/api/vehicles", Map.of("plate", "10 AA 1", "vehicle_type_id", type,
			"owner_type", "factory", "factory_id", 1)));
		long shared = Api.id(admin.post("/api/vehicles", Map.of("plate", "10 AA 2", "vehicle_type_id", type,
			"owner_type", "company")));
		long buyer = Api.id(admin.post("/api/partners", Map.of("name", "Kuzey Gıda", "code", "KZG", "is_buyer", true)));

		JsonNode status = status(ayvalik, truck);
		assertThat(status.get("state").asString()).isEqualTo("idle");
		assertThat(status.get("here").asBoolean()).isTrue();
		assertThat(status.get("since").isNull()).isTrue();
		assertThat(status(akhisar, truck).get("here").asBoolean()).isFalse();
		assertThat(status(akhisar, shared).get("here").asBoolean()).isTrue();

		String code = Api.data(admin.get("/api/vehicles/" + truck + "/qr")).get("code").asString();
		Api.data(admin.post("/api/me/vehicle/board", Map.of("code", code)));
		status = status(ayvalik, truck);
		assertThat(status.get("state").asString()).isEqualTo("boarded");
		assertThat(status.get("driver_name").asString()).isNotBlank();

		// fabrikalar arasi: hazirlanirken siradaki sefer, yolda ve varista alan fabrikanin panelinde de
		long trip = shipment(ayvalik, truck, me, "to_factory_id", 2);
		assertThat(status(ayvalik, truck).get("next_to_name").asString()).isEqualTo("Akhisar");
		Api.data(ayvalik.post("/api/me/trips/" + trip + "/depart", Map.of()));
		Api.data(admin.put("/api/me/location-notice", Map.of()));
		Api.data(admin.post("/api/me/positions", Map.of("points", List.of(Map.of("lat", 39.1, "lon", 27.1, "speed",
			20, "at", Instant.now().plusSeconds(1).toString())))));
		status = status(akhisar, truck);
		assertThat(status.get("state").asString()).isEqualTo("on_road");
		assertThat(status.get("here").asBoolean()).isTrue();
		assertThat(status.get("trip_id").asLong()).isEqualTo(trip);
		assertThat(status.get("to_name").asString()).isEqualTo("Akhisar");
		assertThat(status.get("load").asString()).isEqualTo("Palet");
		assertThat(status.get("speed_kmh").asInt()).isEqualTo(72);
		Api.data(ayvalik.post("/api/me/trips/" + trip + "/arrive", Map.of()));
		assertThat(status(ayvalik, truck).get("state").asString()).isEqualTo("arrived");
		long line = Api.data(akhisar.get("/api/shipments/" + trip)).get("lines").get(0).get("id").asLong();
		Api.data(akhisar.post("/api/shipments/" + trip + "/deliver",
			Map.of("lines", List.of(Map.of("id", line, "received_quantity", 3)))));
		assertThat(status(ayvalik, truck).get("state").asString()).isEqualTo("returning");

		// firmaya teslimden sonra donuste, sofor inince garajda
		long delivery = shipment(ayvalik, truck, me, "to_partner_id", buyer);
		Api.data(ayvalik.post("/api/me/trips/" + delivery + "/depart", Map.of()));
		Api.data(ayvalik.post("/api/me/trips/" + delivery + "/deliver", Map.of("receiver_name", "Nuri Bey")));
		status = status(ayvalik, truck);
		assertThat(status.get("state").asString()).isEqualTo("returning");
		assertThat(status.get("last_to_name").asString()).isEqualTo("Kuzey Gıda");
		assertThat(admin.post("/api/me/vehicle/leave", Map.of()).status()).isEqualTo(200);
		status = status(ayvalik, truck);
		assertThat(status.get("state").asString()).isEqualTo("idle");
		assertThat(status.get("since").isNull()).isFalse();

		assertThat(admin.as("planner@anadoluzeytin.test").inFactory(1L).get("/api/vehicle-statuses").status())
			.isEqualTo(403);
	}

	private static long shipment(Api api, long vehicle, long driver, String end, long to) {
		return Api.id(api.post("/api/shipments", Map.of(end, to, "vehicle_id", vehicle, "driver_user_id", driver,
			"lines", List.of(Map.of("kind", "other", "description", "Palet", "quantity", 3, "unit", "adet")))));
	}

	private static JsonNode status(Api api, long vehicle) {
		for (JsonNode row : Api.data(api.get("/api/vehicle-statuses"))) {
			if (row.get("vehicle_id").asLong() == vehicle) {
				return row;
			}
		}
		throw new AssertionError("Arac panelde yok: " + vehicle);
	}

}
