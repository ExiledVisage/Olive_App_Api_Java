package com.olivamore.api.factory;

import com.olivamore.api.identity.auth.AuthService;
import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.tenant.TenantMigrations;
import com.olivamore.api.support.Api;
import com.olivamore.api.support.ApiClient.Response;
import com.olivamore.api.support.ApiIntegrationTest;
import com.olivamore.api.support.Tenants;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Sirket ayrimi (docs/MULTI_TENANCY.md, guvenlik katmanlari): her sirket kendi semasinda ve veritabani rolunde.
 * Demo sirketi Olivamore'un yanina bos bir ikinci sirket acilir; ne API'den ne veritabani rolunden obur sirketin
 * verisine ulasilir. Pasif sirketle giris yapilamaz.
 */
@ApiIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CompanyIsolationIT {

	private static final String OTHER = "ikinci";
	private static final String OTHER_ADMIN = "admin@ikinci.test";
	private static final String MAIN_ADMIN = "admin@olivamore.test";

	@LocalServerPort
	int port;

	@Autowired
	TenantMigrations migrations;

	@Autowired
	CompanyDirectory companies;

	@Autowired
	JdbcTemplate jdbc;

	private Api api;
	private TenantContext.Company other;

	@BeforeAll
	void setUp() {
		api = Api.on(port);
		other = migrations.provision("İkinci Zeytin", OTHER);
		// Ilk admin: platform'da sirketin kullanicisi, sirketin semasinda admin rolu
		TenantContext.asOwner(other, () -> {
			long id = jdbc.queryForObject("""
				insert into platform.users (name, email, password, created_at, updated_at)
				values ('İkinci Admin', ?, ?, now(), now()) returning id
				""", Long.class, OTHER_ADMIN, AuthService.hash("123"));
			jdbc.update("insert into user_roles (user_id, role_id) select ?, id from roles where name = 'admin'", id);
		});
		Api.data(api.as(OTHER_ADMIN).post("/api/customers", Map.of("name", "Yalnız İkinci'nin Müşterisi")));
	}

	@Test
	void eachCompanySeesOnlyItsOwnRecords() {
		List<String> mine = names(api.as(OTHER_ADMIN).get("/api/customers"));
		assertThat(mine).containsExactly("Yalnız İkinci'nin Müşterisi");
		assertThat(names(api.as(MAIN_ADMIN).get("/api/customers"))).isNotEmpty()
			.doesNotContain("Yalnız İkinci'nin Müşterisi");

		List<String> users = new ArrayList<>();
		Api.data(api.as(OTHER_ADMIN).get("/api/users")).forEach(u -> users.add(u.get("email").asString()));
		assertThat(users).containsExactly(OTHER_ADMIN);

		// Yeni sirket bos baslar: Olivamore'un tanklari, urunleri yok
		assertThat(Api.data(api.as(OTHER_ADMIN).get("/api/storage-units"))).isEmpty();
	}

	@Test
	void theCompanyRoleCannotReachAnotherCompanySchema() {
		TenantContext.inCompany(other, null, () -> {
			assertThatThrownBy(() -> jdbc.queryForObject("select count(*) from company_olivamore.customers",
				Long.class)).isInstanceOf(DataAccessException.class).rootCause()
				.hasMessageContaining("permission denied");
			// platform'da yalniz kendi kullanicilari
			assertThat(jdbc.queryForObject("select count(*) from platform.users", Long.class)).isEqualTo(1);
			return null;
		});
		TenantContext.inCompany(Tenants.main(companies), null, () -> {
			assertThatThrownBy(() -> jdbc.queryForObject("select count(*) from company_ikinci.customers",
				Long.class)).isInstanceOf(DataAccessException.class).rootCause()
				.hasMessageContaining("permission denied");
			return null;
		});
	}

	@Test
	void anInactiveCompanyCannotLogIn() {
		jdbc.update("update platform.companies set is_active = false where slug = ?", OTHER);
		companies.evict();
		try {
			Response login = api.as(null).post("/api/auth/login", Map.of("email", OTHER_ADMIN, "password", "123"));
			assertThat(login.status()).isEqualTo(403);
			assertThat(login.body()).contains("kapalı");
			// acik oturum da duser
			assertThat(api.as(OTHER_ADMIN).get("/api/customers").status()).isEqualTo(401);
		} finally {
			jdbc.update("update platform.companies set is_active = true where slug = ?", OTHER);
			companies.evict();
		}
	}

	/** Musteri listesi sayfali (content). */
	private static List<String> names(Response response) {
		assertThat(response.status()).as(response.body()).isEqualTo(200);
		List<String> names = new ArrayList<>();
		response.json().get("content").forEach(item -> names.add(item.get("name").asString()));
		return names;
	}

}
