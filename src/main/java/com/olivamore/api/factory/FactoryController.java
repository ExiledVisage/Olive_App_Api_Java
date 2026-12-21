package com.olivamore.api.factory;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.ListResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Fabrikalar (docs/MULTI_TENANCY.md). */
@RestController
class FactoryController {

	/** Fabrikanin turleri ve menuleri yalniz super adminin (sirkete girmisken); sirket admini degistiremez. */
	private static final String SUPER_ADMIN = "hasRole('super_admin')";

	private final Factories factories;
	private final FactoryMenus menus;

	FactoryController(Factories factories, FactoryMenus menus) {
		this.factories = factories;
		this.menus = menus;
	}

	/** Giristen sonra fabrika secimi: girebildigi aktif fabrikalar. */
	@GetMapping("/api/me/factories")
	ListResponse<Factories.Choice> mine(@AuthenticationPrincipal CurrentUser user, Authentication authentication) {
		return new ListResponse<>(factories.choices(user.id(), FactoryAccess.allAccess(authentication)));
	}

	/** Sirket geneli: sirket ve fabrikalari (docs/COMPANY_OVERVIEW.md); butun fabrikalarla acilir. */
	@GetMapping("/api/company/factories")
	@PreAuthorize("hasAuthority('company.overview')")
	DataResponse<Factories.Company> company() {
		return DataResponse.of(factories.company(TenantContext.company().orElseThrow().name()));
	}

	@GetMapping("/api/factories")
	@PreAuthorize("hasAuthority('factory.manage')")
	ListResponse<Factories.Factory> all() {
		return new ListResponse<>(factories.all());
	}

	@GetMapping("/api/factories/{id}")
	@PreAuthorize("hasAuthority('factory.manage')")
	DataResponse<Factories.Factory> get(@PathVariable long id) {
		return DataResponse.of(factories.get(id));
	}

	@PostMapping("/api/factories")
	@PreAuthorize("hasAuthority('factory.manage')")
	ResponseEntity<DataResponse<Factories.Factory>> create(@RequestBody Factories.SaveRequest request) {
		return DataResponse.created(factories.create(request));
	}

	@PutMapping("/api/factories/{id}")
	@PreAuthorize("hasAuthority('factory.manage')")
	DataResponse<Factories.Factory> update(@PathVariable long id, @RequestBody Factories.SaveRequest request) {
		return DataResponse.of(factories.update(id, request));
	}

	/** Fabrikanin turleri, gorunen menuleri ve turlerin preseti (docs/FACTORY_NETWORK.md 1). */
	@GetMapping("/api/factories/{id}/menus")
	@PreAuthorize(SUPER_ADMIN)
	DataResponse<FactoryMenus.Setup> menus(@PathVariable long id) {
		return DataResponse.of(menus.setup(id));
	}

	/** Turler verilen kume olur, menuler turlerin presetine doner; bos kume: butun menuler. */
	@PutMapping("/api/factories/{id}/kinds")
	@PreAuthorize(SUPER_ADMIN)
	DataResponse<FactoryMenus.Setup> replaceKinds(@PathVariable long id,
		@RequestBody FactoryMenus.KindsRequest request) {
		return DataResponse.of(menus.replaceKinds(id, request));
	}

	@PutMapping("/api/factories/{id}/menus")
	@PreAuthorize(SUPER_ADMIN)
	DataResponse<FactoryMenus.Setup> replaceMenus(@PathVariable long id,
		@RequestBody FactoryMenus.MenusRequest request) {
		return DataResponse.of(menus.replaceMenus(id, request));
	}

	@PostMapping("/api/factories/{id}/menus/reset")
	@PreAuthorize(SUPER_ADMIN)
	DataResponse<FactoryMenus.Setup> resetMenus(@PathVariable long id) {
		return DataResponse.of(menus.resetMenus(id));
	}

	/** Kullanicinin fabrikalari (kullanici duzenleme). */
	@GetMapping("/api/users/{id}/factories")
	@PreAuthorize("hasAuthority('factory.manage')")
	DataResponse<List<Long>> userFactories(@PathVariable long id) {
		return DataResponse.of(factories.userFactories(id));
	}

	@PutMapping("/api/users/{id}/factories")
	@PreAuthorize("hasAuthority('factory.manage')")
	DataResponse<List<Long>> replaceUserFactories(@PathVariable long id,
		@RequestBody Factories.UserFactoriesRequest request) {
		return DataResponse.of(factories.replaceUserFactories(id, request));
	}

}
