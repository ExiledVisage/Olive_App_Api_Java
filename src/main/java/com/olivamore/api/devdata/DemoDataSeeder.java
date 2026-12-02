package com.olivamore.api.devdata;

import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.tenant.TenantMigrations;
import com.olivamore.api.shared.time.Timestamps;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Bos veritabanina demo fabrika: once sirket acilir (platform kaydi ve kendi semasi, docs/MULTI_TENANCY.md), sonra
 * sirketin semasina tanim verisi ({@code devdata/master-data.sql}) ve bitis gunune kadar bir yillik akis
 * ({@link DemoFactory}) calisan uygulamanin API'si uzerinden. Ayni bitis gunu ve tohum ayni veriyi uretir.
 */
@Component
@RequiredArgsConstructor
public class DemoDataSeeder {

	/** Demo verinin varsayilan tohumu. */
	public static final long SEED = 2026;

	/** Demo sirketi; sema {@code company_olivamore}. */
	public static final String COMPANY_SLUG = "olivamore";
	static final String COMPANY_NAME = "Olivamore";

	/** Demo super admin (hicbir sirkete ait degil), sifre {@code 123}. */
	public static final String SUPER_ADMIN_EMAIL = "superadmin@olivetrack.app";
	static final String SUPER_ADMIN_NAME = "Süper Admin";
	/** Demo kullanicilarinin sifresi {@code 123} (master-data.sql ile ayni ozet). */
	private static final String PASSWORD_123 = "$2y$12$.1wjegORyxIF82qFmEsE7.rjgzakb4Lv3dY4FwMw0kNwQctzJWvFy";

	/**
	 * Bos veritabani olcutu: sirket yoksa veritabani bos sayilir (komut satirindan acilmis super admin olabilir).
	 */
	static final String EMPTY_CHECK = "select not exists (select 1 from platform.companies)";

	private final DataSource dataSource;
	private final JdbcTemplate jdbc;
	private final TenantMigrations migrations;

	public boolean isEmpty() {
		return TenantContext.system(() -> Boolean.TRUE.equals(jdbc.queryForObject(EMPTY_CHECK, Boolean.class)));
	}

	/**
	 * @param lastDay akisin son gunu (o gun 15:30'a kadar)
	 * @param port    calisan uygulamanin HTTP portu
	 */
	public void seed(LocalDate lastDay, long seed, int port) {
		LocalDate firstDay = lastDay.minusYears(1);
		TenantContext.Company company = migrations.provision(COMPANY_NAME, COMPANY_SLUG);
		try {
			// Tanim verisi ve akisin dogrudan SQL'i sirketin semasinda, tablolarin sahibi olarak
			TenantContext.asOwner(company, () -> {
				loadMasterData(company, firstDay.atTime(7, 0));
				new DemoFactory(new DemoApi(port), jdbc, seed, firstDay, lastDay).run();
			});
			TenantContext.system(() -> {
				// Komut satirindan acilmis olabilir
				jdbc.update("""
					insert into platform.users (is_super_admin, name, email, password, created_at, updated_at)
					values (true, ?, ?, ?, ?, ?) on conflict (email) do nothing
					""", SUPER_ADMIN_NAME, SUPER_ADMIN_EMAIL, PASSWORD_123, firstDay.atTime(7, 0),
					firstDay.atTime(7, 0));
				jdbc.update("delete from platform.refresh_tokens");
				jdbc.update("delete from platform.auth_sessions");
				return null;
			});
		}
		finally {
			Timestamps.useClock(Clock.systemUTC());
		}
	}

	/** Sirketin semasinda (search_path); kullanicilar platform'da bu sirketle. */
	private void loadMasterData(TenantContext.Company company, LocalDateTime createdAt) {
		new ResourceDatabasePopulator(new ClassPathResource("devdata/master-data.sql")).execute(dataSource);
		List<String> tables = jdbc.queryForList("""
			select format('%I.%I', table_schema, table_name) from information_schema.columns
			where table_schema = current_schema() and column_name in ('created_at', 'updated_at')
			group by table_schema, table_name having count(*) = 2 order by 1
			""", String.class);
		for (String table : tables) {
			jdbc.update("update " + table + " set created_at = ?, updated_at = ?", createdAt, createdAt);
		}
		jdbc.update("update platform.users set created_at = ?, updated_at = ?, email_verified_at = ? "
			+ "where company_id = ?", createdAt, createdAt, createdAt, company.id());
		jdbc.queryForList("""
			select format('select setval(%L, (select max(%I) from %I.%I))',
				pg_get_serial_sequence(format('%I.%I', table_schema, table_name), column_name), column_name,
				table_schema, table_name)
			from information_schema.columns
			where table_schema in (current_schema(), 'platform')
				and pg_get_serial_sequence(format('%I.%I', table_schema, table_name), column_name) is not null
			""", String.class).forEach(sql -> jdbc.queryForList(sql));
	}

}
