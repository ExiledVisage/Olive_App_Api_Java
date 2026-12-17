package com.olivamore.api.vehicle;

import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiClient.Response;
import com.olivamore.api.support.ApiIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Araclar ve binis (docs/FACTORY_NETWORK.md 3): aidiyet (fabrika, sirket, nakliyeci firma, kiralik), kabin QR'i
 * (yenilenince eskisi gecersiz), QR ile binis; arac tek soforde, sofor tek aracta, devralma ve inis gecmiste.
 * Sofor yetkisi shipment.drive. Demo: Olivamore, planlamaciya bu testte sofor yetkisi verilir.
 */
@ApiIntegrationTest
class VehicleIT {

	private static final String ADMIN = "admin@olivamore.test";
	private static final String PLANNER = "planner@olivamore.test";

	@LocalServerPort
	int port;

	@Autowired
	JdbcTemplate jdbc;

	private Api api;
	private long truck;

	@BeforeEach
	void login() {
		api = Api.on(port).as(ADMIN);
		truck = typeId("Kamyon");
	}

	@Test
	void ownershipRules() {
		JsonNode own = Api.data(api.post("/api/vehicles", vehicle("35 abc 01", "factory", Map.of("factory_id", 1,
			"capacity_kg", 12000))));
		assertThat(own.get("plate").asString()).isEqualTo("35 ABC 01");
		assertThat(own.get("factory_name").isNull()).isFalse();
		assertThat(own.get("type_name").asString()).isEqualTo("Kamyon");
		assertThat(own.get("driver").isNull()).isTrue();

		assertThat(api.post("/api/vehicles", vehicle("35 ABC 01", "company", Map.of())).status()).isEqualTo(422);
		assertThat(api.post("/api/vehicles", vehicle("35 ABC 02", "factory", Map.of())).status()).isEqualTo(422);
		assertThat(api.post("/api/vehicles", vehicle("35 ABC 02", "boat", Map.of())).status()).isEqualTo(422);

		long sender = Api.id(api.post("/api/partners", Map.of("name", "Kuzey Yağ", "code", "KZY", "is_sender", true)));
		long carrier = Api.id(api.post("/api/partners", Map.of("name", "Hızlı Nakliyat", "code", "HZL",
			"is_carrier", true)));
		// firma araci yalniz nakliyecinin; kiralik her firmadan
		assertThat(api.post("/api/vehicles", vehicle("35 ABC 02", "partner", Map.of("partner_id", sender))).status())
			.isEqualTo(422);
		JsonNode carried = Api.data(api.post("/api/vehicles", vehicle("35 ABC 02", "partner",
			Map.of("partner_id", carrier, "factory_id", 1))));
		assertThat(carried.get("partner_name").asString()).isEqualTo("Hızlı Nakliyat");
		assertThat(carried.get("factory_id").isNull()).isTrue();
		JsonNode rented = Api.data(api.post("/api/vehicles", vehicle("35 ABC 03", "rented",
			Map.of("partner_id", sender, "rental_ends_on", "2027-03-01"))));
		assertThat(rented.get("rental_ends_on").asString()).isEqualTo("2027-03-01");

		assertThat(plates(api.get("/api/vehicles?factory_id=1"))).containsExactly("35 ABC 01");
		assertThat(plates(api.get("/api/vehicles?search=abc%2003"))).containsExactly("35 ABC 03");
	}

	@Test
	void boardingByQr() {
		grantDriving();
		long first = Api.id(api.post("/api/vehicles", vehicle("16 TK 100", "company", Map.of())));
		long second = Api.id(api.post("/api/vehicles", vehicle("16 TK 200", "company", Map.of())));
		String code = Api.data(api.get("/api/vehicles/" + first + "/qr")).get("code").asString();
		String secondCode = Api.data(api.get("/api/vehicles/" + second + "/qr")).get("code").asString();
		Api driver = api.as(PLANNER);

		assertThat(Api.data(driver.get("/api/me/vehicle")).isNull()).isTrue();
		assertThat(driver.post("/api/me/vehicle/board", Map.of("code", "OLVATT1.x")).status()).isEqualTo(422);
		JsonNode boarded = Api.data(driver.post("/api/me/vehicle/board", Map.of("code", code)));
		assertThat(boarded.get("plate").asString()).isEqualTo("16 TK 100");
		assertThat(Api.data(api.get("/api/vehicles/" + first)).get("driver").get("name").isNull()).isFalse();

		// baska sofor (admin) ayni araci alir: planlamaci iner
		Api.data(api.post("/api/me/vehicle/board", Map.of("code", code)));
		assertThat(Api.data(driver.get("/api/me/vehicle")).isNull()).isTrue();

		// planlamaci ikinci araca biner, sonra birinciye gecer: ikinci bosalir, admin birinciden iner
		Api.data(driver.post("/api/me/vehicle/board", Map.of("code", secondCode)));
		Api.data(driver.post("/api/me/vehicle/board", Map.of("code", code)));
		assertThat(Api.data(api.get("/api/vehicles/" + second)).get("driver").isNull()).isTrue();
		assertThat(Api.data(api.get("/api/me/vehicle")).isNull()).isTrue();

		List<String> reasons = new ArrayList<>();
		Api.data(api.get("/api/vehicles/" + first + "/boardings")).forEach(row -> reasons.add(
			row.get("end_reason").isNull() ? "open" : row.get("end_reason").asString()));
		assertThat(reasons).containsExactly("open", "taken_over", "taken_over");

		// kod yenilenince eski etiket okutulamaz
		String renewed = Api.data(api.post("/api/vehicles/" + first + "/qr", Map.of())).get("code").asString();
		assertThat(renewed).isNotEqualTo(code);
		Api.data(driver.post("/api/me/vehicle/leave", Map.of()));
		assertThat(driver.post("/api/me/vehicle/leave", Map.of()).status()).isEqualTo(422);
		assertThat(driver.post("/api/me/vehicle/board", Map.of("code", code)).status()).isEqualTo(422);
		Api.data(driver.post("/api/me/vehicle/board", Map.of("code", renewed)));

		// yonetici bosaltir; pasif araca binilmez ve pasiflesen aractan inilir
		Api.data(api.post("/api/vehicles/" + first + "/release", Map.of()));
		assertThat(api.post("/api/vehicles/" + first + "/release", Map.of()).status()).isEqualTo(422);
		Api.data(driver.post("/api/me/vehicle/board", Map.of("code", secondCode)));
		Map<String, Object> passive = vehicle("16 TK 200", "company", Map.of());
		passive.put("is_active", false);
		Api.data(api.put("/api/vehicles/" + second, passive));
		assertThat(Api.data(driver.get("/api/me/vehicle")).isNull()).isTrue();
		assertThat(driver.post("/api/me/vehicle/board", Map.of("code", secondCode)).status()).isEqualTo(422);

		assertThat(api.delete("/api/vehicles/" + second).status()).isEqualTo(422);
	}

	@Test
	void permissions() {
		jdbc.update("delete from role_permissions where role_id = (select id from roles where name = 'planner')"
			+ " and permission_id = (select id from permissions where name = 'shipment.drive')");
		Api planner = api.as(PLANNER);
		assertThat(planner.get("/api/vehicles").status()).isEqualTo(403);
		assertThat(planner.get("/api/me/vehicle").status()).isEqualTo(403);
		assertThat(planner.post("/api/vehicle-types", Map.of("name", "Forklift")).status()).isEqualTo(403);

		assertThat(Api.data(api.post("/api/vehicle-types", Map.of("name", "Forklift"))).get("position").asInt())
			.isEqualTo(6);
		assertThat(api.post("/api/vehicle-types", Map.of("name", "forklift")).status()).isEqualTo(422);
		long id = Api.id(api.post("/api/vehicles", vehicle("06 X 1", "company", Map.of())));
		assertThat(api.delete("/api/vehicles/" + id).status()).isEqualTo(200);
	}

	private Map<String, Object> vehicle(String plate, String owner, Map<String, Object> extra) {
		Map<String, Object> body = new HashMap<>(extra);
		body.put("plate", plate);
		body.put("vehicle_type_id", truck);
		body.put("owner_type", owner);
		return body;
	}

	private long typeId(String name) {
		for (JsonNode type : Api.data(api.get("/api/vehicle-types"))) {
			if (type.get("name").asString().equals(name)) {
				return type.get("id").asLong();
			}
		}
		throw new AssertionError(name);
	}

	private void grantDriving() {
		jdbc.update("insert into role_permissions (role_id, permission_id) select r.id, p.id from roles r, permissions p"
			+ " where r.name = 'planner' and p.name = 'shipment.drive' on conflict do nothing");
	}

	private static List<String> plates(Response response) {
		List<String> plates = new ArrayList<>();
		Api.data(response).forEach(row -> plates.add(row.get("plate").asString()));
		return plates;
	}

}
