package com.olivamore.api.factory;

import com.olivamore.api.support.Api;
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

	@LocalServerPort
	int port;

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
