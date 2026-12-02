package com.olivamore.api.factory;

import com.olivamore.api.identity.CurrentUser;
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

	private final Factories factories;

	FactoryController(Factories factories) {
		this.factories = factories;
	}

	/** Giristen sonra fabrika secimi: girebildigi aktif fabrikalar. */
	@GetMapping("/api/me/factories")
	ListResponse<Factories.Choice> mine(@AuthenticationPrincipal CurrentUser user, Authentication authentication) {
		return new ListResponse<>(factories.choices(user.id(), FactoryAccess.allAccess(authentication)));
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
