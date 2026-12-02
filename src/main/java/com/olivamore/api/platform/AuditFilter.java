package com.olivamore.api.platform;

import com.olivamore.api.identity.CurrentUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * Sirkete girmis super adminin her degisikligi denetim kaydina (docs/MULTI_TENANCY.md): yontem, yol ve cevap kodu.
 * Okumalar ve giris/platform uclari (onlar kendi kaydini yazar) yazilmaz. Guvenlik zincirinden sonra calisir.
 */
class AuditFilter extends OncePerRequestFilter {

	private static final Set<String> READS = Set.of("GET", "HEAD", "OPTIONS");
	private static final String[] SKIPPED = {"/api/auth/", "/api/platform/"};

	private final AuditLog audit;

	AuditFilter(AuditLog audit) {
		this.audit = audit;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
		throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication == null || !(authentication.getPrincipal() instanceof CurrentUser user) || !user.acting()
			|| READS.contains(request.getMethod()) || skipped(request.getRequestURI())) {
			chain.doFilter(request, response);
			return;
		}
		try {
			chain.doFilter(request, response);
		} finally {
			audit.write(user.id(), user.companyId(), AuditLog.REQUEST,
				request.getMethod() + " " + request.getRequestURI() + " " + response.getStatus());
		}
	}

	private static boolean skipped(String path) {
		for (String prefix : SKIPPED) {
			if (path.startsWith(prefix)) {
				return true;
			}
		}
		return false;
	}

}
