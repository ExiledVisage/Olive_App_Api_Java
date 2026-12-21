package com.olivamore.api.devdata;

import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.tenant.TenantMigrations;
import com.olivamore.api.shared.time.Timestamps;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
 * Bos veritabanina demo sirketleri (docs/MULTI_TENANCY.md "Demo veri", {@link DemoCompanies}): her sirket kendi
 * semasinda acilir; tanim verisi ({@code devdata/master-data.sql}) ayni iskelet, sirketin adlari ve calisanlari
 * kendi. Her fabrikada hasat basindan (1 Ekim) bitis gunune akis ({@link DemoFactory}) calisan uygulamanin API'si
 * uzerinden, ardindan yoklama ({@link DemoAttendance}). Ayni bitis gunu ve tohum ayni veriyi uretir.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DemoDataSeeder {

	/** Demo verinin varsayilan tohumu. */
	public static final long SEED = 2026;

	/** Testlerin ilk sirketi (tek fabrikali); sema {@code company_olivamore}. */
	public static final String COMPANY_SLUG = "olivamore";
	/** Testlerin ikinci sirketi (iki fabrikali: Ayvalik, Akhisar). */
	public static final String SECOND_COMPANY_SLUG = "anadoluzeytin";
	/** Sunucunun demo sirketleri (10). */
	public static final List<String> ALL_COMPANIES = DemoCompanies.ALL.stream().map(DemoCompanies.Profile::slug)
		.toList();
	/** Testlerin sirketleri. */
	public static final List<String> TEST_COMPANIES = DemoCompanies.TESTS.stream()
		.map(DemoCompanies.Profile::slug).toList();

	/** Demo super admin (hicbir sirkete ait degil), sifre {@code 123}. */
	public static final String SUPER_ADMIN_EMAIL = "superadmin@olivetrack.app";
	static final String SUPER_ADMIN_NAME = "Süper Admin";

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

	/** Akis hasat basindan (1 Ekim) son gune; son gun Ekim'den onceyse onceki yilin Ekim'i. */
	static LocalDate firstDay(LocalDate lastDay) {
		LocalDate october = LocalDate.of(lastDay.getYear(), 10, 1);
		return october.isAfter(lastDay) ? october.minusYears(1) : october;
	}

	/**
	 * @param lastDay   akisin son gunu (o gun 15:30'a kadar)
	 * @param port      calisan uygulamanin HTTP portu
	 * @param companies sirketlerin kisa adlari ({@link #ALL_COMPANIES}, {@link #TEST_COMPANIES}); sirayla acilir
	 */
	public void seed(LocalDate lastDay, long seed, int port, List<String> companies) {
		LocalDate firstDay = firstDay(lastDay);
		try {
			for (int i = 0; i < companies.size(); i++) {
				DemoCompanies.Profile profile = DemoCompanies.find(companies.get(i))
					.orElseThrow(() -> new IllegalArgumentException("Demo sirketi yok"));
				company(profile, seed + 100L * i, port, firstDay, lastDay);
			}
			TenantContext.system(() -> {
				// Komut satirindan acilmis olabilir
				jdbc.update("""
					insert into platform.users (is_super_admin, name, email, password, created_at, updated_at)
					values (true, ?, ?, ?, ?, ?) on conflict (email) do nothing
					""", SUPER_ADMIN_NAME, SUPER_ADMIN_EMAIL, DemoStaff.PASSWORD_123, firstDay.atTime(7, 0),
					firstDay.atTime(7, 0));
				signOut();
				return null;
			});
		}
		finally {
			Timestamps.useClock(Clock.systemUTC());
		}
	}

	/**
	 * Iki fabrikali sirketlerin fabrika agi ({@link DemoNetwork}), {@link #seed} bittikten sonra. Ayri adim: testlerin
	 * demo verisinde fabrika turu, arac ve sevkiyat yoktur, senaryolar onlarsiz kayitli.
	 */
	public void network(LocalDate lastDay, int port, List<String> companies) {
		try {
			for (String slug : companies) {
				DemoCompanies.Profile profile = DemoCompanies.find(slug)
					.orElseThrow(() -> new IllegalArgumentException("Demo sirketi yok"));
				if (DemoNetwork.fits(profile)) {
					long id = TenantContext.system(() -> jdbc.queryForObject(
						"select id from platform.companies where slug = ?", Long.class, slug));
					log.info("Fabrika agi: {}", profile.name());
					new DemoNetwork(jdbc, new TenantContext.Company(id, slug, profile.name(), true), profile, port, lastDay)
						.run();
				}
			}
			TenantContext.system(() -> {
				signOut();
				return null;
			});
		}
		finally {
			Timestamps.useClock(Clock.systemUTC());
		}
	}

	/** Seed'in actigi oturumlar kalmaz. */
	private void signOut() {
		jdbc.update("delete from platform.refresh_tokens");
		jdbc.update("delete from platform.auth_sessions");
	}

	/**
	 * Bir sirket: sema, fabrikalar, tanim verisi ve sirketin adlari, calisanlar, ikinci fabrikanin tanimlari
	 * (tablolarin sahibi olarak); sonra her fabrikada akis (o fabrikanin kapsaminda, API'den) ve yoklama.
	 */
	private void company(DemoCompanies.Profile profile, long seed, int port, LocalDate firstDay, LocalDate lastDay) {
		log.info("Demo sirketi: {} ({} fabrika)", profile.name(), profile.factories().size());
		TenantContext.Company company = migrations.provision(profile.name(), profile.slug());
		LocalDateTime createdAt = firstDay.atTime(7, 0);
		DemoStaff staff = TenantContext.asOwner(company, () -> {
			List<DemoCompanies.Site> sites = profile.factories();
			DemoCompanies.Site first = sites.getFirst();
			jdbc.update("update factories set name = ?, code = ?, latitude = ?, longitude = ? where id = 1",
				first.name(), first.code(), first.latitude(), first.longitude());
			for (int f = 1; f < sites.size(); f++) {
				DemoCompanies.Site site = sites.get(f);
				jdbc.update("insert into factories (id, name, code, is_active, latitude, longitude)"
					+ " values (?, ?, ?, true, ?, ?)", f + 1L, site.name(), site.code(), site.latitude(), site.longitude());
			}
			new ResourceDatabasePopulator(new ClassPathResource("devdata/master-data.sql")).execute(dataSource);
			sequences();
			new DemoCatalog(jdbc, profile).apply();
			DemoStaff people = new DemoStaff(jdbc, profile, company.id());
			people.create();
			jdbc.update("update quality_documents set owner_user_id = ?", people.person("muhendis").id());
			for (int f = 1; f < sites.size(); f++) {
				new FactoryCloner(jdbc).cloneInto(f + 1L);
			}
			finish(company, createdAt);
			return people;
		});
		for (int f = 0; f < profile.factories().size(); f++) {
			long factory = f + 1L;
			String prefix = f == 0 ? "P" : profile.factories().get(f).code();
			DemoStaff.Crew crew = staff.crew(f);
			long factorySeed = seed + f;
			TenantContext.inCompany(company, factory, () -> {
				new DemoFactory(new DemoApi(port, factory), jdbc, crew, prefix, factorySeed, firstDay, lastDay).run();
				return null;
			});
		}
		TenantContext.asOwner(company, () -> {
			new DemoAttendance(jdbc, profile, staff, firstDay, lastDay, seed).run();
			// Kapi kilidi en son: akis bu rollerin hesaplariyla API'den yazildi (docs/ATTENDANCE.md)
			jdbc.update("update roles set requires_gate = true where name in (?, ?, ?)", "operator",
				"production_operator", "warehouse_operator");
		});
	}

	/** Zaman damgalari simulasyonun ilk gunune; diziler en buyuk id'ye (sirketin semasi ve platform). */
	private void finish(TenantContext.Company company, LocalDateTime createdAt) {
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
		sequences();
	}

	/** Acik id'li satirlardan sonra diziler en buyuk id'ye. */
	private void sequences() {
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
