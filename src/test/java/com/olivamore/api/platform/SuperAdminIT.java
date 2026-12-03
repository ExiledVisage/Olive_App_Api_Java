package com.olivamore.api.platform;

import com.olivamore.api.devdata.DemoDataSeeder;
import com.olivamore.api.shared.web.throttle.RateLimitBuckets;
import com.olivamore.api.support.ApiClient;
import com.olivamore.api.support.ApiClient.Response;
import com.olivamore.api.support.ApiIntegrationTest;
import com.olivamore.api.support.TestAuth;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Super admin (docs/MULTI_TENANCY.md): hicbir sirkete ait degil; sirket acar (ilk fabrika ve ilk admin), pasiflestirir,
 * admin ekler, sirkete admin olarak girip cikar; hepsi denetim kaydinda. Herkese acik kayit yok.
 */
@ApiIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SuperAdminIT {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final String SUPER_ADMIN = DemoDataSeeder.SUPER_ADMIN_EMAIL;
	private static final String SLUG = "ucuncu";
	private static final String NEW_ADMIN = "admin@ucuncu.test";
	private static final String PASSWORD = "gizli-sifre-123";

	@LocalServerPort
	int port;

	@Autowired
	RateLimitBuckets buckets;

	@Autowired
	JdbcTemplate jdbc;

	private RestClient http;
	private long companyId;

	@BeforeAll
	void createCompany() {
		http = ApiClient.http(port);
		Response created = call("POST", "/api/platform/companies", superAdmin(), JSON.createObjectNode()
			.put("name", "Üçüncü Zeytin").put("slug", SLUG).put("factory_name", "Edremit").put("factory_code", "edr")
			.put("admin_name", "Üçüncü Admin").put("admin_email", NEW_ADMIN).put("admin_password", PASSWORD));
		assertThat(created.status()).as(created.body()).isEqualTo(201);
		companyId = created.json().get("data").get("id").asLong();
	}

	@BeforeEach
	void clearLimits() {
		buckets.clear();
	}

	@Test
	void theSuperAdminBelongsToNoCompany() {
		JsonNode login = TestAuth.login(http, SUPER_ADMIN);
		assertThat(login.get("user").get("roles").toString()).isEqualTo("[\"super_admin\"]");
		assertThat(login.get("user").get("permissions")).isEmpty();
		String token = login.get(TestAuth.ACCESS_TOKEN).asString();

		JsonNode me = call("GET", "/api/platform/me", token, null).json().get("data");
		assertThat(me.get("super_admin").asBoolean()).isTrue();
		assertThat(me.get("acting").asBoolean()).isFalse();
		assertThat(me.get("company").isNull()).isTrue();
		assertThat(call("GET", "/api/auth/me", token, null).status()).isEqualTo(200);

		Response customers = call("GET", "/api/customers", token, null);
		assertThat(customers.status()).isEqualTo(403);
		assertThat(customers.body()).contains("bağlı değil");
	}

	@Test
	void onlyTheSuperAdminReachesThePlatform() {
		String admin = TestAuth.accessToken(http, TestAuth.ADMIN);
		assertThat(call("GET", "/api/platform/companies", admin, null).status()).isEqualTo(403);
		assertThat(call("POST", "/api/platform/companies/" + companyId + "/enter", admin, null).status())
			.isEqualTo(403);
		// herkes kendi sirketini gorur
		JsonNode me = call("GET", "/api/platform/me", admin, null).json().get("data");
		assertThat(me.get("super_admin").asBoolean()).isFalse();
		assertThat(me.get("company").get("slug").asString()).isEqualTo(DemoDataSeeder.COMPANY_SLUG);
		assertThat(call("GET", "/api/platform/companies", null, null).status()).isEqualTo(401);
	}

	@Test
	void aNewCompanyStartsWithItsFactoryAndAdminOnly() {
		JsonNode detail = call("GET", "/api/platform/companies/" + companyId, superAdmin(), null).json().get("data");
		assertThat(detail.get("slug").asString()).isEqualTo(SLUG);
		assertThat(detail.get("factories").get(0).get("name").asString()).isEqualTo("Edremit");
		assertThat(detail.get("factories").get(0).get("code").asString()).isEqualTo("EDR");
		assertThat(detail.get("admins").get(0).get("email").asString()).isEqualTo(NEW_ADMIN);

		String admin = token(NEW_ADMIN, PASSWORD);
		JsonNode factories = call("GET", "/api/me/factories", admin, null).json().get("data");
		assertThat(factories).hasSize(1);
		assertThat(call("GET", "/api/customers", admin, null).json().get("content")).isEmpty();
		assertThat(call("GET", "/api/platform/me", admin, null).json().get("data").get("company").get("name")
			.asString()).isEqualTo("Üçüncü Zeytin");

		List<String> slugs = new ArrayList<>();
		call("GET", "/api/platform/companies", superAdmin(), null).json().get("data")
			.forEach(company -> slugs.add(company.get("slug").asString()));
		assertThat(slugs).contains(DemoDataSeeder.COMPANY_SLUG, SLUG);
	}

	@Test
	void creatingACompanyIsValidatedFirst() {
		Response empty = call("POST", "/api/platform/companies", superAdmin(), JSON.createObjectNode());
		assertThat(empty.status()).isEqualTo(422);
		assertThat(empty.json().get("errors").propertyNames()).containsExactly("name", "slug", "factory_name",
			"factory_code", "admin_name", "admin_email", "admin_password");

		Response taken = call("POST", "/api/platform/companies", superAdmin(), JSON.createObjectNode()
			.put("name", "Kopya").put("slug", DemoDataSeeder.COMPANY_SLUG).put("factory_name", "Merkez")
			.put("factory_code", "MRK").put("admin_name", "Kopya").put("admin_email", TestAuth.ADMIN)
			.put("admin_password", "kisa"));
		assertThat(taken.status()).isEqualTo(422);
		assertThat(taken.body()).contains("The slug has already been taken.",
			"The admin email has already been taken.");

		Response slug = call("POST", "/api/platform/companies", superAdmin(), JSON.createObjectNode()
			.put("name", "Bozuk").put("slug", "Bozuk-Ad").put("factory_name", "Merkez").put("factory_code", "MRK")
			.put("admin_name", "A").put("admin_email", "a@bozuk.test").put("admin_password", PASSWORD));
		assertThat(slug.status()).isEqualTo(422);
		assertThat(slug.body()).contains("lowercase letters or digits");
		assertThat(jdbc.queryForObject("select count(*) from platform.companies where name in ('Kopya', 'Bozuk')",
			Long.class)).isZero();
	}

	/** E-posta butun sistemde tekil; baska sirketteki e-posta 500 degil, dogrulama hatasi. */
	@Test
	void anEmailFromAnotherCompanyIsTaken() {
		Response r = call("POST", "/api/users", token(NEW_ADMIN, PASSWORD), JSON.createObjectNode()
			.put("name", "Kopya").put("email", TestAuth.ADMIN).put("password", PASSWORD));
		assertThat(r.status()).as(r.body()).isEqualTo(422);
		assertThat(r.body()).contains("The email has already been taken.");
	}

	@Test
	void theSuperAdminEntersACompanyAsAdminAndEveryChangeIsAudited() {
		String token = superAdmin();
		Response enter = call("POST", "/api/platform/companies/" + companyId + "/enter", token, null);
		assertThat(enter.status()).as(enter.body()).isEqualTo(200);
		assertThat(enter.json().get("data").get("acting").asBoolean()).isTrue();

		JsonNode me = call("GET", "/api/auth/me", token, null).json().get("data");
		assertThat(me.get("roles").toString()).isEqualTo("[\"super_admin\",\"admin\"]");
		assertThat(me.get("permissions")).isNotEmpty();
		assertThat(call("GET", "/api/platform/me", token, null).json().get("data").get("company").get("slug")
			.asString()).isEqualTo(SLUG);

		// Bugun ekrani: kod icindeki izin kontrolleri de admin sayar
		JsonNode today = call("GET", "/api/daily-summary", token, null).json().get("data");
		assertThat(today.has("production")).as(today.toString()).isTrue();
		assertThat(today.has("orders")).isTrue();

		Response customer = call("POST", "/api/customers", token, JSON.createObjectNode().put("name", "Girişte Açılan"));
		assertThat(customer.status()).as(customer.body()).isEqualTo(201);
		// sirketin kendi admini gorur; Olivamore gormez
		assertThat(call("GET", "/api/customers", token(NEW_ADMIN, PASSWORD), null).body()).contains("Girişte Açılan");
		assertThat(call("GET", "/api/customers?per_page=200", TestAuth.accessToken(http, TestAuth.ADMIN), null)
			.body()).doesNotContain("Girişte Açılan");

		assertThat(call("POST", "/api/platform/exit", token, null).status()).isEqualTo(200);
		assertThat(call("GET", "/api/customers", token, null).status()).isEqualTo(403);

		List<String> log = new ArrayList<>();
		call("GET", "/api/platform/audit-log?company_id=" + companyId, token, null).json().get("data")
			.forEach(entry -> log.add(entry.get("action").asString() + " " + entry.get("detail").asString("")));
		assertThat(log).containsSubsequence("company.exit ", "request POST /api/customers 201", "company.enter ");
		assertThat(log).last().asString().startsWith("company.create");
	}

	@Test
	void anInactiveCompanyLocksItsUsersAndTheSuperAdminOut() {
		String admin = token(NEW_ADMIN, PASSWORD);
		String token = superAdmin();
		Response off = call("PATCH", "/api/platform/companies/" + companyId, token,
			JSON.createObjectNode().put("is_active", false));
		try {
			assertThat(off.status()).as(off.body()).isEqualTo(200);
			assertThat(off.json().get("data").get("is_active").asBoolean()).isFalse();
			assertThat(call("GET", "/api/customers", admin, null).status()).isEqualTo(401);
			assertThat(login(NEW_ADMIN, PASSWORD).status()).isEqualTo(403);
			Response enter = call("POST", "/api/platform/companies/" + companyId + "/enter", token, null);
			assertThat(enter.status()).isEqualTo(422);
		} finally {
			Response on = call("PATCH", "/api/platform/companies/" + companyId, token,
				JSON.createObjectNode().put("is_active", true));
			assertThat(on.status()).as(on.body()).isEqualTo(200);
		}
		// acik oturum kapandi; yeniden giris
		assertThat(call("GET", "/api/customers", admin, null).status()).isEqualTo(401);
		assertThat(login(NEW_ADMIN, PASSWORD).status()).isEqualTo(200);
	}

	@Test
	void theSuperAdminAddsAnotherAdmin() {
		Response added = call("POST", "/api/platform/companies/" + companyId + "/admins", superAdmin(),
			JSON.createObjectNode().put("name", "İkinci Yönetici").put("email", "yonetici@ucuncu.test")
				.put("password", PASSWORD));
		assertThat(added.status()).as(added.body()).isEqualTo(201);
		JsonNode me = call("GET", "/api/auth/me", token("yonetici@ucuncu.test", PASSWORD), null).json().get("data");
		assertThat(me.get("roles").toString()).isEqualTo("[\"admin\"]");
	}

	/** Her cagri yeni oturum: sirkete girme oturuma baglidir. */
	private String superAdmin() {
		return TestAuth.accessToken(http, SUPER_ADMIN);
	}

	private Response login(String email, String password) {
		return call("POST", "/api/auth/login", null, JSON.createObjectNode().put("email", email)
			.put("password", password));
	}

	private String token(String email, String password) {
		Response login = login(email, password);
		assertThat(login.status()).as(login.body()).isEqualTo(200);
		return login.json().get(TestAuth.ACCESS_TOKEN).asString();
	}

	private Response call(String method, String path, String token, ObjectNode body) {
		return ApiClient.call(http, method, path, token, body);
	}

}
