package com.olivamore.api.platform;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.ListResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Super admin uclari (docs/MULTI_TENANCY.md); {@code /api/platform/me} giris yapan herkese. */
@RestController
class PlatformController {

	private static final String SUPER_ADMIN = "hasRole('super_admin')";

	/** Istegi yapanin sirketi; super admin sirkete girmisse {@code acting}. */
	record Session(boolean superAdmin, boolean acting, Company company) {
	}

	record Company(long id, String name, String slug) {
	}

	private final PlatformCompanies platform;
	private final PlatformFactoryKinds kinds;
	private final AuditLog audit;
	private final CompanyDirectory companies;

	PlatformController(PlatformCompanies platform, PlatformFactoryKinds kinds, AuditLog audit,
		CompanyDirectory companies) {
		this.platform = platform;
		this.kinds = kinds;
		this.audit = audit;
		this.companies = companies;
	}

	/** Uygulamanin ust seridi ve menude sirket adi. */
	@GetMapping("/api/platform/me")
	DataResponse<Session> me(@AuthenticationPrincipal CurrentUser user) {
		TenantContext.Company company = user.companyId() == null ? null
			: companies.find(user.companyId()).orElse(null);
		return DataResponse.of(session(user.superAdmin(), user.acting(), company));
	}

	@GetMapping("/api/platform/companies")
	@PreAuthorize(SUPER_ADMIN)
	ListResponse<PlatformCompanies.Summary> companies() {
		return new ListResponse<>(platform.all());
	}

	@GetMapping("/api/platform/companies/{id}")
	@PreAuthorize(SUPER_ADMIN)
	DataResponse<PlatformCompanies.Detail> company(@PathVariable long id) {
		return DataResponse.of(platform.get(id));
	}

	@PostMapping("/api/platform/companies")
	@PreAuthorize(SUPER_ADMIN)
	ResponseEntity<DataResponse<PlatformCompanies.Detail>> create(@AuthenticationPrincipal CurrentUser user,
		@RequestBody PlatformCompanies.CreateRequest request) {
		return DataResponse.created(platform.create(user, request));
	}

	@PatchMapping("/api/platform/companies/{id}")
	@PreAuthorize(SUPER_ADMIN)
	DataResponse<PlatformCompanies.Detail> update(@AuthenticationPrincipal CurrentUser user, @PathVariable long id,
		@RequestBody PlatformCompanies.UpdateRequest request) {
		return DataResponse.of(platform.update(user, id, request));
	}

	@PostMapping("/api/platform/companies/{id}/admins")
	@PreAuthorize(SUPER_ADMIN)
	ResponseEntity<DataResponse<PlatformCompanies.Admin>> addAdmin(@AuthenticationPrincipal CurrentUser user,
		@PathVariable long id, @RequestBody PlatformCompanies.AdminRequest request) {
		return DataResponse.created(platform.addAdmin(user, id, request));
	}

	/** Sirkete admin olarak girer: bu oturumun sonraki istekleri o sirkette (fabrika secimiyle). */
	@PostMapping("/api/platform/companies/{id}/enter")
	@PreAuthorize(SUPER_ADMIN)
	DataResponse<Session> enter(@AuthenticationPrincipal CurrentUser user, @PathVariable long id) {
		return DataResponse.of(session(true, true, platform.enter(user, id)));
	}

	@PostMapping("/api/platform/exit")
	@PreAuthorize(SUPER_ADMIN)
	DataResponse<Session> exit(@AuthenticationPrincipal CurrentUser user) {
		platform.exit(user);
		return DataResponse.of(session(true, false, null));
	}

	@GetMapping("/api/platform/audit-log")
	@PreAuthorize(SUPER_ADMIN)
	ListResponse<AuditLog.Entry> auditLog(@RequestParam(name = "company_id", required = false) Long companyId,
		@RequestParam(defaultValue = "100") int limit) {
		return new ListResponse<>(audit.latest(companyId, limit));
	}

	/** Gizlenebilen menuler (fabrika turu presetlerinde ve fabrikanin menu listesinde secilir). */
	@GetMapping("/api/platform/menus")
	@PreAuthorize(SUPER_ADMIN)
	ListResponse<PlatformFactoryKinds.Menu> menus() {
		return new ListResponse<>(kinds.menus());
	}

	/** Fabrika turleri ve presetleri (docs/FACTORY_NETWORK.md 1). */
	@GetMapping("/api/platform/factory-kinds")
	@PreAuthorize(SUPER_ADMIN)
	ListResponse<PlatformFactoryKinds.Kind> factoryKinds() {
		return new ListResponse<>(kinds.kinds());
	}

	@PostMapping("/api/platform/factory-kinds")
	@PreAuthorize(SUPER_ADMIN)
	ResponseEntity<DataResponse<PlatformFactoryKinds.Kind>> createFactoryKind(
		@AuthenticationPrincipal CurrentUser user, @RequestBody PlatformFactoryKinds.CreateRequest request) {
		return DataResponse.created(kinds.create(user, request));
	}

	@PatchMapping("/api/platform/factory-kinds/{key}")
	@PreAuthorize(SUPER_ADMIN)
	DataResponse<PlatformFactoryKinds.Kind> updateFactoryKind(@AuthenticationPrincipal CurrentUser user,
		@PathVariable String key, @RequestBody PlatformFactoryKinds.UpdateRequest request) {
		return DataResponse.of(kinds.update(user, key, request));
	}

	private static Session session(boolean superAdmin, boolean acting, TenantContext.Company company) {
		return new Session(superAdmin, acting,
			company == null ? null : new Company(company.id(), company.name(), company.slug()));
	}

}
