package com.olivamore.api.shared.tenant;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.regex.Pattern;

/**
 * Havuzdan alinan her baglantiyi {@link TenantContext}'e gore ayarlar (docs/MULTI_TENANCY.md):
 * <ul>
 * <li>sirket: {@code set role company_x_app} (yalniz kendi semasina ve platform'daki kendi satirlarina yetkili),
 * {@code search_path = company_x, platform}, {@code app.company_id}, {@code app.factory_id},
 * {@code app.all_factories};</li>
 * <li>sistem: baglantinin kendi kullanicisi, {@code search_path} = sistem yolu (sunucuda yalniz platform).</li>
 * </ul>
 * Ayar baglanti her alindiginda yeniden yazilir; havuza donen baglantida kalan onceki sirket sonrakine gecmez.
 * Sema ve rol adlari kisa addan uretilir ve burada yeniden denetlenir (SQL'e metin olarak girer).
 */
public class TenantScopedDataSource extends DelegatingDataSource {

	private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9_]{0,62}");
	private static final Pattern SEARCH_PATH = Pattern.compile("[a-z][a-z0-9_]*(\\s*,\\s*[a-z][a-z0-9_]*)*");

	private final String systemSearchPath;

	public TenantScopedDataSource(DataSource target, String systemSearchPath) {
		super(target);
		if (!SEARCH_PATH.matcher(systemSearchPath).matches()) {
			throw new IllegalArgumentException("Gecersiz sistem search_path: " + systemSearchPath);
		}
		this.systemSearchPath = systemSearchPath;
	}

	@Override
	public Connection getConnection() throws SQLException {
		return scoped(super.getConnection());
	}

	@Override
	public Connection getConnection(String username, String password) throws SQLException {
		return scoped(super.getConnection(username, password));
	}

	private Connection scoped(Connection connection) throws SQLException {
		try (Statement statement = connection.createStatement()) {
			statement.execute(sql(TenantContext.current()));
		} catch (SQLException | RuntimeException e) {
			connection.close();
			throw e;
		}
		return connection;
	}

	String sql(TenantContext.Scope scope) {
		if (scope == null) {
			return "reset role; set search_path to " + systemSearchPath
				+ "; set app.company_id = ''; set app.factory_id = ''; set app.all_factories = 'off'";
		}
		TenantContext.Company company = scope.company();
		String schema = identifier(company.schema());
		String role = scope.owner() ? "reset role" : "set role " + identifier(company.role());
		// sayilar Long: metin birlestirme guvenli
		String factory = scope.factoryId() == null ? "" : Long.toString(scope.factoryId());
		return role + "; set search_path to " + schema + ", platform; set app.company_id = '" + company.id()
			+ "'; set app.factory_id = '" + factory + "'; set app.all_factories = '"
			+ (scope.allFactories() ? "on" : "off") + "'";
	}

	static String identifier(String name) {
		if (!IDENTIFIER.matcher(name).matches()) {
			throw new IllegalArgumentException("Gecersiz sema ya da rol adi: " + name);
		}
		return name;
	}

}
