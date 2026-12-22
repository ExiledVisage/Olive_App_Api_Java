package com.olivamore.api.factory;

import com.olivamore.api.devdata.DemoDataSeeder;
import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiIntegrationTest;
import com.olivamore.api.support.DemoSnapshot;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sirket geneli (docs/COMPANY_OVERVIEW.md 1. asama): {@code company.overview} izni olan fabrika secmeden sirketin
 * butun fabrikalarini haritadaki yerleriyle gorur; izni olmayan goremez. Demo veride iki fabrikali Anadolu Zeytin
 * Grubu; genel mudur ({@code gm}) ayri rolde, admin her izinle.
 */
@ApiIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CompanyOverviewIT {

	private static final String ADMIN = "admin@anadoluzeytin.test";
	private static final String GM = "gm@anadoluzeytin.test";
	private static final String PLANNER = "planner@anadoluzeytin.test";
	private static final String GUARD = "bekci.ayvalik@anadoluzeytin.test";

	@LocalServerPort
	int port;

	@Autowired
	DemoDataSeeder seeder;

	private Api api;

	@BeforeAll
	void setUp() {
		api = Api.on(port).as(ADMIN);
	}

	@Test
	void theGeneralManagerSeesEveryFactoryWithoutChoosingOne() {
		JsonNode company = Api.data(api.as(GM).inFactory(null).get("/api/company/factories"));
		assertThat(company.get("name").asText()).isEqualTo("Anadolu Zeytin Grubu");
		assertThat(codes(company)).containsExactly("AKH", "AYV");
		JsonNode ayvalik = company.get("factories").get(1);
		assertThat(ayvalik.get("latitude").asDouble()).isBetween(39.0, 40.0);
		assertThat(ayvalik.get("longitude").asDouble()).isBetween(26.0, 27.0);
		assertThat(api.as(GM).inFactory(null).get("/api/me/factories").status()).isEqualTo(200);
	}

	@Test
	void onlyTheOverviewPermissionOpensIt() {
		assertThat(api.as(PLANNER).inFactory(null).get("/api/company/factories").status()).isEqualTo(403);
		assertThat(api.inFactory(null).get("/api/company/factories").status()).isEqualTo(200);
		// fabrika basligi verilse de butun fabrikalar
		assertThat(codes(Api.data(api.inFactory(1L).get("/api/company/factories")))).hasSize(2);
	}

	@Test
	void aFactoryKeepsItsPlaceAndBothCoordinatesGoTogether() {
		long id = Api.id(api.post("/api/factories", Map.of("name", "Konum Fabrikasi", "code", "KNM",
			"latitude", 38.5, "longitude", 27.1)));
		assertThat(api.put("/api/factories/" + id, Map.of("name", "Konum Fabrikasi 2")).status()).isEqualTo(200);
		JsonNode factory = Api.data(api.get("/api/factories/" + id));
		assertThat(factory.get("latitude").asDouble()).isEqualTo(38.5);
		assertThat(api.put("/api/factories/" + id, Map.of("latitude", 38.6)).status()).isEqualTo(422);
		assertThat(api.put("/api/factories/" + id, Map.of("is_active", false)).status()).isEqualTo(200);
	}

	@Test
	void theTodayPageCoversEveryFactoryAndLabelsEachEvent() {
		// bugunun bir olayi: izin talebi (fabrikasiz, sirketin)
		String worker = "operator1.ayvalik@anadoluzeytin.test";
		assertThat(api.as(worker).inFactory(null).post("/api/leave/me/requests",
			Map.of("kind", "annual", "start_date", "2031-05-05", "end_date", "2031-05-06")).status()).isEqualTo(201);
		JsonNode today = Api.data(api.as(GM).inFactory(null).get("/api/company/today"));
		assertThat(today.get("company").asText()).isEqualTo("Anadolu Zeytin Grubu");
		JsonNode totals = today.get("totals");
		for (String field : List.of("olive_kg", "completed_batches", "filled_units", "trips_departed",
			"vehicles_on_road", "at_work", "on_leave")) {
			assertThat(totals.has(field)).as(field).isTrue();
		}
		List<Long> factoryIds = new ArrayList<>();
		for (JsonNode factory : today.get("factories")) {
			factoryIds.add(factory.get("id").asLong());
			assertThat(factory.has("active_batches")).isTrue();
			assertThat(factory.has("at_work")).isTrue();
		}
		assertThat(factoryIds).hasSize(2);
		JsonNode leave = null;
		for (JsonNode event : today.get("events")) {
			if (event.get("kind").asText().equals("leave_requested")) {
				leave = event;
			}
		}
		assertThat(leave).as("izin talebi akista").isNotNull();
		assertThat(leave.get("status").asText()).isEqualTo("annual");
		assertThat(leave.get("quantity").asDouble()).isPositive();
		assertThat(leave.hasNonNull("factory_id")).isFalse();
		String previous = null;
		for (JsonNode event : today.get("events")) {
			if (event.hasNonNull("factory_id")) {
				assertThat(factoryIds).contains(event.get("factory_id").asLong());
			}
			String at = event.get("at").asText();
			assertThat(previous == null || previous.compareTo(at) >= 0).as("en yeni once").isTrue();
			previous = at;
		}
		// bugunun olmayan bir gunu bos ama yapisi ayni
		JsonNode old = Api.data(api.as(GM).inFactory(null).get("/api/company/today?date=2001-01-01"));
		assertThat(old.get("totals").get("olive_kg").asDouble()).isZero();
		assertThat(old.get("events")).isEmpty();
		assertThat(api.as(PLANNER).inFactory(null).get("/api/company/today").status()).isEqualTo(403);
	}

	@Test
	void aSectionWithoutItsViewPermissionIsLeftOutNotEmpty() {
		JsonNode guard = role("guard");
		long id = guard.get("id").asLong();
		List<String> permissions = new ArrayList<>();
		guard.get("permissions").forEach(p -> permissions.add(p.asText()));
		List<String> widened = new ArrayList<>(permissions);
		widened.add("company.overview");
		assertThat(api.put("/api/roles/" + id, Map.of("name", "guard", "permissions", widened)).status()).isEqualTo(200);
		try {
			JsonNode today = Api.data(api.as(GUARD).inFactory(null).get("/api/company/today"));
			assertThat(today.get("totals").size()).isZero();
			assertThat(today.get("events")).isEmpty();
			JsonNode factory = today.get("factories").get(0);
			assertThat(factory.has("name")).isTrue();
			assertThat(factory.has("active_batches")).isFalse();
			assertThat(factory.has("at_work")).isFalse();
			// Firmalar: tedarikci, musteri ve firma gorme izni yok, liste bos
			assertThat(Api.data(api.as(GUARD).inFactory(null).get("/api/company/partners")).get("partners")).isEmpty();
			// Satis ve stok: bolumler yok
			assertThat(Api.data(api.as(GUARD).inFactory(null).get("/api/company/sales")).size()).isZero();
			// Uyarilar: hicbir turun gorme izni yok
			assertThat(Api.data(api.as(GUARD).inFactory(null).get("/api/company/alerts")).get("alerts")).isEmpty();
		} finally {
			api.put("/api/roles/" + id, Map.of("name", "guard", "permissions", permissions));
		}
	}

	@Test
	void everyVehicleAndDriverOfTheCompanyWithoutAFactory() {
		// fabrika agi (arac, sofor, sefer) demo verisinde ayri adim
		seeder.network(DemoSnapshot.LAST_DAY, port, DemoDataSeeder.TEST_COMPANIES);
		// kurulum oturumlari dusurur: yeni token onbellegi
		api = Api.on(port).as(ADMIN);
		JsonNode vehicles = Api.data(api.as(GM).inFactory(null).get("/api/company/vehicles"));
		assertThat(vehicles).isNotEmpty();
		java.util.Set<Long> homes = new java.util.HashSet<>();
		for (JsonNode vehicle : vehicles) {
			assertThat(vehicle.get("here").asBoolean()).isTrue();
			assertThat(vehicle.get("state").asText()).isIn("on_road", "arrived", "returning", "boarded", "idle");
			if (vehicle.hasNonNull("factory_id")) {
				homes.add(vehicle.get("factory_id").asLong());
			}
		}
		assertThat(homes).as("iki fabrikanin araclari").hasSize(2);
		assertThat(vehicles.findValuesAsString("state")).contains("on_road");

		JsonNode drivers = Api.data(api.as(GM).inFactory(null).get("/api/company/drivers"));
		assertThat(drivers).isNotEmpty();
		int previous = -1;
		List<String> order = List.of("on_road", "arrived", "returning", "boarded", "at_work", "on_leave", "off");
		for (JsonNode driver : drivers) {
			int index = order.indexOf(driver.get("state").asText());
			assertThat(index).as(driver.toString()).isGreaterThanOrEqualTo(previous);
			previous = index;
			if (index <= 3) {
				assertThat(driver.hasNonNull("plate")).as(driver.toString()).isTrue();
			}
		}
		// fabrika paneli eskisi gibi: fabrika secmeden acilmaz
		assertThat(api.as(GM).inFactory(null).get("/api/vehicle-statuses").status()).isEqualTo(422);
		assertThat(api.as(PLANNER).inFactory(null).get("/api/company/vehicles").status()).isEqualTo(403);
	}

	@Test
	void theVehiclePagesNeedTheVehiclePermissionToo() {
		JsonNode guard = role("guard");
		long id = guard.get("id").asLong();
		List<String> permissions = new ArrayList<>();
		guard.get("permissions").forEach(p -> permissions.add(p.asText()));
		List<String> widened = new ArrayList<>(permissions);
		widened.add("company.overview");
		assertThat(api.put("/api/roles/" + id, Map.of("name", "guard", "permissions", widened)).status()).isEqualTo(200);
		try {
			assertThat(api.as(GUARD).inFactory(null).get("/api/company/vehicles").status()).isEqualTo(403);
			assertThat(api.as(GUARD).inFactory(null).get("/api/company/drivers").status()).isEqualTo(403);
		} finally {
			api.put("/api/roles/" + id, Map.of("name", "guard", "permissions", permissions));
		}
	}

	@Test
	void everyoneWithTheirStateAndFactoryCounts() {
		JsonNode before = Api.data(api.as(GM).inFactory(null).get("/api/company/people"));
		// Ayvalik'ta calisan, su an iceride olmayan biri elle iceri alinir
		JsonNode worker = null;
		for (JsonNode person : before.get("people")) {
			List<String> factories = new ArrayList<>();
			person.get("factories").forEach(f -> factories.add(f.asText()));
			if (factories.equals(List.of("Ayvalık")) && !person.get("state").asText().equals("in")) {
				worker = person;
				break;
			}
		}
		assertThat(worker).as("Ayvalik calisani").isNotNull();
		String at = com.olivamore.api.shared.time.Timestamps.now().minusMinutes(10)
			.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString();
		assertThat(api.inFactory(1L).post("/api/attendance/events", Map.of("user_id", worker.get("id").asLong(),
			"kind", "in", "occurred_at", at, "note", "Sirket geneli testi")).status()).isEqualTo(201);

		JsonNode people = Api.data(api.as(GM).inFactory(null).get("/api/company/people"));
		int total = 0;
		for (String state : List.of("in", "leave", "out", "absent", "expected", "none")) {
			total += people.get("counts").get(state).asInt();
		}
		assertThat(total).isEqualTo(people.get("people").size());
		assertThat(people.get("factories")).hasSize(2);
		JsonNode inside = null;
		int previous = -1;
		List<String> order = List.of("in", "leave", "out", "absent", "expected", "none");
		for (JsonNode person : people.get("people")) {
			int index = order.indexOf(person.get("state").asText());
			assertThat(index).isGreaterThanOrEqualTo(previous);
			previous = index;
			if (person.get("id").asLong() == worker.get("id").asLong()) {
				inside = person;
			}
		}
		assertThat(inside.get("state").asText()).isEqualTo("in");
		assertThat(inside.get("factory").asText()).isEqualTo("Ayvalık");
		JsonNode ayvalik = people.get("factories").get(1);
		assertThat(ayvalik.get("name").asText()).isEqualTo("Ayvalık");
		assertThat(ayvalik.get("counts").get("in").asInt()).isPositive();

		JsonNode hours = Api.data(api.as(GM).inFactory(null).get("/api/company/people/hours"));
		assertThat(hours).hasSize(7);
		assertThat(api.as(GM).inFactory(null).get("/api/company/people/hours?from=2026-01-10&to=2026-01-01").status())
			.isEqualTo(422);
		assertThat(api.as(PLANNER).inFactory(null).get("/api/company/people").status()).isEqualTo(403);
		// izin talepleri sirketin: fabrika secmeden de
		assertThat(api.as(GM).inFactory(null).get("/api/leave/requests").status()).isEqualTo(200);
	}

	@Test
	void factoriesSideBySideForThePeriod() {
		String to = DemoSnapshot.LAST_DAY.toString();
		String from = DemoSnapshot.LAST_DAY.minusDays(400).toString();
		JsonNode compare = Api.data(api.as(GM).inFactory(null)
			.get("/api/company/factories/compare?from=" + from + "&to=" + to));
		assertThat(compare.get("from").asText()).isEqualTo(from);
		JsonNode factories = compare.get("factories");
		assertThat(factories).hasSize(2);
		double olive = 0;
		double oil = 0;
		for (JsonNode factory : factories) {
			olive += factory.path("olive_kg").asDouble();
			oil += factory.path("oil_kg").asDouble();
			assertThat(factory.get("staff").asInt()).isPositive();
			assertThat(factory.has("at_work")).isTrue();
		}
		assertThat(olive).isPositive();
		assertThat(oil).isPositive();
		assertThat(compare.get("company").get("olive_kg").asDouble()).isCloseTo(olive, org.assertj.core.data.Offset.offset(1.0));
		assertThat(compare.get("company").get("oil_kg").asDouble()).isCloseTo(oil, org.assertj.core.data.Offset.offset(1.0));
		JsonNode yielding = null;
		for (JsonNode factory : factories) {
			if (factory.has("yield_pct")) {
				yielding = factory;
			}
		}
		assertThat(yielding.get("yield_pct").asDouble()).isBetween(1.0, 60.0);

		// Bos donem: olcu yok, kadro var
		JsonNode empty = Api.data(api.as(GM).inFactory(null)
			.get("/api/company/factories/compare?from=2001-01-01&to=2001-01-31"));
		assertThat(empty.get("factories").get(0).has("oil_kg")).isFalse();
		assertThat(empty.get("company").has("oil_kg")).isFalse();
		assertThat(api.as(GM).inFactory(null).get("/api/company/factories/compare?from=2001-02-01&to=2001-01-01")
			.status()).isEqualTo(422);
		assertThat(api.as(PLANNER).inFactory(null).get("/api/company/factories/compare?from=" + from + "&to=" + to)
			.status()).isEqualTo(403);
	}

	@Test
	void suppliersCustomersAndCarriersAcrossFactories() {
		JsonNode all = Api.data(api.as(GM).inFactory(null).get("/api/company/partners"));
		assertThat(all.get("season").asText()).endsWith("-10-01");
		List<String> kinds = new ArrayList<>();
		all.get("partners").forEach(p -> kinds.add(p.get("kind").asText()));
		assertThat(kinds).contains("supplier", "customer");
		JsonNode top = all.get("partners").get(0);
		assertThat(top.get("kind").asText()).isEqualTo("supplier");
		assertThat(top.get("olive_kg").asDouble()).isPositive();
		assertThat(top.get("factories")).isNotEmpty();
		assertThat(top.has("last_delivery")).isTrue();

		JsonNode customers = Api.data(api.as(GM).inFactory(null).get("/api/company/partners?kind=customer"))
			.get("partners");
		assertThat(customers).isNotEmpty();
		customers.forEach(c -> assertThat(c.get("kind").asText()).isEqualTo("customer"));
		String name = customers.get(0).get("name").asText();
		JsonNode found = Api.data(api.as(GM).inFactory(null).get("/api/company/partners?q="
			+ java.net.URLEncoder.encode(name.substring(0, Math.min(name.length(), 5)).toUpperCase(java.util.Locale.ROOT),
				java.nio.charset.StandardCharsets.UTF_8))).get("partners");
		assertThat(found).isNotEmpty();
		assertThat(found.size()).isLessThan(all.get("partners").size());

		assertThat(api.as(GM).inFactory(null).get("/api/company/partners?kind=x").status()).isEqualTo(422);
		assertThat(api.as(PLANNER).inFactory(null).get("/api/company/partners").status()).isEqualTo(403);
	}

	@Test
	void openOrdersStockAcrossFactoriesAndShops() {
		JsonNode sales = Api.data(api.as(GM).inFactory(null).get("/api/company/sales"));
		JsonNode orders = sales.get("orders");
		int byStatus = 0;
		for (JsonNode count : orders.get("by_status")) {
			byStatus += count.asInt();
		}
		assertThat(byStatus).isEqualTo(orders.get("count").asInt());
		int byFactory = 0;
		for (JsonNode factory : orders.get("by_factory")) {
			byFactory += factory.get("count").asInt();
		}
		assertThat(byFactory).isEqualTo(orders.get("count").asInt());
		assertThat(orders.get("by_status").has("delivered")).isFalse();

		assertThat(sales.get("products")).isNotEmpty();
		for (JsonNode product : sales.get("products")) {
			double parts = 0;
			for (JsonNode part : product.get("factories")) {
				parts += part.get("quantity").asDouble();
			}
			assertThat(parts).isEqualTo(product.get("total").asDouble());
			if (product.has("days_left")) {
				assertThat(product.get("low").asBoolean()).isEqualTo(product.get("days_left").asInt() < 14);
			}
		}
		assertThat(sales.get("bulk")).isNotEmpty();
		assertThat(sales.get("bulk").get(0).get("total").asDouble()).isPositive();
		assertThat(sales.has("shops")).isTrue();
		assertThat(api.as(PLANNER).inFactory(null).get("/api/company/sales").status()).isEqualTo(403);
	}

	@Test
	void alertsGroupedWithWhereToGo() {
		long type = Api.data(api.inFactory(null).get("/api/vehicle-types")).get(0).get("id").asLong();
		java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
		long vehicle = Api.id(api.inFactory(null).post("/api/vehicles", Map.of("plate", "45 UYR 10", "vehicle_type_id",
			type, "owner_type", "company", "inspection_until", today.plusDays(10).toString(), "insurance_until",
			today.plusYears(1).toString())));

		JsonNode body = Api.data(api.as(GM).inFactory(null).get("/api/company/alerts"));
		JsonNode alerts = body.get("alerts");
		int total = 0;
		for (JsonNode count : body.get("counts")) {
			total += count.asInt();
		}
		assertThat(total).isEqualTo(alerts.size());
		List<String> groups = List.of("urgent", "approval", "upcoming");
		int previous = 0;
		JsonNode inspection = null;
		for (JsonNode alert : alerts) {
			int index = groups.indexOf(alert.get("group").asText());
			assertThat(index).as(alert.toString()).isGreaterThanOrEqualTo(previous);
			previous = index;
			if (alert.get("kind").asText().equals("vehicle_document") && alert.get("ref_id").asLong() == vehicle) {
				assertThat(alert.get("detail").asText()).as("sigorta bir yil sonra, uyari yok").isEqualTo("inspection");
				inspection = alert;
			}
			if (alert.get("kind").asText().equals("tank_full")) {
				assertThat(alert.get("quantity").asInt()).isGreaterThanOrEqualTo(90);
				assertThat(alert.hasNonNull("factory_id")).isTrue();
			}
			if (alert.get("kind").asText().equals("analysis_pending")) {
				assertThat(alert.hasNonNull("factory")).isTrue();
			}
		}
		assertThat(inspection).isNotNull();
		assertThat(inspection.get("group").asText()).isEqualTo("upcoming");
		assertThat(inspection.get("quantity").asInt()).isEqualTo(10);
		assertThat(inspection.get("date").asText()).isEqualTo(today.plusDays(10).toString());

		assertThat(api.as(PLANNER).inFactory(null).get("/api/company/alerts").status()).isEqualTo(403);
	}

	private JsonNode role(String name) {
		for (JsonNode role : Api.data(api.inFactory(null).get("/api/roles"))) {
			if (role.get("name").asText().equals(name)) {
				return role;
			}
		}
		throw new IllegalStateException("rol yok: " + name);
	}

	private static List<String> codes(JsonNode company) {
		List<String> codes = new ArrayList<>();
		for (JsonNode factory : company.get("factories")) {
			if (factory.get("is_active").asBoolean()) {
				codes.add(factory.get("code").asText());
			}
		}
		return codes;
	}

}
