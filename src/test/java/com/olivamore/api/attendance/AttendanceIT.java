package com.olivamore.api.attendance;

import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiClient.Response;
import com.olivamore.api.support.ApiIntegrationTest;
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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static com.olivamore.api.support.Api.data;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Giris-cikis (docs/ATTENDANCE.md): kisa omurlu QR, bekci okutmasi (giris/cikis, cift okutma, sure, imza), yetki,
 * iceridekiler, mesai raporu (fazla mesai, yuvarlama, devamsizlik, gec kalma, mola), kisiye ozel plan, elle kayit
 * ve iptal. Cok fabrika (docs/MULTI_TENANCY.md): kart yalniz kisinin fabrikalarinda gecer, baska sirketin karti
 * bilgi vermeden reddedilir; esnek ve ziyaret duzenleri; iki fabrikada ayri plan.
 */
@ApiIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttendanceIT {

	static final String WORKER = "uretim@olivamore.com";
	static final String OFFICE = "depo@olivamore.com";
	static final String GUARD = "bekci@olivamore.com";
	static final long OFFICE_ID = 6;
	static final String PLANNER = "planner@olivamore.com";
	static final long ENGINEER_ID = 7;
	static final long AYVALIK = 2;

	@Autowired
	AttendanceCodes codes;

	@LocalServerPort
	int port;

	@Autowired
	JdbcTemplate jdbc;

	Api api;

	Instant clock;

	@BeforeAll
	void setUp() {
		api = Api.on(port);
	}

	@AfterEach
	void resetClock() {
		Timestamps.useClock(Clock.systemUTC());
	}

	@Test
	void guardScansTheWorkersCodeInThenOut() {
		at(Instant.now().truncatedTo(ChronoUnit.SECONDS));
		JsonNode code = data(api.as(WORKER).get("/api/attendance/my-code"));
		assertThat(code.get("inside").asBoolean()).isFalse();
		assertThat(code.get("ttl_seconds").asInt()).isEqualTo(60);

		JsonNode in = data(scan(code.get("code").asString()));
		assertThat(in.get("kind").asString()).isEqualTo("in");
		assertThat(in.get("duplicate").asBoolean()).isFalse();
		assertThat(in.get("user").get("name").asString()).isEqualTo("Üretim İşçisi");

		// Ayni kod hemen tekrar: cift okutma, yeni kayit yok
		JsonNode again = data(scan(code.get("code").asString()));
		assertThat(again.get("duplicate").asBoolean()).isTrue();
		assertThat(again.get("kind").asString()).isEqualTo("in");

		assertThat(data(api.as(WORKER).get("/api/attendance/my-code")).get("inside").asBoolean()).isTrue();
		assertThat(data(api.as(GUARD).get("/api/attendance/inside")))
			.extracting(i -> i.get("user").get("name").asString()).contains("Üretim İşçisi");

		advance(3 * 3600);
		JsonNode out = data(scan(data(api.as(WORKER).get("/api/attendance/my-code")).get("code").asString()));
		assertThat(out.get("kind").asString()).isEqualTo("out");
		assertThat(data(api.as(GUARD).get("/api/attendance/inside")))
			.extracting(i -> i.get("user").get("name").asString()).doesNotContain("Üretim İşçisi");
	}

	@Test
	void expiredTamperedAndForeignCodesAreRejected() {
		at(Instant.now().truncatedTo(ChronoUnit.SECONDS));
		String code = data(api.as(WORKER).get("/api/attendance/my-code")).get("code").asString();

		assertThat(api.as(WORKER).post("/api/attendance/scan", Map.of("code", code)).status()).isEqualTo(403);
		assertThat(scan("https://example.com/x").status()).isEqualTo(422);

		String[] parts = code.split("\\.");
		String forged = String.join(".", parts[0], "1", parts[2], parts[3], parts[4]);
		Response tampered = scan(forged);
		assertThat(tampered.status()).isEqualTo(422);
		assertThat(tampered.body()).contains("geçersiz");

		advance(61);
		Response expired = scan(code);
		assertThat(expired.status()).isEqualTo(422);
		assertThat(expired.body()).contains("süresi dolmuş");
	}

	@Test
	void aBadgeWorksOnlyAtThePersonsFactories() {
		at(Instant.now().truncatedTo(ChronoUnit.SECONDS));
		// Uretim iscisi yalniz Merkez'de; Ayvalik kapisinda adi gorunur, kayit dusmez
		Response elsewhere = api.inFactory(AYVALIK).post("/api/attendance/scan",
			Map.of("code", data(api.as(WORKER).get("/api/attendance/my-code")).get("code").asString()));
		assertThat(elsewhere.status()).isEqualTo(422);
		assertThat(elsewhere.body()).contains("Üretim İşçisi bu fabrikada çalışmıyor.");
		assertThat(jdbc.queryForObject("select count(*) from attendance_events where factory_id = ? and user_id = 5",
			Long.class, AYVALIK)).isZero();

		// Planlayici iki fabrikada: Ayvalik'ta gecer, durumu fabrika basina
		Response planner = api.inFactory(AYVALIK).post("/api/attendance/scan",
			Map.of("code", data(api.as(PLANNER).get("/api/attendance/my-code")).get("code").asString()));
		assertThat(planner.status()).as(planner.body()).isEqualTo(200);
		assertThat(data(planner).get("kind").asString()).isEqualTo("in");
		assertThat(data(api.as(PLANNER).get("/api/attendance/my-code")).get("inside").asBoolean()).isFalse();
		assertThat(data(api.as(PLANNER).inFactory(AYVALIK).get("/api/attendance/my-code")).get("inside")
			.asBoolean()).isTrue();

		// Baska sirketin karti (bu sirketin rolu o kisiyi goremez): bilgi yok
		long stranger = jdbc.queryForObject("select id from platform.users where email = 'superadmin@olivetrack.app'",
			Long.class);
		Response foreign = scan(codes.issue(stranger).code());
		assertThat(foreign.status()).isEqualTo(422);
		assertThat(foreign.json().get("detail").asString()).isEqualTo("Bu kart bu şirkete ait değil.");

		// Kisi secicisi fabrikanin calisanlari; elle kayit da fabrikanin calisanina
		assertThat(data(api.inFactory(AYVALIK).get("/api/attendance/people")))
			.extracting(u -> u.get("name").asString()).contains("Production Planner", "Gıda Mühendisi")
			.doesNotContain("Üretim İşçisi");
		Response manual = api.inFactory(AYVALIK).post("/api/attendance/events", Map.of("user_id", 5, "kind", "in",
			"occurred_at", "2025-05-05T05:00:00", "note", "Deneme"));
		assertThat(manual.status()).isEqualTo(422);
	}

	@Test
	void flexibleWorkCountsAgainstAWeeklyTarget() {
		Response saved = api.put("/api/attendance/schedules", Map.of("user_id", OFFICE_ID, "kind", "flexible",
			"weekly_target_minutes", 2400));
		assertThat(saved.status()).as(saved.body()).isEqualTo(200);
		assertThat(data(saved).get("kind").asString()).isEqualTo("flexible");
		assertThat(data(saved).get("personal").isNull()).isTrue();
		try {
			// 2025-06-02 Pazartesi: dort gun 10 saat, cuma 5 saat (45 saat), saatler serbest
			for (int day = 2; day <= 6; day++) {
				event(OFFICE_ID, "in", "2025-06-0" + day + "T05:00:00");
				event(OFFICE_ID, "out", "2025-06-0" + day + (day == 6 ? "T10:00:00" : "T15:00:00"));
			}
			JsonNode user = data(api.get("/api/attendance/report?from=2025-06-02&to=2025-06-08&user_id="
				+ OFFICE_ID)).get("users").get(0);
			assertThat(user.get("kind").asString()).isEqualTo("flexible");
			JsonNode monday = user.get("days").get(0);
			assertThat(monday.get("late_minutes").asLong()).isZero();
			assertThat(monday.get("overtime_minutes").asLong()).isZero();
			assertThat(user.get("days").get(5).get("absent").asBoolean()).isFalse();
			JsonNode week = user.get("weeks").get(0);
			assertThat(week.get("target_minutes").asLong()).isEqualTo(2400);
			assertThat(week.get("worked_minutes").asLong()).isEqualTo(2700);
			assertThat(week.get("overtime_minutes").asLong()).isEqualTo(300);
			assertThat(user.get("totals").get("overtime_minutes").asLong()).isEqualTo(300);
			assertThat(user.get("totals").get("absent_days").asInt()).isZero();

			// Haftanin bir kismi: hedef gun orani kadar (3/7)
			JsonNode part = data(api.get("/api/attendance/report?from=2025-06-02&to=2025-06-04&user_id="
				+ OFFICE_ID)).get("users").get(0).get("weeks").get(0);
			assertThat(part.get("target_minutes").asLong()).isEqualTo(1028);
			assertThat(part.get("overtime_minutes").asLong()).isEqualTo(765);

			Response invalid = api.put("/api/attendance/schedules", Map.of("user_id", OFFICE_ID, "kind",
				"flexible"));
			assertThat(invalid.status()).isEqualTo(422);
			assertThat(invalid.json().get("errors").has("weekly_target_minutes")).isTrue();
			assertThat(api.put("/api/attendance/schedules", Map.of("kind", "visit", "monthly_visits", 2)).status())
				.as("fabrika geneli plan yalniz sabit").isEqualTo(422);
		} finally {
			assertThat(data(api.delete("/api/attendance/schedules/users/" + OFFICE_ID)).get("kind").asString())
				.isEqualTo("fixed");
		}
	}

	@Test
	void aConsultantIsExpectedSomeVisitsAMonth() {
		Response saved = api.put("/api/attendance/schedules", Map.of("user_id", ENGINEER_ID, "kind", "visit",
			"monthly_visits", 2));
		assertThat(saved.status()).as(saved.body()).isEqualTo(200);
		try {
			event(ENGINEER_ID, "in", "2025-07-07T06:00:00");
			event(ENGINEER_ID, "out", "2025-07-07T09:00:00");
			event(ENGINEER_ID, "in", "2025-07-21T07:00:00");
			event(ENGINEER_ID, "out", "2025-07-21T08:30:00");
			JsonNode user = data(api.get("/api/attendance/report?from=2025-07-01&to=2025-07-31&user_id="
				+ ENGINEER_ID)).get("users").get(0);
			assertThat(user.get("kind").asString()).isEqualTo("visit");
			JsonNode totals = user.get("totals");
			assertThat(totals.get("worked_days").asInt()).isEqualTo(2);
			assertThat(totals.get("expected_visits").asInt()).isEqualTo(2);
			assertThat(totals.get("worked_minutes").asLong()).isEqualTo(270);
			assertThat(totals.get("overtime_minutes").asLong()).isZero();
			assertThat(totals.get("absent_days").asInt()).isZero();
			assertThat(totals.get("missing_minutes").asLong()).isZero();
		} finally {
			api.delete("/api/attendance/schedules/users/" + ENGINEER_ID);
		}
	}

	/** Muhendis Pzt-Car Merkez 08-17, Per-Cum Ayvalik 09-18; her fabrikanin raporu kendi kaydi ve plani. */
	@Test
	void anEngineerHasAPlanInEachFactory() {
		Response merkez = api.put("/api/attendance/schedules", Map.of("user_id", ENGINEER_ID, "days", List.of(
			Map.of("weekday", 1, "starts_at", "08:00", "ends_at", "17:00"),
			Map.of("weekday", 2, "starts_at", "08:00", "ends_at", "17:00"),
			Map.of("weekday", 3, "starts_at", "08:00", "ends_at", "17:00"))));
		Response ayvalik = api.inFactory(AYVALIK).put("/api/attendance/schedules", Map.of("user_id", ENGINEER_ID,
			"days", List.of(Map.of("weekday", 4, "starts_at", "09:00", "ends_at", "18:00"),
				Map.of("weekday", 5, "starts_at", "09:00", "ends_at", "18:00"))));
		assertThat(merkez.status()).as(merkez.body()).isEqualTo(200);
		assertThat(ayvalik.status()).as(ayvalik.body()).isEqualTo(200);
		try {
			// 2025-09-01 Pazartesi Merkez'de, 2025-09-04 Persembe Ayvalik'ta
			event(1, ENGINEER_ID, "in", "2025-09-01T05:00:00");
			event(1, ENGINEER_ID, "out", "2025-09-01T14:00:00");
			event(AYVALIK, ENGINEER_ID, "in", "2025-09-04T06:10:00");
			event(AYVALIK, ENGINEER_ID, "out", "2025-09-04T15:00:00");
			String path = "/api/attendance/report?from=2025-09-01&to=2025-09-05&user_id=" + ENGINEER_ID;

			List<JsonNode> here = list(data(api.get(path)).get("users").get(0).get("days"));
			assertThat(here.get(0).get("worked_minutes").asLong()).isEqualTo(540);
			assertThat(here.get(0).get("planned_minutes").asLong()).isEqualTo(540);
			assertThat(here.get(3).get("planned_minutes").asLong()).isZero();
			assertThat(here.get(3).get("worked_minutes").asLong()).isZero();

			List<JsonNode> there = list(data(api.inFactory(AYVALIK).get(path)).get("users").get(0).get("days"));
			assertThat(there.get(0).get("worked_minutes").asLong()).isZero();
			assertThat(there.get(0).get("absent").asBoolean()).isFalse();
			assertThat(there.get(3).get("planned_minutes").asLong()).isEqualTo(540);
			assertThat(there.get(3).get("late_minutes").asLong()).isEqualTo(10);
			assertThat(there.get(4).get("absent").asBoolean()).isTrue();
		} finally {
			api.delete("/api/attendance/schedules/users/" + ENGINEER_ID);
			api.inFactory(AYVALIK).delete("/api/attendance/schedules/users/" + ENGINEER_ID);
		}
	}

	@Test
	void reportCountsOvertimeLatenessAndAbsence() {
		// 2025-03-03 Pazartesi, plan 10:00-18:00 (480 dk, mola yok); Istanbul UTC+3
		event(OFFICE_ID, "in", "2025-03-03T06:45:00");
		event(OFFICE_ID, "out", "2025-03-03T15:40:00");
		// Sali gec gelip erken cikti
		event(OFFICE_ID, "in", "2025-03-04T07:20:00");
		event(OFFICE_ID, "out", "2025-03-04T14:00:00");
		// Persembe girdi, cikmadi
		event(OFFICE_ID, "in", "2025-03-06T07:00:00");
		// Cumartesi plansiz gun: hepsi fazla mesai
		event(OFFICE_ID, "in", "2025-03-08T07:00:00");
		event(OFFICE_ID, "out", "2025-03-08T09:10:00");

		JsonNode report = data(api.get("/api/attendance/report?from=2025-03-03&to=2025-03-09&user_id=" + OFFICE_ID));
		assertThat(report.get("rounding_minutes").asInt()).isEqualTo(15);
		JsonNode user = report.get("users").get(0);
		List<JsonNode> days = list(user.get("days"));

		JsonNode monday = days.get(0);
		assertThat(monday.get("worked_minutes").asLong()).isEqualTo(535);
		assertThat(monday.get("planned_minutes").asLong()).isEqualTo(480);
		assertThat(monday.get("overtime_minutes").asLong()).isEqualTo(45);
		assertThat(monday.get("late_minutes").asLong()).isZero();

		JsonNode tuesday = days.get(1);
		assertThat(tuesday.get("late_minutes").asLong()).isEqualTo(20);
		assertThat(tuesday.get("missing_minutes").asLong()).isEqualTo(80);
		assertThat(tuesday.get("overtime_minutes").asLong()).isZero();

		assertThat(days.get(2).get("absent").asBoolean()).isTrue();
		assertThat(days.get(2).get("missing_minutes").asLong()).isEqualTo(480);
		assertThat(days.get(3).get("missing_checkout").asBoolean()).isTrue();
		assertThat(days.get(5).get("planned_minutes").asLong()).isZero();
		assertThat(days.get(5).get("overtime_minutes").asLong()).isEqualTo(120);

		JsonNode totals = user.get("totals");
		assertThat(totals.get("overtime_minutes").asLong()).isEqualTo(165);
		assertThat(totals.get("absent_days").asInt()).isEqualTo(2);
		assertThat(totals.get("missing_checkouts").asInt()).isEqualTo(1);
		assertThat(totals.get("worked_days").asInt()).isEqualTo(4);
	}

	@Test
	void personalScheduleDeductsTheAssignedBreakUnlessTakenByScanning() {
		Response saved = api.put("/api/attendance/schedules", Map.of("user_id", OFFICE_ID, "days",
			List.of(Map.of("weekday", 1, "starts_at", "10:00", "ends_at", "18:00", "break_minutes", 60))));
		assertThat(saved.status()).as(saved.body()).isEqualTo(200);
		assertThat(data(saved).get("personal")).hasSize(1);

		// 2025-04-07 Pazartesi: 10:00-18:00, mola okutulmadi -> 60 dk dusulur
		event(OFFICE_ID, "in", "2025-04-07T07:00:00");
		event(OFFICE_ID, "out", "2025-04-07T15:00:00");
		// 2025-04-14 Pazartesi: 12:00-12:40 okutarak cikti -> 40 dk verdi, 20 dk daha dusulur
		event(OFFICE_ID, "in", "2025-04-14T07:00:00");
		event(OFFICE_ID, "out", "2025-04-14T09:00:00");
		event(OFFICE_ID, "in", "2025-04-14T09:40:00");
		event(OFFICE_ID, "out", "2025-04-14T15:40:00");

		List<JsonNode> days = list(data(api.get("/api/attendance/report?from=2025-04-07&to=2025-04-14&user_id="
			+ OFFICE_ID)).get("users").get(0).get("days"));
		assertThat(days.get(0).get("planned_minutes").asLong()).isEqualTo(420);
		assertThat(days.get(0).get("worked_minutes").asLong()).isEqualTo(420);
		assertThat(days.get(1).get("planned_minutes").asLong()).as("Sali kisinin planinda yok").isZero();
		assertThat(days.get(7).get("break_minutes").asLong()).isEqualTo(60);
		assertThat(days.get(7).get("worked_minutes").asLong()).isEqualTo(460);
		assertThat(days.get(7).get("overtime_minutes").asLong()).isEqualTo(30);

		assertThat(data(api.delete("/api/attendance/schedules/users/" + OFFICE_ID)).get("personal").isNull())
			.isTrue();
		Response invalid = api.put("/api/attendance/schedules", Map.of("days",
			List.of(Map.of("weekday", 1, "starts_at", "18:00", "ends_at", "10:00"))));
		assertThat(invalid.status()).isEqualTo(422);
	}

	@Test
	void managerRecordsAndVoidsWithAReason() {
		Response noNote = api.post("/api/attendance/events", Map.of("user_id", OFFICE_ID, "kind", "out",
			"occurred_at", "2025-05-05T15:00:00"));
		assertThat(noNote.status()).isEqualTo(422);
		assertThat(noNote.json().get("errors").has("note")).isTrue();

		Response created = api.post("/api/attendance/events", Map.of("user_id", OFFICE_ID, "kind", "out",
			"occurred_at", "2025-05-05T15:00:00", "note", "Çıkış okutulmamış"));
		assertThat(created.status()).as(created.body()).isEqualTo(201);
		long id = data(created).get("id").asLong();
		assertThat(data(created).get("source").asString()).isEqualTo("manual");
		assertThat(data(created).get("recorded_by").get("name").asString()).isEqualTo("Olivamore Admin");

		assertThat(api.post("/api/attendance/events/" + id + "/void", Map.of()).status()).isEqualTo(422);
		JsonNode voided = data(api.post("/api/attendance/events/" + id + "/void", Map.of("reason", "Yanlış gün")));
		assertThat(voided.get("voided_at").isNull()).isFalse();
		assertThat(api.post("/api/attendance/events/" + id + "/void", Map.of("reason", "x")).status()).isEqualTo(422);

		assertThat(data(api.get("/api/attendance/events?from=2025-05-05&to=2025-05-05&user_id=" + OFFICE_ID)))
			.hasSize(1);
		assertThat(data(api.get("/api/attendance/people"))).extracting(u -> u.get("name").asString())
			.contains("Kapı Görevlisi", "Depo ve Sipariş");
		assertThat(api.as(OFFICE).get("/api/attendance/people").status()).isEqualTo(403);
		assertThat(api.as(OFFICE).post("/api/attendance/events", Map.of()).status()).isEqualTo(403);
		assertThat(api.as(GUARD).get("/api/attendance/report?from=2025-05-05&to=2025-05-05").status())
			.isEqualTo(403);
	}

	private Response scan(String code) {
		return api.as(GUARD).post("/api/attendance/scan", Map.of("code", code, "device_label", "Kapı tableti"));
	}

	private void event(long userId, String kind, String utc) {
		event(1, userId, kind, utc);
	}

	private void event(long factoryId, long userId, String kind, String utc) {
		jdbc.update("""
			insert into attendance_events (factory_id, user_id, kind, occurred_at, source, created_at, updated_at)
			values (?, ?, ?, ?, 'manual', now(), now())
			""", factoryId, userId, kind, LocalDateTime.parse(utc));
	}

	private static List<JsonNode> list(JsonNode array) {
		return java.util.stream.StreamSupport.stream(array.spliterator(), false).toList();
	}

	private void at(Instant instant) {
		clock = instant;
		Timestamps.useClock(Clock.fixed(clock, ZoneOffset.UTC));
	}

	private void advance(long seconds) {
		at(clock.plusSeconds(seconds));
	}

}
