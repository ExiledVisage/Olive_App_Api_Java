package com.olivamore.api.partner;

import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Firmalar (docs/FACTORY_NETWORK.md 2): alici, gonderici, nakliyeci rolleri; alici firmanin musteri kaydi
 * kendiliginden acilir, firma degisince guncellenir; vergi numarasi ayni bosta musteri varsa ona baglanir.
 * Yetkiler partner.view / partner.manage (admin hepsine sahip). Demo: Anadolu Zeytin Grubu.
 */
@ApiIntegrationTest
class PartnerIT {

	private static final String ADMIN = "admin@anadoluzeytin.test";
	private static final String PLANNER = "planner@anadoluzeytin.test";

	@LocalServerPort
	int port;

	private Api api;

	@BeforeEach
	void login() {
		api = Api.on(port).as(ADMIN);
	}

	@Test
	void aBuyerGetsACustomerThatFollowsThePartner() {
		JsonNode partner = Api.data(api.post("/api/partners", Map.of("name", "Ege Pirina A.Ş.", "code", "EGE",
			"tax_number", "1234567890", "phone", "0232 000 00 00", "city", "İzmir", "district", "Torbalı",
			"is_buyer", true, "is_sender", true,
			"sites", List.of(Map.of("name", "Torbalı tesisi", "city", "İzmir", "latitude", 38.15, "longitude", 27.36)))));
		assertThat(partner.get("is_buyer").asBoolean()).isTrue();
		assertThat(partner.get("is_carrier").asBoolean()).isFalse();
		assertThat(partner.get("sites")).hasSize(1);
		long customerId = partner.get("customer_id").asLong();
		assertThat(customerId).isPositive();

		JsonNode customer = Api.data(api.get("/api/customers/" + customerId));
		assertThat(customer.get("name").asString()).isEqualTo("Ege Pirina A.Ş.");
		assertThat(customer.get("tax_number").asString()).isEqualTo("1234567890");
		assertThat(Api.data(api.get("/api/customers/" + customerId + "/addresses")).get(0).get("city").asString())
			.isEqualTo("İzmir");

		long id = partner.get("id").asLong();
		Api.data(api.patch("/api/partners/" + id, Map.of("name", "Ege Pirina Sanayi A.Ş.")));
		assertThat(Api.data(api.get("/api/customers/" + customerId)).get("name").asString())
			.isEqualTo("Ege Pirina Sanayi A.Ş.");

		// alicilik kalkinca musteri kalir, geri gelince ayni musteri
		Api.data(api.patch("/api/partners/" + id, Map.of("is_buyer", false)));
		assertThat(api.get("/api/customers/" + customerId).status()).isEqualTo(200);
		assertThat(Api.data(api.patch("/api/partners/" + id, Map.of("is_buyer", true))).get("customer_id").asLong())
			.isEqualTo(customerId);
	}

	@Test
	void aBuyerIsLinkedToTheCustomerWithItsTaxNumber() {
		long customerId = Api.id(api.post("/api/customers", Map.of("name", "Marmara Gıda", "tax_number",
			"9876543210")));
		JsonNode partner = Api.data(api.post("/api/partners", Map.of("name", "Marmara Gıda Ltd.", "code", "MRM",
			"tax_number", "9876543210", "is_buyer", true)));
		assertThat(partner.get("customer_id").asLong()).isEqualTo(customerId);

		// ayni vergi numarali ikinci firma baglanmis musteriyi almaz
		JsonNode second = Api.data(api.post("/api/partners", Map.of("name", "Marmara Şube", "code", "MRM2",
			"tax_number", "9876543210", "is_buyer", true)));
		assertThat(second.get("customer_id").asLong()).isNotEqualTo(customerId);
	}

	@Test
	void aPartnerWithoutTheBuyerRoleHasNoCustomer() {
		JsonNode carrier = Api.data(api.post("/api/partners", Map.of("name", "Hızlı Nakliyat", "code", "HZL",
			"is_carrier", true)));
		assertThat(carrier.get("customer_id").isNull()).isTrue();

		Api.data(api.post("/api/partners", Map.of("name", "Kuzey Yağ", "code", "KZY", "is_sender", true)));
		assertThat(codes(api.get("/api/partners?role=carrier"))).containsExactly("HZL");
		assertThat(codes(api.get("/api/partners?role=sender"))).containsExactly("KZY");
		assertThat(codes(api.get("/api/partners?search=kuzey"))).containsExactly("KZY");
		assertThat(api.get("/api/partners?role=driver").status()).isEqualTo(422);
	}

	@Test
	void sitesAndValidation() {
		long id = Api.id(api.post("/api/partners", Map.of("name", "Güney Paketleme", "code", "GNY")));
		assertThat(api.post("/api/partners", Map.of("name", "Başka", "code", "GNY")).status()).isEqualTo(422);
		assertThat(api.post("/api/partners", Map.of("name", "Başka", "code", "BSK", "tax_number", "12"))
			.status()).isEqualTo(422);

		long siteId = Api.id(api.post("/api/partners/" + id + "/sites", Map.of("name", "Depo", "city", "Mersin")));
		Map<String, Object> clear = new HashMap<>();
		clear.put("city", null);
		clear.put("name", "Ana depo");
		JsonNode site = Api.data(api.patch("/api/partners/" + id + "/sites/" + siteId, clear));
		assertThat(site.get("name").asString()).isEqualTo("Ana depo");
		assertThat(site.get("city").isNull()).isTrue();
		assertThat(api.post("/api/partners/" + id + "/sites", Map.of("name", "X", "latitude", 120)).status())
			.isEqualTo(422);

		long other = Api.id(api.post("/api/partners", Map.of("name", "Diğer", "code", "DGR")));
		assertThat(api.delete("/api/partners/" + other + "/sites/" + siteId).status()).isEqualTo(404);
		assertThat(api.delete("/api/partners/" + id + "/sites/" + siteId).status()).isEqualTo(200);
		assertThat(Api.data(api.get("/api/partners/" + id)).get("sites")).isEmpty();
		assertThat(api.delete("/api/partners/" + id).status()).isEqualTo(200);
		assertThat(api.get("/api/partners/" + id).status()).isEqualTo(404);
	}

	@Test
	void partnersNeedThePartnerPermissions() {
		Api planner = api.as(PLANNER);
		assertThat(planner.get("/api/partners").status()).isEqualTo(403);
		assertThat(planner.post("/api/partners", Map.of("name", "X", "code", "X")).status()).isEqualTo(403);
	}

	private static List<String> codes(com.olivamore.api.support.ApiClient.Response response) {
		List<String> codes = new ArrayList<>();
		Api.data(response).forEach(row -> codes.add(row.get("code").asString()));
		return codes;
	}

}
