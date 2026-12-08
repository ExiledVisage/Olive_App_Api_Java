package com.olivamore.api.attendance;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.error.Problems;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;

/**
 * Kapi kilidi ({@link AttendanceGate}): kapali iken yalniz giris, fabrika secimi, giris karti, kendi mesaisi ve
 * izinleri acik; digeri 423 {@code {"code": "gate_closed"}}. Fabrika filtresinden sonra calisir (istegin fabrikasi
 * bellidir).
 */
class AttendanceGateFilter extends OncePerRequestFilter {

	static final String CODE = "gate_closed";
	static final List<String> OPEN_PATHS = List.of("/api/auth/", "/api/me/", "/api/app/", "/api/platform/",
		"/api/attendance/my-code", "/api/attendance/me", "/api/attendance/gate", "/api/leave/me");

	private final AttendanceGate gate;
	private final JsonMapper json;

	AttendanceGateFilter(AttendanceGate gate, JsonMapper json) {
		this.gate = gate;
		this.json = json;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
		throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		String path = request.getRequestURI();
		if (authentication == null || !(authentication.getPrincipal() instanceof CurrentUser user)
			|| user.companyId() == null || OPEN_PATHS.stream().anyMatch(path::startsWith)
			|| gate.status(user, authentication).open()) {
			chain.doFilter(request, response);
			return;
		}
		ProblemDetail problem = Problems.of(HttpStatus.LOCKED, AttendanceGate.CLOSED);
		problem.setProperty("code", CODE);
		Problems.write(request, response, problem, json);
	}

}
