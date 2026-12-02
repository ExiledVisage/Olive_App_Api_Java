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
 * fabrikanin verisi (tanklar) yalniz o fabrikada gorunur ve yeni kayit secili fabrikaya yazilir. Demo veride Merkez
 * (1) butun akisi, Ayvalik (2) bir tanki tasir; planlayici iki fabrikada, operator yalniz Merkez'de, admin ve gida
 * muhendisi (factory.all) her yerde.
 */
@ApiIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FactoryIsolationIT {

	private static final long MAIN = 1;
	private static final long AYVALIK = 2;
	private static final String PLANNER = "planner@olivamore.com";
	private static final String OPERATOR = "operator1@olivamore.com";
	private static final String ENGINEER = "muhendis@olivamore.com";

	@LocalServerPort
	int port;

	private Api api;

	@BeforeAll
	void setUp() {
		api = Api.on(port);
	}

	@Test
	void usersSeeTheFactoriesTheyCanEnter() {
		assertThat(codes(api.as(OPERATOR).get("/api/me/factories"))).containsExactly("MRK");
		assertThat(codes(api.as(PLANNER).get("/api/me/factories"))).containsExactly("AYV", "MRK");
		assertThat(codes(api.as(ENGINEER).get("/api/me/factories"))).containsExactly("AYV", "MRK");
		assertThat(codes(api.get("/api/me/factories"))).containsExactly("AYV", "MRK");
	}

	@Test
	void aFactoryShowsOnlyItsOwnData() {
		assertThat(tankCodes(api.inFactory(AYVALIK))).containsExactly("FILL-AYV-01");
		assertThat(tankCodes(api.inFactory(MAIN))).isNotEmpty().doesNotContain("FILL-AYV-01");
		// planlayicinin iki fabrikasi var: secmeden fabrikanin verisi bos
		assertThat(tankCodes(api.as(PLANNER).inFactory(null))).isEmpty();
		// operatorun tek fabrikasi: basliksiz da o
		assertThat(tankCodes(api.as(OPERATOR).inFactory(null))).isNotEmpty().doesNotContain("FILL-AYV-01");
	}

	@Test
	void aUserCannotEnterAnotherFactory() {
		Response response = api.as(OPERATOR).inFactory(AYVALIK).get("/api/storage-units");
		assertThat(response.status()).isEqualTo(403);
		assertThat(api.as(OPERATOR).inFactory(99L).get("/api/storage-units").status()).isEqualTo(403);
		assertThat(api.as(PLANNER).inFactory(AYVALIK).get("/api/storage-units").status()).isEqualTo(200);
	}

	@Test
	void newRecordsGoToTheSelectedFactoryAndCodesRepeatAcrossFactories() {
		Map<String, Object> tank = Map.of("name", "Ayrim Tanki", "code", "AYRIM-1", "capacity", 500,
			"capacity_unit", "KG");
		long inAyvalik = Api.id(api.inFactory(AYVALIK).post("/api/storage-units", tank));
		assertThat(api.inFactory(AYVALIK).get("/api/storage-units/" + inAyvalik).status()).isEqualTo(200);
		assertThat(api.inFactory(MAIN).get("/api/storage-units/" + inAyvalik).status()).isEqualTo(404);
		// ayni kod obur fabrikada da kullanilabilir
		assertThat(api.inFactory(MAIN).post("/api/storage-units", tank).status()).isEqualTo(201);
		assertThat(api.inFactory(AYVALIK).post("/api/storage-units", tank).status()).isEqualTo(422);
	}

	@Test
	void factoriesAreManagedAndAssignedToUsers() {
		long created = Api.id(api.post("/api/factories", Map.of("name", "Edremit", "code", "edr")));
		assertThat(Api.data(api.get("/api/factories/" + created)).get("code").asString()).isEqualTo("EDR");
		assertThat(api.post("/api/factories", Map.of("name", "Edremit 2", "code", "EDR")).status())
			.isEqualTo(422);
		assertThat(api.as(OPERATOR).get("/api/factories").status()).isEqualTo(403);

		long operator = 2;
		Api.data(api.put("/api/users/" + operator + "/factories", Map.of("factory_ids", List.of(MAIN, created))));
		assertThat(codes(api.as(OPERATOR).get("/api/me/factories"))).containsExactly("EDR", "MRK");

		api.put("/api/factories/" + created, Map.of("is_active", false));
		assertThat(codes(api.as(OPERATOR).get("/api/me/factories"))).containsExactly("MRK");
		assertThat(api.as(OPERATOR).inFactory(created).get("/api/storage-units").status()).isEqualTo(403);
		Api.data(api.put("/api/users/" + operator + "/factories", Map.of("factory_ids", List.of(MAIN))));
	}

	private static List<String> codes(Response response) {
		List<String> codes = new ArrayList<>();
		Api.data(response).forEach(f -> codes.add(f.get("code").asString()));
		return codes;
	}

	private static List<String> tankCodes(Api api) {
		Response response = api.get("/api/storage-units");
		JsonNode data = Api.data(response);
		List<String> codes = new ArrayList<>();
		data.forEach(unit -> codes.add(unit.get("code").asString()));
		return codes;
	}

}
