package com.olivamore.api.devdata;

import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.tenant.TenantMigrations;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.net.URI;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

/**
 * Bos veritabanini demo veriyle doldurur ({@link DemoDataSeeder}: 10 sirket, 1 Ekim - bugun), sonra uygulamayi
 * kapatir.
 * <pre>
 * ./mvnw spring-boot:run -Dspring-boot.run.arguments=--seed           # veritabani bossa
 * ./mvnw spring-boot:run -Dspring-boot.run.arguments="--seed --fresh" # once her seyi sil
 * ./mvnw spring-boot:run -Dspring-boot.run.arguments="--seed --companies=olivamore,anadoluzeytin"
 * </pre>
 * Semalar uygulama acilirken kurulmus olur ({@link TenantMigrations}); demo sirketi seed sirasinda acilir, veri
 * calisan uygulamanin API'si uzerinden yazilir.
 * Dolu veritabanina yuklemeyi reddeder. {@code --fresh} yalnizca yerel adreslerde calisir.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class SeedCommand implements ApplicationRunner {

	private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "::1", "[::1]");

	private final DataSource dataSource;
	private final TenantMigrations migrations;
	private final DemoDataSeeder seeder;
	private final ConfigurableApplicationContext context;

	@Override
	public void run(ApplicationArguments args) throws Exception {
		if (!args.containsOption("seed")) {
			return;
		}
		int exitCode = 1;
		try {
			List<String> companies = args.containsOption("companies")
				? List.of(String.join(",", args.getOptionValues("companies")).split(","))
				: DemoDataSeeder.ALL_COMPANIES;
			exitCode = seed(args.containsOption("fresh"), companies);
		}
		finally {
			int code = exitCode;
			System.exit(SpringApplication.exit(context, () -> code));
		}
	}

	private int seed(boolean fresh, List<String> companies) throws Exception {
		String url = jdbcUrl();
		if (fresh) {
			if (!isLocal(url)) {
				log.error("--fresh yalnizca yerel veritabaninda calisir, durduruldu: {}", url);
				return 1;
			}
			log.warn("--fresh: {} icindeki her sey siliniyor", url);
			JdbcTemplate jdbc = new JdbcTemplate(dataSource);
			TenantContext.system(() -> {
				// platform ve butun sirket semalari (docs/MULTI_TENANCY.md)
				jdbc.queryForList("""
					select quote_ident(nspname) from pg_namespace
					where nspname = 'platform' or nspname like 'company\\_%'
					""", String.class).forEach(schema -> jdbc.execute("DROP SCHEMA " + schema + " CASCADE"));
				return null;
			});
			migrations.migratePlatform();
		}
		if (!seeder.isEmpty()) {
			log.error("Veritabani bos degil, seed yuklenmedi: {}. Bastan kurmak icin: --seed --fresh", url);
			return 1;
		}
		long started = System.currentTimeMillis();
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		int port = ((WebServerApplicationContext) context).getWebServer().getPort();
		seeder.seed(today, DemoDataSeeder.SEED, port, companies);
		seeder.network(today, port, companies);
		log.info("Seed tamam: {} sirket, {} ile biten akis, {} ms ({})", companies.size(), today,
			System.currentTimeMillis() - started, url);
		return 0;
	}

	private String jdbcUrl() throws Exception {
		try (Connection c = dataSource.getConnection()) {
			return c.getMetaData().getURL();
		}
	}

	static boolean isLocal(String jdbcUrl) {
		if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:")) {
			return false;
		}
		try {
			String host = URI.create(jdbcUrl.substring("jdbc:".length())).getHost();
			return host != null && LOCAL_HOSTS.contains(host);
		}
		catch (IllegalArgumentException e) {
			return false;
		}
	}

}
