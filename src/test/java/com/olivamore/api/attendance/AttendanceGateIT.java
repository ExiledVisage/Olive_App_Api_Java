package com.olivamore.api.attendance;

import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiClient.Response;
import com.olivamore.api.support.ApiIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.olivamore.api.support.Api.data;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kapi kilidi (docs/ATTENDANCE.md): rolu "kapida okutma gerekli" olan kisiye uygulama yalniz iceriyken acik; giris
 * okutulunca acilir, cikista kapanir. Kilitliyken giris karti, kendi mesaisi ve izinleri acik. Admin, bekci ve
 * kilide tabi olmayan rol hic kilitlenmez; rol ayari kilidi acip kapatir. Kilit testlerde kapali, burada acilir.
 */
@ApiIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttendanceGateIT {

	static final String WORKER = "depo@olivamore.test";
	static final long WORKER_ID = 6;
	static final String GUARD = "bekci@olivamore.test";
	static final String PLANNER = "planner@olivamore.test";
	static final String CLOSED_PATH = "/api/production-batches";

	@LocalServerPort
	int port;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	AttendanceGate gate;

	Api api;

	Instant clock;

	@BeforeAll
	void setUp() {
		api = Api.on(port);
		gate.enable(true);
	}

	@AfterAll
	void closeGate() {
		gate.enable(false);
	}

	@AfterEach
	void resetClock() {
		Timestamps.useClock(Clock.systemUTC());
	}

	@Test
	void theAppOpensWhenTheWorkerIsScannedInAndClosesOnTheWayOut() {
		at(Instant.now().truncatedTo(ChronoUnit.SECONDS));
		jdbc.update("update attendance_events set voided_at = now(), void_reason = 'test' where user_id = ?"
			+ " and voided_at is null", WORKER_ID);

		Response locked = api.as(WORKER).get(CLOSED_PATH);
		assertThat(locked.status()).isEqualTo(423);
		assertThat(locked.json().get("code").asString()).isEqualTo("gate_closed");
		JsonNode status = data(api.as(WORKER).get("/api/attendance/gate"));
		assertThat(status.get("required").asBoolean()).isTrue();
		assertThat(status.get("open").asBoolean()).isFalse();
		// Kilitliyken acik olanlar
		assertThat(api.as(WORKER).get("/api/auth/me").status()).isEqualTo(200);
		assertThat(api.as(WORKER).get("/api/leave/me").status()).isEqualTo(200);
		assertThat(api.as(WORKER).get("/api/attendance/me?from=2026-01-01&to=2026-01-07").status()).isEqualTo(200);

		String code = data(api.as(WORKER).get("/api/attendance/my-code")).get("code").asString();
		assertThat(data(api.as(GUARD).post("/api/attendance/scan", Map.of("code", code))).get("kind").asString())
			.isEqualTo("in");
		assertThat(api.as(WORKER).get(CLOSED_PATH).status()).isNotEqualTo(423);
		status = data(api.as(WORKER).get("/api/attendance/gate"));
		assertThat(status.get("open").asBoolean()).isTrue();
		assertThat(status.get("since").isNull()).isFalse();

		advance(4 * 3600);
		code = data(api.as(WORKER).get("/api/attendance/my-code")).get("code").asString();
		assertThat(data(api.as(GUARD).post("/api/attendance/scan", Map.of("code", code))).get("kind").asString())
			.isEqualTo("out");
		assertThat(api.as(WORKER).get(CLOSED_PATH).status()).isEqualTo(423);
	}

	@Test
	void adminGuardAndUngatedRolesAreNeverLocked() {
		for (String email : List.of("admin@olivamore.test", GUARD, PLANNER)) {
			assertThat(api.as(email).get(CLOSED_PATH).status()).as(email).isNotEqualTo(423);
			assertThat(data(api.as(email).get("/api/attendance/gate")).get("required").asBoolean()).as(email)
				.isFalse();
		}
	}

	@Test
	void theRoleSettingTurnsTheGateOnAndOff() {
		long plannerRole = 3;
		JsonNode role = data(api.as("admin@olivamore.test").get("/api/roles/" + plannerRole));
		assertThat(role.get("requires_gate").asBoolean()).isFalse();
		List<String> permissions = new ArrayList<>();
		role.get("permissions").forEach(p -> permissions.add(p.asString()));
		try {
			Map<String, Object> body = new HashMap<>(Map.of("name", "planner", "permissions", permissions,
				"requires_gate", true));
			JsonNode updated = data(api.as("admin@olivamore.test").put("/api/roles/" + plannerRole, body));
			assertThat(updated.get("requires_gate").asBoolean()).isTrue();
			assertThat(api.as(PLANNER).get(CLOSED_PATH).status()).isEqualTo(423);
		} finally {
			api.as("admin@olivamore.test").put("/api/roles/" + plannerRole,
				Map.of("name", "planner", "permissions", permissions, "requires_gate", false));
		}
		assertThat(api.as(PLANNER).get(CLOSED_PATH).status()).isNotEqualTo(423);
	}

	private void at(Instant instant) {
		clock = instant;
		Timestamps.useClock(Clock.fixed(clock, ZoneOffset.UTC));
	}

	private void advance(long seconds) {
		at(clock.plusSeconds(seconds));
	}

}
