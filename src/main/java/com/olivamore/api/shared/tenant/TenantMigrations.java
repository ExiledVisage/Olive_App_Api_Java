package com.olivamore.api.shared.tenant;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Semalarin kurulumu (docs/MULTI_TENANCY.md): once {@code platform} ({@code db/platform}), sonra her sirketin semasi
 * ({@code db/migration}, sirket basina ayri Flyway gecmisi). Uygulama acilirken hepsi guncellenir (bir sirketin
 * migration'i basarisizsa uygulama baslamaz).
 * <p>
 * Yeni sirket ({@link #provision}): platformda kayit, sirketin veritabani rolu (giris yok, yalniz uygulamanin
 * gecebilecegi rol), sema, rolun platform'daki yetkileri (kendi satirlari, RLS) ve migration'lar.
 */
@Component
public class TenantMigrations implements InitializingBean {

	public static final String PLATFORM = "platform";
	private static final String PLATFORM_PATH = "set search_path to platform";
	private static final Pattern SLUG = Pattern.compile("[a-z][a-z0-9]{1,39}");

	private final DataSource dataSource;
	private final JdbcClient jdbc;
	private final CompanyDirectory companies;
	private final boolean migrateOnStartup;

	TenantMigrations(DataSource dataSource, JdbcClient jdbc, CompanyDirectory companies,
		@Value("${olive.tenancy.migrate-on-startup:true}") boolean migrateOnStartup) {
		this.dataSource = dataSource;
		this.jdbc = jdbc;
		this.companies = companies;
		this.migrateOnStartup = migrateOnStartup;
	}

	@Override
	public void afterPropertiesSet() {
		if (migrateOnStartup) {
			migrateAll();
		}
	}

	/** Platform ve butun sirketlerin semalari. */
	public void migrateAll() {
		migratePlatform();
		companies.all().forEach(company -> prepare(company.slug()));
	}

	public void migratePlatform() {
		TenantContext.system(() -> Flyway.configure().dataSource(dataSource).initSql(PLATFORM_PATH).schemas(PLATFORM)
			.locations("classpath:db/platform").load().migrate());
	}

	/** Yeni sirket: platform kaydi, rol, sema ve migration'lar. Sema bos baslar (ilk fabrika "Merkez"). */
	public TenantContext.Company provision(String name, String slug) {
		checkSlug(slug);
		long id = TenantContext.system(() -> jdbc.sql("""
			insert into platform.companies (name, slug, created_at, updated_at) values (:name, :slug, now(), now())
			returning id
			""").param("name", name).param("slug", slug).query(Long.class).single());
		companies.evict();
		prepare(slug);
		return companies.find(id).orElseThrow();
	}

	/**
	 * Sirketin rolu, semasi, platform yetkileri ve migration'lari; tekrar calistirilabilir (acilista ve test verisi
	 * geri yuklenirken).
	 */
	public void prepare(String slug) {
		checkSlug(slug);
		String schema = TenantContext.schemaOf(slug);
		String role = TenantContext.roleOf(slug);
		TenantContext.system(() -> {
			jdbc.sql("""
				do $$ begin
					if not exists (select 1 from pg_roles where rolname = '%s') then
						create role %s nologin;
					end if;
				end $$
				""".formatted(role, role)).update();
			jdbc.sql("grant " + role + " to current_user").update();
			jdbc.sql("create schema if not exists " + schema).update();
			jdbc.sql("grant usage on schema platform to " + role).update();
			jdbc.sql("grant select on platform.companies to " + role).update();
			// Fabrika turleri ve menu presetleri butun sirketlerde ortak; yalniz super admin yazar
			jdbc.sql("grant select on platform.app_menus, platform.factory_kinds, platform.factory_kind_menus to "
				+ role).update();
			jdbc.sql("grant select, insert, update, delete on platform.users, platform.auth_sessions, "
				+ "platform.refresh_tokens to " + role).update();
			jdbc.sql("grant usage, select on all sequences in schema platform to " + role).update();
			return null;
		});
		// Flyway sirketin semasini search_path'in basina ekler; geri kalani yalniz platform olmali
		TenantContext.system(() -> Flyway.configure().dataSource(dataSource).initSql(PLATFORM_PATH).schemas(schema)
			.locations("classpath:db/migration")
			.placeholders(Map.of("company_schema", schema, "company_role", role)).load().migrate());
	}

	private static void checkSlug(String slug) {
		if (slug == null || !SLUG.matcher(slug).matches()) {
			throw new IllegalArgumentException("Gecersiz sirket kisa adi: " + slug);
		}
	}

}
