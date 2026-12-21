package com.olivamore.api.factory;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.error.Problems;
import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Istegin sirketi ve fabrikasi (docs/MULTI_TENANCY.md). Sirket istemciden alinmaz: giris yapan kullanicinin
 * sirketidir; istek o sirketin semasinda ve veritabani rolunde calisir. Fabrikayi {@code X-Factory-Id} secer;
 * kullanici o fabrikaya giremiyorsa 403. Baslik yoksa ve kullanicinin tek fabrikasi varsa o secilir; yoksa istek
 * fabrikasiz calisir (sirket duzeyindeki veri gorunur, fabrikanin verisi bos).
 * <ul>
 * <li>Giris ve fabrika listesi uclari basliga bakmaz: secili fabrika pasiflesse de kullanici listeyi alip yeniden
 * secebilir.</li>
 * <li>Entegrasyon uclari sirketin butun fabrikalarini gorur (toplam stok; cekilen siparis baglantinin
 * fabrikasina acilir).</li>
 * <li>Platform uclari ({@code /api/platform/}, super admin) hicbir sirketin kapsaminda calismaz.</li>
 * <li>Sirketi olmayan hesap (sirkete girmemis super admin) yalniz giris ve platform uclarini kullanir. Sirkete
 * girmis super adminin istekleri o sirkette.</li>
 * </ul>
 * Guvenlik zincirinden sonra calisir (giris yapan kullanici bellidir). FactoryWebConfig'te FilterRegistrationBean
 * ile kaydedilir.
 */
class FactoryFilter extends OncePerRequestFilter {

	static final String HEADER = "X-Factory-Id";
	/** Butun fabrikalarla acilir: entegrasyonlar ve sirket geneli (docs/COMPANY_OVERVIEW.md). */
	static final List<String> COMPANY_PATHS = List.of("/api/integrations/", "/api/company/");
	static final String PLATFORM_PATHS = "/api/platform/";
	static final List<String> UNSCOPED_PATHS = List.of("/api/auth/", "/api/me/factories");

	private final Factories factories;
	private final CompanyDirectory companies;
	private final JsonMapper json;

	FactoryFilter(Factories factories, CompanyDirectory companies, JsonMapper json) {
		this.factories = factories;
		this.companies = companies;
		this.json = json;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
		throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication == null || !(authentication.getPrincipal() instanceof CurrentUser user)) {
			chain.doFilter(request, response);
			return;
		}
		String path = request.getRequestURI();
		if (path.startsWith(PLATFORM_PATHS)) {
			chain.doFilter(request, response);
			return;
		}
		Optional<TenantContext.Company> company = user.companyId() == null ? Optional.empty()
			: companies.find(user.companyId());
		if (company.isEmpty()) {
			if (path.startsWith("/api/auth/")) {
				chain.doFilter(request, response);
			} else {
				reject(request, response, HttpStatus.FORBIDDEN, "Hesabınız bir şirkete bağlı değil.");
			}
			return;
		}
		// Fabrika denetimi de sirketin semasinda; restore en bastaki duruma doner
		Object previous = TenantContext.open(company.get(), null, false);
		try {
			if (COMPANY_PATHS.stream().anyMatch(path::startsWith)) {
				TenantContext.open(company.get(), null, true);
			} else if (UNSCOPED_PATHS.stream().noneMatch(path::startsWith)) {
				Selection selection = factory(request, response, user, authentication);
				if (selection.rejected()) {
					return;
				}
				TenantContext.open(company.get(), selection.factoryId(), false);
			}
			chain.doFilter(request, response);
		} finally {
			TenantContext.restore(previous);
		}
	}

	/** @param factoryId bos: fabrika secilmedi; {@code rejected}: cevap yazildi */
	private record Selection(Long factoryId, boolean rejected) {
	}

	private Selection factory(HttpServletRequest request, HttpServletResponse response, CurrentUser user,
		Authentication authentication) throws IOException {
		boolean all = FactoryAccess.allAccess(authentication);
		String header = request.getHeader(HEADER);
		if (header == null || header.isBlank()) {
			List<Long> choices = factories.enterable(user.id(), all);
			return new Selection(choices.size() == 1 ? choices.getFirst() : null, false);
		}
		long factoryId;
		try {
			factoryId = Long.parseLong(header.strip());
		} catch (NumberFormatException e) {
			reject(request, response, HttpStatus.BAD_REQUEST, "Geçersiz fabrika.");
			return new Selection(null, true);
		}
		if (!factories.canEnter(user.id(), factoryId, all)) {
			reject(request, response, HttpStatus.FORBIDDEN, "Bu fabrikaya erişiminiz yok.");
			return new Selection(null, true);
		}
		return new Selection(factoryId, false);
	}

	private void reject(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String detail)
		throws IOException {
		Problems.write(request, response, Problems.of(status, detail), json);
	}

}
