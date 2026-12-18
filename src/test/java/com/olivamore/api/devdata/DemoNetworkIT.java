package com.olivamore.api.devdata;

import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiIntegrationTest;
import com.olivamore.api.support.DemoSnapshot;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Demo fabrika agi (docs/FACTORY_NETWORK.md 11): seed'in son adimi her halde sevkiyat, toplama ve rota birakir,
 * soforler giris yapip seferlerini gorur.
 */
@ApiIntegrationTest
class DemoNetworkIT {

	@LocalServerPort
	int port;

	@Autowired
	DemoDataSeeder seeder;

	@Test
	void theNetworkStepFillsShipmentsPickupsAndRoutes() {
		seeder.network(DemoSnapshot.LAST_DAY, port, DemoDataSeeder.TEST_COMPANIES);

		Api admin = Api.on(port).as("admin@anadoluzeytin.test");
		Api ayvalik = admin.inFactory(1L);
		Api akhisar = admin.inFactory(2L);
		assertThat(Api.data(admin.get("/api/vehicles"))).hasSize(5);
		assertThat(Api.data(admin.get("/api/partners"))).hasSize(3);
		assertThat(strings(Api.data(ayvalik.get("/api/shipments?direction=outgoing")), "status"))
			.contains("preparing", "in_transit", "delivered");
		assertThat(strings(Api.data(ayvalik.get("/api/shipments?direction=incoming")), "status"))
			.contains("preparing", "delivered");
		assertThat(strings(Api.data(ayvalik.get("/api/pickups")), "status")).containsExactly("delivered");
		assertThat(strings(Api.data(akhisar.get("/api/pickups")), "status")).containsExactly("in_transit");

		JsonNode trips = Api.data(admin.as("sofor.ayvalik@anadoluzeytin.test").inFactory(1L).get("/api/me/trips"));
		assertThat(strings(trips, "status")).contains("in_transit");
		for (JsonNode trip : trips) {
			if (trip.get("status").asString().equals("in_transit")) {
				assertThat(ayvalik.get("/api/shipments/" + trip.get("id") + "/route").json().toString())
					.contains("39.3");
			}
		}
	}

	private static List<String> strings(JsonNode rows, String field) {
		List<String> values = new ArrayList<>();
		rows.forEach(row -> values.add(row.get(field).asString()));
		return values;
	}

}
