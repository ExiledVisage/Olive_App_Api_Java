package com.olivamore.api.identity.security;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.identity.auth.TokenService;
import com.olivamore.api.identity.role.Role;
import com.olivamore.api.identity.user.User;
import com.olivamore.api.identity.user.UserRepository;
import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Dogrulanmis JWT'den giris yapmis kullanici. Oturum, kullanici, rol ve izinler her istekte veritabanindan okunur:
 * cikis, kullanici silme, yetki degisikligi ve sirketin pasiflesmesi token'in suresini beklemeden gecerli olur.
 * Oturum ve kullanici platform'da, roller ve izinler kullanicinin sirketinin semasinda (docs/MULTI_TENANCY.md).
 * <p>
 * Super admin hicbir sirkete ait degildir ({@code ROLE_super_admin}). Bir sirkete girdiyse (oturumda
 * {@code acting_company_id}) istekleri o sirkette admin olarak calisir; sirket pasiflesirse girisi duser.
 */
class AuthenticatedUserConverter implements Converter<Jwt, AbstractAuthenticationToken> {

	private static final String ROLE_PREFIX = "ROLE_";

	private final TokenService tokens;
	private final UserRepository users;
	private final Assignments assignments;
	private final CompanyDirectory companies;

	AuthenticatedUserConverter(TokenService tokens, UserRepository users, Assignments assignments,
		CompanyDirectory companies) {
		this.tokens = tokens;
		this.users = users;
		this.assignments = assignments;
		this.companies = companies;
	}

	@Override
	public AbstractAuthenticationToken convert(Jwt jwt) {
		long userId;
		UUID sessionId;
		try {
			userId = Long.parseLong(jwt.getSubject());
			sessionId = UUID.fromString(jwt.getClaimAsString(TokenService.SESSION_CLAIM));
		}
		catch (IllegalArgumentException | NullPointerException malformed) {
			throw invalid();
		}
		TokenService.ActiveSession session = tokens.active(sessionId, userId)
			.orElseThrow(AuthenticatedUserConverter::invalid);
		User user = users.findById(userId).orElseThrow(AuthenticatedUserConverter::invalid);
		if (user.isSuperAdmin()) {
			return superAdmin(user, sessionId, session.actingCompanyId());
		}
		if (user.getCompanyId() == null) {
			// Sirketi olmayan hesap: hicbir yetki yok
			return UsernamePasswordAuthenticationToken.authenticated(principal(user, sessionId, null, false), null,
				List.of());
		}
		CurrentUser principal = principal(user, sessionId, user.getCompanyId(), false);
		// Pasif sirketin acik oturumlari da duser
		TenantContext.Company company = companies.find(user.getCompanyId()).filter(TenantContext.Company::active)
			.orElseThrow(AuthenticatedUserConverter::invalid);
		List<GrantedAuthority> authorities = TenantContext.inCompany(company, null, () -> authorities(userId));
		return UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
	}

	/** Sirkete girmisse o sirketin admini; sirket pasiflestiyse girmemis sayilir. */
	private AbstractAuthenticationToken superAdmin(User user, UUID sessionId, Long actingCompanyId) {
		List<GrantedAuthority> authorities = new ArrayList<>();
		authorities.add(new SimpleGrantedAuthority(ROLE_PREFIX + Role.SUPER_ADMIN));
		Long company = actingCompanyId == null ? null
			: companies.find(actingCompanyId).filter(TenantContext.Company::active).map(TenantContext.Company::id)
				.orElse(null);
		if (company != null) {
			authorities.add(new SimpleGrantedAuthority(ROLE_PREFIX + Role.ADMIN));
		}
		return UsernamePasswordAuthenticationToken.authenticated(principal(user, sessionId, company, company != null),
			null, authorities);
	}

	private static CurrentUser principal(User user, UUID sessionId, Long companyId, boolean acting) {
		return new CurrentUser(user.getId(), user.getName(), user.getEmail(), sessionId, companyId,
			user.isSuperAdmin(), acting);
	}

	private List<GrantedAuthority> authorities(long userId) {
		List<GrantedAuthority> authorities = new ArrayList<>();
		assignments.roleNames(userId).forEach(role -> authorities.add(new SimpleGrantedAuthority(ROLE_PREFIX + role)));
		assignments.permissionNames(userId).forEach(name -> authorities.add(new SimpleGrantedAuthority(name)));
		return authorities;
	}

	private static InvalidBearerTokenException invalid() {
		return new InvalidBearerTokenException("Invalid session.");
	}

}
