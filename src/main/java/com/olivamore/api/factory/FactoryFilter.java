package com.olivamore.api.factory;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.error.Problems;
import com.olivamore.api.shared.factory.FactoryContext;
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

/**
 * Istegin fabrikasi (docs/MULTI_TENANCY.md). Giris yapmis istekte {@code X-Factory-Id} basligi fabrikayi secer;
 * kullanici o fabrikaya giremiyorsa 403. Baslik yoksa ve kullanicinin tek fabrikasi varsa o secilir; yoksa istek
 * fabrikasiz calisir (sirket duzeyindeki veri gorunur, fabrikanin verisi bos). Entegrasyon uclari sirketin: sistem
 * olarak calisir (stok toplamlari butun fabrikalardan; cekilen siparis baglantinin fabrikasina acilir). Giris ve
 * fabrika listesi uclari basliga bakmaz: secili fabrika pasiflesse de kullanici listeyi alip yeniden secebilir.
 * <p>
 * Guvenlik zincirinden sonra calisir (giris yapan kullanici bellidir). FactoryWebConfig'te FilterRegistrationBean
 * ile kaydedilir.
 */
class FactoryFilter extends OncePerRequestFilter {

	static final String HEADER = "X-Factory-Id";
	static final String COMPANY_PATHS = "/api/integrations/";
	static final List<String> UNSCOPED_PATHS = List.of("/api/auth/", "/api/me/factories");

	private final Factories factories;
	private final JsonMapper json;

	FactoryFilter(Factories factories, JsonMapper json) {
		this.factories = factories;
		this.json = json;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
		throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication == null || !(authentication.getPrincipal() instanceof CurrentUser user)
			|| request.getRequestURI().startsWith(COMPANY_PATHS)) {
			chain.doFilter(request, response);
			return;
		}
		String path = request.getRequestURI();
		boolean all = FactoryAccess.allAccess(authentication);
		String header = request.getHeader(HEADER);
		Long factoryId;
		if (UNSCOPED_PATHS.stream().anyMatch(path::startsWith)) {
			factoryId = null;
		} else if (header != null && !header.isBlank()) {
			try {
				factoryId = Long.parseLong(header.strip());
			} catch (NumberFormatException e) {
				reject(request, response, HttpStatus.BAD_REQUEST, "Geçersiz fabrika.");
				return;
			}
			if (!factories.canEnter(user.id(), factoryId, all)) {
				reject(request, response, HttpStatus.FORBIDDEN, "Bu fabrikaya erişiminiz yok.");
				return;
			}
		} else {
			List<Factories.Choice> choices = factories.choices(user.id(), all);
			factoryId = choices.size() == 1 ? choices.getFirst().id() : null;
		}
		Object previous = FactoryContext.open(factoryId);
		try {
			chain.doFilter(request, response);
		} finally {
			FactoryContext.restore(previous);
		}
	}

	private void reject(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String detail)
		throws IOException {
		Problems.write(request, response, Problems.of(status, detail), json);
	}

}
