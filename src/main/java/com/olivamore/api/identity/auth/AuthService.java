package com.olivamore.api.identity.auth;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.identity.security.IdentityWebConfig;
import com.olivamore.api.identity.user.User;
import com.olivamore.api.identity.user.UserRepository;
import com.olivamore.api.shared.error.HttpStatusException;
import com.olivamore.api.shared.error.ValidationFailedException;
import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;
import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Supplier;

@Service
public class AuthService {

	static final String WRONG_CREDENTIALS = "The provided credentials are incorrect.";
	static final String COMPANY_INACTIVE = "Şirketinizin hesabı şu an kapalı. Yöneticinize başvurun.";

	private static final int BCRYPT_MAX_BYTES = 72;

	private final UserRepository users;
	private final TokenService tokens;
	private final CompanyDirectory companies;

	AuthService(UserRepository users, TokenService tokens, CompanyDirectory companies) {
		this.users = users;
		this.tokens = tokens;
		this.companies = companies;
	}

	record Result(User user, TokenService.Tokens tokens) {
	}

	/** Kullanici yoksa da sifre yanlissa da ayni hata (hangisi oldugu sizdirilmaz). */
	@Transactional
	Result login(LoginRequest request) {
		User user = users.findFirstByEmail(request.email()).orElse(null);
		if (user == null || !IdentityWebConfig.PASSWORDS.matches(request.password(), user.getPassword())) {
			throw ValidationFailedException.of("email", WRONG_CREDENTIALS);
		}
		if (user.getCompanyId() != null
			&& companies.find(user.getCompanyId()).filter(TenantContext.Company::active).isEmpty()) {
			throw HttpStatusException.forbidden(COMPANY_INACTIVE);
		}
		return new Result(user, tokens.issue(user.getId()));
	}

	TokenService.Tokens refresh(String refreshToken) {
		return tokens.rotate(refreshToken);
	}

	@Transactional
	void logout(UUID sessionId) {
		tokens.revoke(sessionId);
	}

	/**
	 * Giris yapmis kullanicinin kaydi. Super admin platform'da hicbir sirkete ait degil: sirkete girmisken sirketin
	 * rolu onu goremez, sistem olarak okunur.
	 */
	User current(CurrentUser user) {
		Supplier<User> read = () -> users.findById(user.id()).orElseThrow();
		return user.superAdmin() ? TenantContext.system(read) : read.get();
	}

	/**
	 * Giris yapilmamis istekte (giris) kullanicinin rol ve izinlerini okumak icin: roller kullanicinin sirketinin
	 * semasinda (docs/MULTI_TENANCY.md). Sirketi olmayan hesapta sistem olarak.
	 */
	<T> T inCompanyOf(User user, Supplier<T> work) {
		if (user.getCompanyId() == null) {
			return work.get();
		}
		TenantContext.Company company = companies.find(user.getCompanyId()).orElseThrow();
		return TenantContext.inCompany(company, null, work);
	}

	/** 72 bayttan sonrasi yok sayilir; Spring uzun sifrede hata atiyor. */
	public static String hash(String password) {
		byte[] bytes = password.getBytes(StandardCharsets.UTF_8);
		if (bytes.length <= BCRYPT_MAX_BYTES) {
			return IdentityWebConfig.PASSWORDS.encode(password);
		}
		return BCrypt.hashpw(Arrays.copyOf(bytes, BCRYPT_MAX_BYTES), BCrypt.gensalt("$2y", 12));
	}

}
