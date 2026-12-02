package com.olivamore.api.shared.factory;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Havuzdan alinan her baglantiyi {@link FactoryContext}'e gore ayarlar (docs/MULTI_TENANCY.md): fabrika kapsaminda
 * {@code olive_app} rolune gecer ve {@code app.factory_id}'yi yazar; satir guvenligi (RLS) fabrikanin tablolarini
 * suzer. Sistem kapsaminda baglantinin kendi kullanicisina doner (her seyi gorur). Ayar baglanti her alindiginda
 * yeniden yazilir; havuza donen baglantida kalan eski deger sonraki kullaniciya gecmez.
 */
public class FactoryScopedDataSource extends DelegatingDataSource {

	static final String ROLE = "olive_app";

	public FactoryScopedDataSource(DataSource target) {
		super(target);
	}

	@Override
	public Connection getConnection() throws SQLException {
		return scoped(super.getConnection());
	}

	@Override
	public Connection getConnection(String username, String password) throws SQLException {
		return scoped(super.getConnection(username, password));
	}

	private static Connection scoped(Connection connection) throws SQLException {
		FactoryContext.Scope scope = FactoryContext.current();
		String sql;
		if (scope == null) {
			sql = "reset role; set app.factory_id = ''";
		} else {
			// factoryId Long: metin birlestirme guvenli
			String factory = scope.factoryId() == null ? "" : Long.toString(scope.factoryId());
			sql = "set role " + ROLE + "; set app.factory_id = '" + factory + "'";
		}
		try (Statement statement = connection.createStatement()) {
			statement.execute(sql);
		} catch (SQLException | RuntimeException e) {
			connection.close();
			throw e;
		}
		return connection;
	}

}
