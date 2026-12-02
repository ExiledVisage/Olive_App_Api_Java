package com.olivamore.api.platform;

import com.olivamore.api.identity.Accounts;
import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.error.HttpStatusException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.tenant.TenantMigrations;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Sirketler, super adminin gozunden (docs/MULTI_TENANCY.md). Platform tablolari sistem olarak; sirketin tablolari
 * (fabrikalar, admin rolu) sirketin kendi roluyle okunur. Her degisiklik denetim kaydina yazilir.
 * <p>
 * Islem (transaction) yok: yeni sirketin semasi Flyway ile kurulur. Bu yuzden once butun alanlar denetlenir, sonra
 * sirket acilir.
 */
@Service
class PlatformCompanies {

	private static final Pattern SLUG = Pattern.compile("[a-z][a-z0-9]{1,39}");
	private static final int MAX_NAME = 255;
	private static final int MAX_CODE = 20;
	private static final int MIN_PASSWORD = 8;
	static final String INACTIVE = "Şirket pasif; girmeden önce etkinleştirin.";

	/** Liste satiri: sirketin ozeti (yalniz sayilar). */
	record Summary(long id, String name, String slug, boolean isActive, int factoryCount, int userCount,
		LocalDateTime lastLoginAt, LocalDateTime createdAt) {
	}

	record Factory(long id, String name, String code, boolean isActive) {
	}

	record Admin(long id, String name, String email) {
	}

	record Detail(long id, String name, String slug, boolean isActive, int userCount, LocalDateTime lastLoginAt,
		LocalDateTime createdAt, List<Factory> factories, List<Admin> admins) {
	}

	/** Yeni sirket: ilk fabrika ve ilk admin birlikte. */
	record CreateRequest(String name, String slug, String factoryName, String factoryCode, String adminName,
		String adminEmail, String adminPassword) {
	}

	/** Verilmeyen alan degismez. Pasif sirketin kullanicilari giris yapamaz, veri silinmez. */
	record UpdateRequest(String name, Boolean isActive) {
	}

	record AdminRequest(String name, String email, String password) {
	}

	/** Platform satiri: kullanici sayisi ve son giris. */
	private record Platform(long id, String name, String slug, boolean isActive, int userCount,
		LocalDateTime lastLoginAt, LocalDateTime createdAt) {
	}

	private static final String PLATFORM = """
		select c.id, c.name, c.slug, c.is_active,
			(select count(*) from platform.users u where u.company_id = c.id) as user_count,
			(select max(s.created_at) at time zone 'UTC' from platform.auth_sessions s
				join platform.users u on u.id = s.user_id where u.company_id = c.id) as last_login_at,
			c.created_at
		from platform.companies c
		""";

	private final JdbcClient jdbc;
	private final CompanyDirectory companies;
	private final TenantMigrations migrations;
	private final Accounts accounts;
	private final AuditLog audit;

	PlatformCompanies(JdbcClient jdbc, CompanyDirectory companies, TenantMigrations migrations, Accounts accounts,
		AuditLog audit) {
		this.jdbc = jdbc;
		this.companies = companies;
		this.migrations = migrations;
		this.accounts = accounts;
		this.audit = audit;
	}

	/** Butun sirketler, ada gore. */
	List<Summary> all() {
		List<Platform> rows = TenantContext.system(() -> jdbc.sql(PLATFORM + " order by c.name, c.id")
			.query(Platform.class).list());
		Map<Long, TenantContext.Company> byId = companies.all().stream()
			.collect(Collectors.toMap(TenantContext.Company::id, Function.identity()));
		return rows.stream().map(row -> new Summary(row.id(), row.name(), row.slug(), row.isActive(),
			factories(byId.get(row.id())).size(), row.userCount(), row.lastLoginAt(), row.createdAt())).toList();
	}

	Detail get(long id) {
		Platform row = TenantContext.system(() -> jdbc.sql(PLATFORM + " where c.id = :id").param("id", id)
			.query(Platform.class).optional()).orElseThrow(() -> new ModelNotFoundException("Company", id));
		TenantContext.Company company = company(id);
		return new Detail(row.id(), row.name(), row.slug(), row.isActive(), row.userCount(), row.lastLoginAt(),
			row.createdAt(), factories(company), admins(company));
	}

	Detail create(CurrentUser actor, CreateRequest request) {
		ValidationErrors errors = new ValidationErrors();
		String name = text(request.name(), "name", MAX_NAME, errors);
		String slug = Texts.trim(request.slug());
		if (slug == null || slug.isEmpty()) {
			errors.add("slug", MessageKeys.REQUIRED);
		} else if (!SLUG.matcher(slug).matches()) {
			errors.add("slug", MessageKeys.SLUG);
		} else if (companies.findBySlug(slug).isPresent()) {
			errors.add("slug", MessageKeys.UNIQUE);
		}
		String factoryName = text(request.factoryName(), "factory_name", MAX_NAME, errors);
		String factoryCode = text(request.factoryCode(), "factory_code", MAX_CODE, errors);
		String adminName = text(request.adminName(), "admin_name", MAX_NAME, errors);
		String adminEmail = email(request.adminEmail(), "admin_email", errors);
		password(request.adminPassword(), "admin_password", errors);
		errors.throwIfAny();

		TenantContext.Company company = migrations.provision(name, slug);
		// Migration ilk fabrikayi "Merkez" acar; verilen ad ve kodla
		TenantContext.allFactories(company, () -> jdbc.sql("""
			update factories set name = :name, code = :code, updated_at = now() at time zone 'UTC'
			where id = (select min(id) from factories)
			""").param("name", factoryName).param("code", factoryCode.toUpperCase(Locale.ROOT)).update());
		accounts.createCompanyAdmin(company, adminName, adminEmail, request.adminPassword());
		audit.write(actor.id(), company.id(), AuditLog.COMPANY_CREATE,
			"slug=" + slug + ", factory=" + factoryName + ", admin=" + adminEmail);
		return get(company.id());
	}

	Detail update(CurrentUser actor, long id, UpdateRequest request) {
		Detail current = get(id);
		ValidationErrors errors = new ValidationErrors();
		String name = request.name() == null ? current.name() : text(request.name(), "name", MAX_NAME, errors);
		errors.throwIfAny();
		boolean active = request.isActive() == null ? current.isActive() : request.isActive();
		TenantContext.system(() -> jdbc.sql("""
			update platform.companies set name = :name, is_active = :active, updated_at = now() at time zone 'UTC'
			where id = :id
			""").param("name", name).param("active", active).param("id", id).update());
		companies.evict();
		if (current.isActive() && !active) {
			accounts.closeCompanySessions(id);
		}
		audit.write(actor.id(), id, AuditLog.COMPANY_UPDATE, "name=" + name + ", is_active=" + active);
		return get(id);
	}

	Admin addAdmin(CurrentUser actor, long id, AdminRequest request) {
		TenantContext.Company company = company(id);
		ValidationErrors errors = new ValidationErrors();
		String name = text(request.name(), "name", MAX_NAME, errors);
		String email = email(request.email(), "email", errors);
		password(request.password(), "password", errors);
		errors.throwIfAny();
		long userId = accounts.createCompanyAdmin(company, name, email, request.password());
		audit.write(actor.id(), id, AuditLog.COMPANY_ADMIN, "admin=" + email);
		return new Admin(userId, name, email);
	}

	/** Super admin sirkete admin olarak girer; pasif sirkete girilmez. */
	TenantContext.Company enter(CurrentUser actor, long id) {
		TenantContext.Company company = company(id);
		if (!company.active()) {
			throw HttpStatusException.unprocessable(INACTIVE);
		}
		accounts.act(actor.sessionId(), id);
		audit.write(actor.id(), id, AuditLog.COMPANY_ENTER, null);
		return company;
	}

	void exit(CurrentUser actor) {
		accounts.act(actor.sessionId(), null);
		if (actor.acting()) {
			audit.write(actor.id(), actor.companyId(), AuditLog.COMPANY_EXIT, null);
		}
	}

	private TenantContext.Company company(long id) {
		return companies.find(id).orElseThrow(() -> new ModelNotFoundException("Company", id));
	}

	/** Sirketin fabrikalari, sirketin roluyle (butun fabrikalar). */
	private List<Factory> factories(TenantContext.Company company) {
		return TenantContext.allFactories(company, () -> jdbc.sql(
			"select id, name, code, is_active from factories order by name, id").query(Factory.class).list());
	}

	/** Admin rolundeki kullanicilar; kullanicilar platform'da, roller sirketin semasinda. */
	private List<Admin> admins(TenantContext.Company company) {
		return TenantContext.inCompany(company, null, () -> jdbc.sql("""
			select u.id, u.name, u.email from users u
			where exists (select 1 from user_roles ur join roles r on r.id = ur.role_id
				where ur.user_id = u.id and r.name = 'admin')
			order by u.name, u.id
			""").query(Admin.class).list());
	}

	private static String text(String value, String field, int max, ValidationErrors errors) {
		String text = Texts.trim(value);
		if (text == null || text.isEmpty()) {
			errors.add(field, MessageKeys.REQUIRED);
			return null;
		}
		if (text.length() > max) {
			errors.add(field, MessageKeys.SIZE_MAX, "max", max);
		}
		return text;
	}

	private String email(String value, String field, ValidationErrors errors) {
		String email = text(value, field, MAX_NAME, errors);
		if (email == null) {
			return null;
		}
		if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
			errors.add(field, MessageKeys.EMAIL);
		} else if (accounts.emailTaken(email)) {
			errors.add(field, MessageKeys.UNIQUE);
		}
		return email;
	}

	private static void password(String value, String field, ValidationErrors errors) {
		if (value == null || value.isBlank()) {
			errors.add(field, MessageKeys.REQUIRED);
		} else if (value.length() < MIN_PASSWORD) {
			errors.add(field, MessageKeys.SIZE_MIN, "min", MIN_PASSWORD);
		}
	}

}
