package com.olivamore.api.factory;

import com.olivamore.api.devdata.DemoDataSeeder;
import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiClient.Response;
import com.olivamore.api.support.ApiIntegrationTest;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fabrika turleri ve menu presetleri (docs/FACTORY_NETWORK.md 1): presetler platformda, yalniz super admin
 * degistirir; super admin sirkete girip fabrikaya tur verir, menuler turlerin presetinden olusur, tek tek
 * degistirilir ve presete doner. Sirket admini turu ve menuleri degistiremez. Turu olmayan fabrika butun menuleri
 * gorur ({@code menu_keys} bos). Demo: Anadolu Zeytin Grubu, Ayvalik (1) ve Akhisar (2).
 */
@ApiIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FactoryMenusIT {

	private static final long AYVALIK = 1;
	private static final long AKHISAR = 2;
	private static final String ADMIN = "admin@anadoluzeytin.test";
	private static final String PLANNER = "planner@anadoluzeytin.test";
	private static final List<String> POMACE = List.of("calendar", "day_batches", "qr_scan", "suppliers",
		"production_products", "production_lines", "machines", "storage_units", "materials", "partners", "shipments",
		"vehicles", "analytics", "quality");

	@LocalServerPort
	int port;

	private Api api;
	private Api superAdmin;

	@BeforeAll
	void enterCompany() {
		api = Api.on(port).as(ADMIN);
		superAdmin = api.as(DemoDataSeeder.SUPER_ADMIN_EMAIL);
		long company = 0;
		for (JsonNode row : Api.data(superAdmin.get("/api/platform/companies"))) {
			if (row.get("slug").asString().equals(DemoDataSeeder.SECOND_COMPANY_SLUG)) {
				company = row.get("id").asLong();
			}
		}
		Api.data(superAdmin.post("/api/platform/companies/" + company + "/enter", Map.of()));
	}

	@Test
	void presetsBelongToTheSuperAdmin() {
		JsonNode kinds = Api.data(superAdmin.get("/api/platform/factory-kinds"));
		assertThat(strings(kinds, "key")).startsWith("pressing", "pomace", "packaging", "distribution");
		assertThat(strings(kinds.get(1).get("menu_keys"))).containsExactlyElementsOf(POMACE);
		assertThat(strings(Api.data(superAdmin.get("/api/platform/menus")), "key")).contains("orders", "quality");

		assertThat(api.get("/api/platform/factory-kinds").status()).isEqualTo(403);
		assertThat(api.get("/api/factories/" + AKHISAR + "/menus").status()).isEqualTo(403);
		assertThat(api.put("/api/factories/" + AKHISAR + "/kinds", Map.of("kind_keys", List.of("pomace"))).status())
			.isEqualTo(403);
	}

	@Test
	void aFactoryWithoutKindsShowsEveryMenu() {
		JsonNode setup = Api.data(superAdmin.get("/api/factories/" + AYVALIK + "/menus"));
		assertThat(setup.get("kinds")).isEmpty();
		assertThat(setup.get("menu_keys").isNull()).isTrue();
		assertThat(superAdmin.put("/api/factories/" + AYVALIK + "/menus", Map.of("menu_keys", List.of("orders")))
			.status()).isEqualTo(422);
		assertThat(choice(AYVALIK).get("menu_keys").isNull()).isTrue();
	}

	@Test
	void kindsSetTheMenusFromThePresetAndTheyCanBeTuned() {
		JsonNode setup = Api.data(superAdmin.put("/api/factories/" + AKHISAR + "/kinds",
			Map.of("kind_keys", List.of("pomace"))));
		assertThat(strings(setup.get("kinds"), "name")).containsExactly("Pirina");
		assertThat(strings(setup.get("menu_keys"))).containsExactlyElementsOf(POMACE);
		assertThat(setup.get("matches_preset").asBoolean()).isTrue();

		JsonNode akhisar = choice(AKHISAR);
		assertThat(strings(akhisar.get("kinds"), "key")).containsExactly("pomace");
		assertThat(strings(akhisar.get("menu_keys"))).doesNotContain("orders", "filling_runs");
		assertThat(strings(Api.data(api.get("/api/factories")), "code")).contains("AKH");

		// iki tur: presetlerin birlesimi
		setup = Api.data(superAdmin.put("/api/factories/" + AKHISAR + "/kinds",
			Map.of("kind_keys", List.of("pomace", "distribution"))));
		assertThat(strings(setup.get("menu_keys"))).contains("orders", "customers", "day_batches");

		setup = Api.data(superAdmin.put("/api/factories/" + AKHISAR + "/menus",
			Map.of("menu_keys", List.of("day_batches", "orders"))));
		assertThat(strings(setup.get("menu_keys"))).containsExactly("day_batches", "orders");
		assertThat(setup.get("matches_preset").asBoolean()).isFalse();
		assertThat(strings(choice(AKHISAR).get("menu_keys"))).containsExactly("day_batches", "orders");

		setup = Api.data(superAdmin.post("/api/factories/" + AKHISAR + "/menus/reset", Map.of()));
		assertThat(setup.get("matches_preset").asBoolean()).isTrue();

		Response unknown = superAdmin.put("/api/factories/" + AKHISAR + "/menus",
			Map.of("menu_keys", List.of("nope")));
		assertThat(unknown.status()).isEqualTo(422);

		// turler bosaltilinca butun menuler
		setup = Api.data(superAdmin.put("/api/factories/" + AKHISAR + "/kinds", Map.of("kind_keys", List.of())));
		assertThat(setup.get("menu_keys").isNull()).isTrue();
		assertThat(choice(AKHISAR).get("menu_keys").isNull()).isTrue();
	}

	@Test
	void aPresetChangeReachesAFactoryOnlyOnReset() {
		Api.data(superAdmin.put("/api/factories/" + AKHISAR + "/kinds", Map.of("kind_keys", List.of("distribution"))));
		JsonNode kind = Api.data(superAdmin.patch("/api/platform/factory-kinds/distribution",
			Map.of("menu_keys", List.of("orders", "customers", "materials"))));
		assertThat(strings(kind.get("menu_keys"))).containsExactly("materials", "orders", "customers");

		JsonNode setup = Api.data(superAdmin.get("/api/factories/" + AKHISAR + "/menus"));
		assertThat(strings(setup.get("menu_keys"))).doesNotContain("materials");
		assertThat(setup.get("matches_preset").asBoolean()).isFalse();

		setup = Api.data(superAdmin.post("/api/factories/" + AKHISAR + "/menus/reset", Map.of()));
		assertThat(strings(setup.get("menu_keys"))).containsExactly("materials", "orders", "customers");
		Api.data(superAdmin.put("/api/factories/" + AKHISAR + "/kinds", Map.of("kind_keys", List.of())));
	}

	@Test
	void theSuperAdminCanAddAKind() {
		Response created = superAdmin.post("/api/platform/factory-kinds",
			Map.of("key", "storage", "name", "Depo", "menu_keys", List.of("orders")));
		assertThat(created.status()).as(created.body()).isEqualTo(201);
		assertThat(superAdmin.post("/api/platform/factory-kinds",
			Map.of("key", "Bad Key", "name", "X", "menu_keys", List.of())).status()).isEqualTo(422);
		assertThat(superAdmin.post("/api/platform/factory-kinds",
			Map.of("key", "storage2", "name", "Depo", "menu_keys", List.of())).status()).isEqualTo(422);
		assertThat(api.post("/api/platform/factory-kinds",
			Map.of("key", "x1", "name", "X", "menu_keys", List.of())).status()).isEqualTo(403);
	}

	private JsonNode choice(long factoryId) {
		for (JsonNode row : Api.data(api.as(PLANNER).get("/api/me/factories"))) {
			if (row.get("id").asLong() == factoryId) {
				return row;
			}
		}
		throw new IllegalStateException("Fabrika yok: " + factoryId);
	}

	private static List<String> strings(JsonNode array, String field) {
		List<String> values = new ArrayList<>();
		array.forEach(node -> values.add(node.get(field).asString()));
		return values;
	}

	private static List<String> strings(JsonNode array) {
		List<String> values = new ArrayList<>();
		array.forEach(node -> values.add(node.asString()));
		return values;
	}

}
