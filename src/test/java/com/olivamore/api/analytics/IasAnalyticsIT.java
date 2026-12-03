package com.olivamore.api.analytics;

import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiIntegrationTest;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static com.olivamore.api.support.Api.data;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Analizdeki IAS sekmesi (docs/GREENOPS_FEATURES.md 3): randimandaki partilerin hepsi eskiden yeniye; olculen
 * partilerde KPY yag ve nemden, pirinada kalan yag pirina kilosundan; ozet olculen partilerden. Donem demo verinin
 * varis araligi.
 */
@ApiIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IasAnalyticsIT {

	@LocalServerPort
	int port;

	@Autowired
	JdbcTemplate jdbc;

	Api api;

	String range;

	@BeforeAll
	void setUp() {
		api = Api.on(port);
		LocalDate last = jdbc.queryForObject("select max(received_at)::date from production_batches", LocalDate.class);
		range = "from=" + last.minusMonths(6).withDayOfMonth(1) + "&to=" + last;
	}

	@Test
	void everyYieldBatchIsListedOldestFirstWithItsMeasurements() {
		JsonNode ias = data(api.get("/api/analytics/ias?" + range));
		JsonNode yield = data(api.get("/api/analytics/yield?" + range));
		JsonNode batches = ias.get("batches");

		assertThat(batches.size()).isEqualTo(yield.get("summary").get("batch_count").asInt());
		List<String> received = new ArrayList<>();
		int olives = 0;
		int pomaces = 0;
		for (JsonNode batch : batches) {
			received.add(batch.get("received_at").asString());
			assertThat(batch.get("batch_code").asString()).isNotBlank();
			JsonNode olive = batch.get("olive");
			if (olive != null && !olive.isNull()) {
				olives++;
				double oil = olive.get("oil_ratio").asDouble();
				double moisture = olive.get("moisture").asDouble();
				assertThat(olive.get("kpy").asDouble()).isCloseTo(oil / (100 - moisture) * 100, within(0.01));
			}
			JsonNode pomace = batch.get("pomace");
			if (pomace != null && !pomace.isNull()) {
				pomaces++;
				assertThat(batch.get("pomace_oil_kg").asDouble()).isCloseTo(
					batch.get("pomace_kg").asDouble() * pomace.get("oil_ratio").asDouble() / 100, within(0.06));
			}
		}
		assertThat(received).isSorted();
		assertThat(olives).isPositive();
		assertThat(pomaces).isPositive();

		JsonNode summary = ias.get("summary");
		assertThat(summary.get("olive_measured").asInt()).isEqualTo(olives);
		assertThat(summary.get("pomace_measured").asInt()).isEqualTo(pomaces);
		assertThat(summary.get("olive_kpy").asDouble()).isPositive();
		assertThat(summary.get("yield_pct").asDouble()).isPositive();
	}

	@Test
	void filtersAreValidated() {
		assertThat(api.get("/api/analytics/ias?" + range + "&supplier_id=999999").status()).isEqualTo(422);
	}

}
