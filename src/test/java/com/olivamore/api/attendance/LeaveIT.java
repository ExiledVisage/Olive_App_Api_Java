package com.olivamore.api.attendance;

import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiClient.Response;
import com.olivamore.api.support.ApiIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static com.olivamore.api.support.Api.data;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Izinler (docs/ATTENDANCE.md): talep, cakisma, yillik hak (kalan + bekleyen), onay ve red, geri cekme, hak
 * degistirme; onayli izin gunu mesai raporunda devamsiz sayilmaz. Demo izinleriyle karismasin diye 2030.
 */
@ApiIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LeaveIT {

	static final String WORKER = "operator1@olivamore.test";
	static final String OTHER = "operator2@olivamore.test";
	static final String ADMIN = "admin@olivamore.test";

	@LocalServerPort
	int port;

	Api api;

	@BeforeAll
	void setUp() {
		api = Api.on(port);
	}

	@AfterEach
	void resetClock() {
		Timestamps.useClock(Clock.systemUTC());
	}

	@Test
	void annualLeaveIsRequestedApprovedAndCountedAgainstTheAllowance() {
		JsonNode request = data(api.as(WORKER).post("/api/leave/me/requests",
			Map.of("kind", "annual", "start_date", "2030-03-04", "end_date", "2030-03-10", "note", "Tatil")));
		// Pazartesi-Pazar: plan Pazartesi-Cuma, 5 is gunu
		assertThat(request.get("days").asInt()).isEqualTo(5);
		assertThat(request.get("status").asString()).isEqualTo("pending");

		JsonNode summary = data(api.as(WORKER).get("/api/leave/me?year=2030"));
		assertThat(summary.get("allowance").asInt()).isEqualTo(14);
		assertThat(summary.get("pending").asInt()).isEqualTo(5);
		assertThat(summary.get("remaining").asInt()).isEqualTo(14);

		Response overlap = api.as(WORKER).post("/api/leave/me/requests",
			Map.of("kind", "sick", "start_date", "2030-03-06", "end_date", "2030-03-07"));
		assertThat(overlap.status()).isEqualTo(422);
		assertThat(api.as(WORKER).get("/api/leave/requests").status()).isEqualTo(403);

		JsonNode approved = data(api.as(ADMIN).post("/api/leave/requests/" + request.get("id").asLong() + "/approve",
			Map.of("note", "İyi tatiller")));
		assertThat(approved.get("status").asString()).isEqualTo("approved");
		assertThat(approved.get("decided_by").get("name").asString()).isEqualTo("Olivamore Admin");
		summary = data(api.as(WORKER).get("/api/leave/me?year=2030"));
		assertThat(summary.get("used").asInt()).isEqualTo(5);
		assertThat(summary.get("remaining").asInt()).isEqualTo(9);
		assertThat(summary.get("days_by_kind").get("annual").asInt()).isEqualTo(5);

		Map<String, Object> tooLong = Map.of("kind", "annual", "start_date", "2030-04-01", "end_date", "2030-04-12");
		Response short1 = api.as(WORKER).post("/api/leave/me/requests", tooLong);
		assertThat(short1.status()).isEqualTo(422);
		assertThat(short1.body()).contains("yetmiyor");

		long workerId = summary.get("requests").get(0).get("user").get("id").asLong();
		JsonNode balance = data(api.as(ADMIN).put("/api/leave/allowances",
			Map.of("user_id", workerId, "year", 2030, "days", 20)));
		assertThat(balance.get("remaining").asInt()).isEqualTo(15);
		assertThat(api.as(WORKER).post("/api/leave/me/requests", tooLong).status()).isEqualTo(201);
		assertThat(data(api.as(ADMIN).get("/api/leave/balances?year=2030")))
			.anySatisfy(b -> {
				assertThat(b.get("user").get("id").asLong()).isEqualTo(workerId);
				assertThat(b.get("pending").asInt()).isEqualTo(10);
			});
	}

	@Test
	void requestsCanBeCancelledOrRejected() {
		JsonNode sick = data(api.as(OTHER).post("/api/leave/me/requests",
			Map.of("kind", "sick", "start_date", "2030-05-06", "end_date", "2030-05-07")));
		JsonNode cancelled = data(api.as(OTHER).post("/api/leave/me/requests/" + sick.get("id").asLong()
			+ "/cancel", Map.of()));
		assertThat(cancelled.get("status").asString()).isEqualTo("cancelled");
		// Baskasinin talebi geri cekilemez
		JsonNode excuse = data(api.as(OTHER).post("/api/leave/me/requests",
			Map.of("kind", "excuse", "start_date", "2030-05-08", "end_date", "2030-05-08")));
		assertThat(api.as(WORKER).post("/api/leave/me/requests/" + excuse.get("id").asLong() + "/cancel", Map.of())
			.status()).isEqualTo(404);

		JsonNode rejected = data(api.as(ADMIN).post("/api/leave/requests/" + excuse.get("id").asLong() + "/reject",
			Map.of("note", "Sevkiyat günü")));
		assertThat(rejected.get("status").asString()).isEqualTo("rejected");
		assertThat(rejected.get("decision_note").asString()).isEqualTo("Sevkiyat günü");
		assertThat(api.as(OTHER).post("/api/leave/me/requests/" + excuse.get("id").asLong() + "/cancel", Map.of())
			.status()).isEqualTo(422);
		assertThat(api.as(ADMIN).post("/api/leave/requests/" + excuse.get("id").asLong() + "/approve", Map.of())
			.status()).isEqualTo(422);

		Response weekend = api.as(OTHER).post("/api/leave/me/requests",
			Map.of("kind", "excuse", "start_date", "2030-05-11", "end_date", "2030-05-12"));
		assertThat(weekend.status()).isEqualTo(422);
	}

	@Test
	void anApprovedLeaveDayIsNotAnAbsence() {
		JsonNode request = data(api.as(OTHER).post("/api/leave/me/requests",
			Map.of("kind", "annual", "start_date", "2030-06-03", "end_date", "2030-06-04")));
		data(api.as(ADMIN).post("/api/leave/requests/" + request.get("id").asLong() + "/approve", Map.of()));

		Timestamps.useClock(Clock.fixed(Instant.parse("2030-06-20T09:00:00Z"), ZoneOffset.UTC));
		JsonNode report = data(api.as(OTHER).get("/api/attendance/me?from=2030-06-03&to=2030-06-05"));
		JsonNode days = report.get("days");
		assertThat(days.get(0).get("leave").asString()).isEqualTo("annual");
		assertThat(days.get(0).get("absent").asBoolean()).isFalse();
		assertThat(days.get(0).get("planned_minutes").asLong()).isZero();
		assertThat(days.get(2).get("leave").isNull()).isTrue();
		assertThat(days.get(2).get("absent").asBoolean()).isTrue();
		assertThat(report.get("totals").get("leave_days").asInt()).isEqualTo(2);
		assertThat(report.get("totals").get("absent_days").asInt()).isEqualTo(1);
	}

}
