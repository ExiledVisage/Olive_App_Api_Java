package com.olivamore.api.partner;

import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.ListResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Firmalar (baska sirketler) ve tesisleri (docs/FACTORY_NETWORK.md 2). */
@RestController
@RequestMapping("/api/partners")
class PartnerController {

	private final PartnerService partners;

	PartnerController(PartnerService partners) {
		this.partners = partners;
	}

	/** {@code ?role} buyer, sender ya da carrier. */
	@GetMapping
	@PreAuthorize("hasAuthority('partner.view')")
	ListResponse<PartnerResponse> index(@RequestParam(name = "is_active", required = false) Boolean isActive,
		@RequestParam(required = false) String role, @RequestParam(required = false) String search) {
		return new ListResponse<>(partners.all(isActive, role, search));
	}

	@GetMapping("/{id}")
	@PreAuthorize("hasAuthority('partner.view')")
	DataResponse<PartnerResponse> show(@PathVariable long id) {
		return DataResponse.of(partners.get(id));
	}

	@PostMapping
	@PreAuthorize("hasAuthority('partner.manage')")
	ResponseEntity<DataResponse<PartnerResponse>> store(@Valid @RequestBody CreatePartnerRequest request) {
		return DataResponse.created(partners.create(request));
	}

	@PatchMapping("/{id}")
	@PreAuthorize("hasAuthority('partner.manage')")
	DataResponse<PartnerResponse> update(@PathVariable long id, @Valid @RequestBody UpdatePartnerRequest request) {
		return DataResponse.of(partners.update(id, request));
	}

	@DeleteMapping("/{id}")
	@PreAuthorize("hasAuthority('partner.manage')")
	Map<String, String> destroy(@PathVariable long id) {
		partners.delete(id);
		return Map.of("message", "Firma silindi.");
	}

	@PostMapping("/{id}/sites")
	@PreAuthorize("hasAuthority('partner.manage')")
	ResponseEntity<DataResponse<PartnerSiteResponse>> storeSite(@PathVariable long id,
		@Valid @RequestBody CreatePartnerSiteRequest request) {
		return DataResponse.created(partners.createSite(id, request));
	}

	@PatchMapping("/{id}/sites/{siteId}")
	@PreAuthorize("hasAuthority('partner.manage')")
	DataResponse<PartnerSiteResponse> updateSite(@PathVariable long id, @PathVariable long siteId,
		@Valid @RequestBody UpdatePartnerSiteRequest request) {
		return DataResponse.of(partners.updateSite(id, siteId, request));
	}

	@DeleteMapping("/{id}/sites/{siteId}")
	@PreAuthorize("hasAuthority('partner.manage')")
	Map<String, String> destroySite(@PathVariable long id, @PathVariable long siteId) {
		partners.deleteSite(id, siteId);
		return Map.of("message", "Tesis silindi.");
	}

}
