package com.olivamore.api.identity;

import com.olivamore.api.TestcontainersConfiguration;
import com.olivamore.api.shared.web.throttle.RateLimitBuckets;
import com.olivamore.api.support.ApiClient;
import com.olivamore.api.support.FreshDatabaseListener;
import com.olivamore.api.support.TestAuth;
import org.springframework.test.context.TestExecutionListeners;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Giris ve kayit limitleri; rol ve izin kontrolu (deneme ucu {@link ProbeController} ile). Ek controller
 * yukledigi icin ayri context kullanir, veritabani yine her sinifta demo verinin temiz haliyle baslar.
 */
@Import({TestcontainersConfiguration.class, IdentityAccessIT.ProbeController.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestExecutionListeners(listeners = FreshDatabaseListener.class,
	mergeMode = TestExecutionListeners.MergeMode.MERGE_WITH_DEFAULTS)
class IdentityAccessIT {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@LocalServerPort
	int port;

	@Autowired
	RateLimitBuckets buckets;

	@Autowired
	JdbcTemplate jdbc;

	RestClient http;

	@BeforeEach
	void setUp() {
		http = ApiClient.http(port);
		buckets.clear();
	}

	// ---- giris ve kayit limitleri ------------------------------------------

	@Test
	void sameAccountIsLimitedToFiveAttempts() {
		for (int i = 1; i <= 5; i++) {
			assertThat(attempt("kullanici@olivamore.test", "yanlis").status).as("deneme " + i).isEqualTo(422);
		}
		Response blocked = attempt("kullanici@olivamore.test", "yanlis");
		assertThat(blocked.status).isEqualTo(429);
		assertThat(blocked.body).contains("\"detail\":\"Too Many Attempts.\"");
		assertThat(blocked.headers.getFirst("Retry-After")).isNotNull();
	}

	@Test
	void limitedAccountCannotLogInEvenWithTheRightPassword() {
		for (int i = 0; i < 5; i++) {
			attempt("admin@olivamore.test", "yanlis");
		}
		assertThat(attempt("admin@olivamore.test", "123").status).isEqualTo(429);
	}

	@Test
	void changingCaseDoesNotBypassTheLimit() {
		for (int i = 0; i < 5; i++) {
			attempt("kullanici@olivamore.test", "yanlis");
		}
		assertThat(attempt("KULLANICI@olivamore.test", "yanlis").status).isEqualTo(429);
		assertThat(attempt("  Kullanici@Olivamore.test  ", "yanlis").status).isEqualTo(429);
	}

	@Test
	void limitedAccountDoesNotLockOthers() {
		for (int i = 0; i < 5; i++) {
			attempt("kullanici@olivamore.test", "yanlis");
		}
		assertThat(attempt("baskasi@olivamore.test", "yanlis").status).isEqualTo(422);
	}

	@Test
	void spreadingAttemptsOverAccountsIsAlsoStopped() {
		for (int account = 1; account <= 5; account++) {
			for (int i = 0; i < 4; i++) {
				attempt("hesap" + account + "@olivamore.test", "yanlis");
			}
		}
		assertThat(attempt("yepyeni@olivamore.test", "yanlis").status).isEqualTo(429);
	}

	/** Herkese acik kayit yok (docs/MULTI_TENANCY.md): hesabi sirketin admini ya da super admin acar. */
	@Test
	void thereIsNoSelfRegistration() {
		Response r = post("/api/auth/register", null, Map.of("name", "Kullanici", "email", "yeni@olivamore.test",
			"password", "gizli-sifre-123", "password_confirmation", "gizli-sifre-123"));
		assertThat(r.status).isEqualTo(401);
		assertThat(jdbc.queryForObject("select count(*) from users where email = 'yeni@olivamore.test'", Long.class))
			.isZero();
	}

	// ---- rol ve izin kontrolu ----------------------------------------------

	@Test
	void adminRoleHasEveryPermission() {
		long permissions = jdbc.queryForObject("select count(*) from permissions", Long.class);
		long adminPermissions = jdbc.queryForObject("select count(*) from role_permissions rp join roles r on r.id = rp.role_id"
			+ " where r.name = 'admin'", Long.class);
		assertThat(permissions).isEqualTo(71);
		assertThat(adminPermissions).isEqualTo(permissions);
	}

	@ParameterizedTest
	@CsvSource({"uretim@olivamore.test, production_operator", "depo@olivamore.test, warehouse_operator",
		"muhendis@olivamore.test, food_engineer"})
	void factoryAccountsHaveTheirRole(String email, String role) {
		JsonNode me = JSON.readTree(get("/api/auth/me", login(email)).body);
		assertThat(me.get("data").get("roles").toString()).isEqualTo("[\"" + role + "\"]");
	}

	@Test
	void userWithoutPermissionsIsForbiddenEverywhere() {
		jdbc.update("insert into roles (name, created_at, updated_at) values ('yetkisiz', now(), now())");
		// admin acar, istegin fabrikasina (1) atanir: reddi yetkiden gelsin
		String token = TestAuth.newUser(http, "Yetkisiz", "yetkisiz@olivamore.test", "gizli-sifre-123");
		long id = jdbc.queryForObject("select id from users where email = 'yetkisiz@olivamore.test'", Long.class);
		jdbc.update("insert into user_roles (user_id, role_id) select ?, id from roles where name = 'yetkisiz'", id);

		for (String path : List.of("/api/users", "/api/roles", "/api/permissions", "/api/users/1")) {
			Response r = get(path, token);
			assertThat(r.status).as(path).isEqualTo(403);
			assertThat(r.body).contains("\"detail\":\"User does not have the right roles.\"");
		}
		Response permission = get("/api/test/needs-customer-view", token);
		assertThat(permission.status).isEqualTo(403);
		assertThat(permission.body).contains("\"detail\":\"User does not have the right permissions.\"");
	}

	@Test
	void adminPassesEveryPermissionCheck() {
		// Admin rolu, role_permissions kaydi olmasa da her izne sahiptir
		assertThat(get("/api/test/needs-unknown-permission", login("admin@olivamore.test")).status).isEqualTo(200);
		assertThat(get("/api/test/needs-unknown-permission", login("planner@olivamore.test")).status).isEqualTo(403);
	}

	@Test
	void permissionViaRoleIsEnough() {
		// food_engineer rolu customer.view iznine sahip (gida muhendisi musteri tarafini gorur)
		assertThat(get("/api/test/needs-customer-view", login("muhendis@olivamore.test")).status).isEqualTo(200);
	}

	@Test
	void unknownRouteIs404OnlyForAuthenticatedRequests() {
		// Giris yapmamis istemci route listesini yoklayamaz
		assertThat(get("/api/yok-boyle-bir-yer", null).status).isEqualTo(401);
		assertThat(get("/api/yok-boyle-bir-yer", login("admin@olivamore.test")).status).isEqualTo(404);
		assertThat(get("/api/users", null).status).isEqualTo(401);
	}

	// ---- yardimcilar -------------------------------------------------------

	/** Izin kontrolunu gercek bir endpoint'te denemek icin (izinli moduller sonraki fazlarda gelecek). */
	@RestController
	static class ProbeController {

		@PreAuthorize("hasAuthority('customer.view')")
		@GetMapping("/api/test/needs-customer-view")
		Map<String, String> customerView() {
			return Map.of("ok", "evet");
		}

		@PreAuthorize("hasAuthority('olmayan.izin')")
		@GetMapping("/api/test/needs-unknown-permission")
		Map<String, String> unknown() {
			return Map.of("ok", "evet");
		}

	}

	private record Response(int status, HttpHeaders headers, String body) {
		JsonNode json() {
			return JSON.readTree(body);
		}
	}

	private Response attempt(String email, String password) {
		return post("/api/auth/login", null, Map.of("email", email, "password", password));
	}

	private String login(String email) {
		Response r = post("/api/auth/login", null, Map.of("email", email, "password", "123"));
		assertThat(r.status).as(r.body).isEqualTo(200);
		return r.json().get(TestAuth.ACCESS_TOKEN).asString();
	}

	private Response get(String path, String token) {
		RestClient.RequestHeadersSpec<?> spec = http.get().uri(path).accept(MediaType.APPLICATION_JSON);
		if (token != null) {
			spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
		}
		return spec.exchange((req, res) -> new Response(res.getStatusCode().value(), res.getHeaders(),
			new String(res.getBody().readAllBytes())));
	}

	private Response post(String path, String token, Map<String, ?> body) {
		RestClient.RequestBodySpec spec = http.post().uri(path).accept(MediaType.APPLICATION_JSON)
			.contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsString(body));
		if (token != null) {
			spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
		}
		return spec.exchange((req, res) -> new Response(res.getStatusCode().value(), res.getHeaders(),
			new String(res.getBody().readAllBytes())));
	}

}
