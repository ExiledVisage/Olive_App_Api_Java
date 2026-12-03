package com.olivamore.api.factory;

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
 * Fabrika ayrimi (docs/MULTI_TENANCY.md): kullanici girebildigi fabrikalari gorur, baska fabrikaya giremez;
 * fabrikanin verisi (tanklar) yalniz o fabrikada gorunur ve yeni kayit secili fabrikaya yazilir. Demo veride iki
 * fabrikali Anadolu Zeytin Grubu: Ayvalik (1) ve Akhisar (2) ayni tanimlarla (kodlar ayni, kayitlar ayri);
 * planlayici iki fabrikada, operator yalniz kendi fabrikasinda, admin ve gida muhendisi (factory.all) her yerde.
 */
@ApiIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FactoryIsolationIT {

	private static final long AYVALIK = 1;
	private static final long AKHISAR = 2;
	private static final String ADMIN = "admin@anadoluzeytin.test";
	private static final String PLANNER = "planner@anadoluzeytin.test";
	private static final String OPERATOR = "operator1.ayvalik@anadoluzeytin.test";
	private static final String ENGINEER = "muhendis@anadoluzeytin.test";

	@LocalServerPort
	int port;

	private Api api;

	@BeforeAll
	void setUp() {
		api = Api.on(port).as(ADMIN);
	}

	@Test
	void usersSeeTheFactoriesTheyCanEnter() {
		assertThat(codes(api.as(OPERATOR).get("/api/me/factories"))).containsExactly("AYV");
		assertThat(codes(api.as(PLANNER).get("/api/me/factories"))).containsExactly("AKH", "AYV");
		assertThat(codes(api.as(ENGINEER).get("/api/me/factories"))).containsExactly("AKH", "AYV");
		assertThat(codes(api.get("/api/me/factories"))).containsExactly("AKH", "AYV");
	}

	@Test
	void aFactoryShowsOnlyItsOwnData() {
		List<Long> ayvalik = tankIds(api.inFactory(AYVALIK));
		List<Long> akhisar = tankIds(api.inFactory(AKHISAR));
		assertThat(ayvalik).isNotEmpty().doesNotContainAnyElementsOf(akhisar);
		assertThat(akhisar).isNotEmpty();
		// planlayicinin iki fabrikasi var: secmeden fabrikanin verisi bos
		assertThat(tankIds(api.as(PLANNER).inFactory(null))).isEmpty();
		// operatorun tek fabrikasi: basliksiz da o
		assertThat(tankIds(api.as(OPERATOR).inFactory(null))).containsExactlyElementsOf(ayvalik);
	}

	@Test
	void aUserCannotEnterAnotherFactory() {
		Response response = api.as(OPERATOR).inFactory(AKHISAR).get("/api/storage-units");
		assertThat(response.status()).isEqualTo(403);
		assertThat(api.as(OPERATOR).inFactory(99L).get("/api/storage-units").status()).isEqualTo(403);
		assertThat(api.as(PLANNER).inFactory(AKHISAR).get("/api/storage-units").status()).isEqualTo(200);
	}

	@Test
	void newRecordsGoToTheSelectedFactoryAndCodesRepeatAcrossFactories() {
		Map<String, Object> tank = Map.of("name", "Ayrim Tanki", "code", "AYRIM-1", "capacity", 500,
			"capacity_unit", "KG");
		long inAkhisar = Api.id(api.inFactory(AKHISAR).post("/api/storage-units", tank));
		assertThat(api.inFactory(AKHISAR).get("/api/storage-units/" + inAkhisar).status()).isEqualTo(200);
		assertThat(api.inFactory(AYVALIK).get("/api/storage-units/" + inAkhisar).status()).isEqualTo(404);
		// ayni kod obur fabrikada da kullanilabilir
		assertThat(api.inFactory(AYVALIK).post("/api/storage-units", tank).status()).isEqualTo(201);
		assertThat(api.inFactory(AKHISAR).post("/api/storage-units", tank).status()).isEqualTo(422);
	}

	@Test
	void factoriesAreManagedAndAssignedToUsers() {
		long created = Api.id(api.post("/api/factories", Map.of("name", "Edremit", "code", "edr")));
		assertThat(Api.data(api.get("/api/factories/" + created)).get("code").asString()).isEqualTo("EDR");
		assertThat(api.post("/api/factories", Map.of("name", "Edremit 2", "code", "EDR")).status())
			.isEqualTo(422);
		assertThat(api.as(OPERATOR).get("/api/factories").status()).isEqualTo(403);

		long operator = userId(OPERATOR);
		Api.data(api.put("/api/users/" + operator + "/factories", Map.of("factory_ids", List.of(AYVALIK, created))));
		assertThat(codes(api.as(OPERATOR).get("/api/me/factories"))).containsExactly("AYV", "EDR");

		api.put("/api/factories/" + created, Map.of("is_active", false));
		assertThat(codes(api.as(OPERATOR).get("/api/me/factories"))).containsExactly("AYV");
		assertThat(api.as(OPERATOR).inFactory(created).get("/api/storage-units").status()).isEqualTo(403);
		Api.data(api.put("/api/users/" + operator + "/factories", Map.of("factory_ids", List.of(AYVALIK))));
	}

	private long userId(String email) {
		for (JsonNode user : Api.data(api.get("/api/users"))) {
			if (user.get("email").asString().equals(email)) {
				return user.get("id").asLong();
			}
		}
		throw new IllegalStateException(email);
	}

	private static List<String> codes(Response response) {
		List<String> codes = new ArrayList<>();
		Api.data(response).forEach(f -> codes.add(f.get("code").asString()));
		return codes;
	}

	private static List<Long> tankIds(Api api) {
		List<Long> ids = new ArrayList<>();
		Api.data(api.get("/api/storage-units")).forEach(unit -> ids.add(unit.get("id").asLong()));
		return ids;
	}

}
