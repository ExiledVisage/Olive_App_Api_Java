package com.olivamore.api.identity;

import com.olivamore.api.identity.auth.AuthService;
import com.olivamore.api.identity.role.Role;
import com.olivamore.api.shared.tenant.TenantContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Platform hesaplari (docs/MULTI_TENANCY.md): super admin, sirketin ilk ve ek adminleri, oturumlarin sirkete
 * girisi. Herkese acik kayit yok; hesaplari super admin (sirketin adminleri) ve sirketin adminleri (calisanlar)
 * acar. Platform tablolari sistem olarak yazilir; admin rolu sirketin semasinda.
 */
@Component
public class Accounts {

	private final JdbcClient jdbc;

	Accounts(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** E-posta butun sistemde tekil. */
	public boolean emailTaken(String email) {
		return TenantContext.system(() -> jdbc.sql("select platform.email_taken(:email, null)")
			.param("email", email).query(Boolean.class).single());
	}

	/** Sirkete admin rolunde kullanici; butun fabrikalara girer (admin). */
	public long createCompanyAdmin(TenantContext.Company company, String name, String email, String password) {
		long id = TenantContext.system(() -> jdbc.sql("""
			insert into platform.users (company_id, name, email, password, created_at, updated_at)
			values (:company, :name, :email, :password, now(), now()) returning id
			""").param("company", company.id()).param("name", name).param("email", email)
			.param("password", AuthService.hash(password)).query(Long.class).single());
		TenantContext.inCompany(company, null, () -> jdbc.sql("""
			insert into user_roles (user_id, role_id) select :user, id from roles where name = :role
			""").param("user", id).param("role", Role.ADMIN).update());
		return id;
	}

	/** Hicbir sirkete ait olmayan platform yoneticisi. */
	public long createSuperAdmin(String name, String email, String password) {
		return TenantContext.system(() -> jdbc.sql("""
			insert into platform.users (company_id, is_super_admin, name, email, password, created_at, updated_at)
			values (null, true, :name, :email, :password, now(), now()) returning id
			""").param("name", name).param("email", email).param("password", AuthService.hash(password))
			.query(Long.class).single());
	}

	/**
	 * Super adminin sifresi; acik oturumlari kapanir.
	 *
	 * @return boyle bir super admin var mi
	 */
	public boolean resetSuperAdminPassword(String email, String password) {
		return TenantContext.system(() -> {
			int updated = jdbc.sql("""
				update platform.users set password = :password, updated_at = now()
				where email = :email and is_super_admin
				""").param("password", AuthService.hash(password)).param("email", email).update();
			jdbc.sql("""
				update platform.auth_sessions set revoked_at = now()
				where revoked_at is null
					and user_id in (select id from platform.users where email = :email and is_super_admin)
				""").param("email", email).update();
			return updated > 0;
		});
	}

	/** Super adminin oturumu sirkete girer ({@code companyId}) ya da cikar (bos). */
	public void act(UUID sessionId, Long companyId) {
		TenantContext.system(() -> jdbc.sql("update platform.auth_sessions set acting_company_id = :company "
			+ "where id = :session").param("company", companyId).param("session", sessionId).update());
	}

	/**
	 * Sirket pasiflesince: kullanicilarinin acik oturumlari kapanir, sirkete girmis super adminler cikar.
	 */
	public void closeCompanySessions(long companyId) {
		TenantContext.system(() -> {
			jdbc.sql("""
				update platform.auth_sessions set revoked_at = now()
				where revoked_at is null and user_id in (select id from platform.users where company_id = :company)
				""").param("company", companyId).update();
			return jdbc.sql("update platform.auth_sessions set acting_company_id = null "
				+ "where acting_company_id = :company").param("company", companyId).update();
		});
	}

}
