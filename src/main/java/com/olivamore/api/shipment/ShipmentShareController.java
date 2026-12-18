package com.olivamore.api.shipment;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.PublicPage;
import com.olivamore.api.shared.web.throttle.Throttle;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gelis yolu paylasimi: gonderenin ayarlari, QR'in actigi girissiz sayfa, alan sirketin QR'i sevkiyatina baglamasi.
 * Baska sirketin paylasimi acik islem yokken okunur ({@link TenantContext}).
 */
@RestController
class ShipmentShareController {

	/** Adresin sunucusuna bakilmaz: alan adi degisse de basilmis QR baglanir. */
	private static final Pattern LINK = Pattern.compile("/api/public/([a-z0-9_]{1,63})/shipments/([A-Za-z0-9_-]{20,40})$");

	/** Gelmeyen secenek kapali. */
	record OptionsRequest(Boolean measurements, Boolean harvest, Boolean fields, Boolean suppliers, Boolean steps) {

		ShipmentShares.Options options() {
			return new ShipmentShares.Options(Boolean.TRUE.equals(measurements), Boolean.TRUE.equals(harvest),
				Boolean.TRUE.equals(fields), Boolean.TRUE.equals(suppliers), Boolean.TRUE.equals(steps));
		}
	}

	record LinkRequest(@NotBlank(message = MessageKeys.REQUIRED) String url) {
	}

	private final ShipmentShares shares;
	private final CompanyDirectory companies;

	ShipmentShareController(ShipmentShares shares, CompanyDirectory companies) {
		this.shares = shares;
		this.companies = companies;
	}

	@GetMapping("/api/shipments/{id}/share")
	@PreAuthorize("hasAuthority('shipment.create')")
	DataResponse<ShipmentShares.Share> share(@PathVariable long id) {
		return DataResponse.of(shares.get(id));
	}

	@PutMapping("/api/shipments/{id}/share")
	@PreAuthorize("hasAuthority('shipment.create')")
	DataResponse<ShipmentShares.Share> open(@PathVariable long id, @RequestBody OptionsRequest request,
		@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(shares.open(id, request.options(), user.id()));
	}

	/** Cevap 204. */
	@DeleteMapping("/api/shipments/{id}/share")
	@PreAuthorize("hasAuthority('shipment.create')")
	ResponseEntity<Void> close(@PathVariable long id) {
		shares.close(id);
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/api/public/{company}/shipments/{token}")
	@Throttle(maxAttempts = 30, decayMinutes = 1)
	ResponseEntity<String> page(@PathVariable String company, @PathVariable String token) {
		return PublicPage.response(read(new ShipmentShares.Link(company, token)).map(shares::html));
	}

	/** Okutulan QR firmadan gelen sevkiyata baglanir; yeniden okutulursa degisir. */
	@PutMapping("/api/shipments/{id}/origin")
	@PreAuthorize("hasAuthority('shipment.receive')")
	DataResponse<Shipments.Shipment> attach(@PathVariable long id, @Valid @RequestBody LinkRequest request) {
		Matcher matcher = LINK.matcher(request.url().trim());
		if (!matcher.find()) {
			throw new BusinessRuleException("Bu QR bir sevkiyatın geliş yolu değil.");
		}
		ShipmentShares.Link link = new ShipmentShares.Link(matcher.group(1), matcher.group(2));
		if (read(link).isEmpty()) {
			throw new BusinessRuleException("Bu paylaşım bulunamadı ya da gönderen kapatmış.");
		}
		return DataResponse.of(shares.attach(id, link));
	}

	@DeleteMapping("/api/shipments/{id}/origin")
	@PreAuthorize("hasAuthority('shipment.receive')")
	DataResponse<Shipments.Shipment> detach(@PathVariable long id) {
		return DataResponse.of(shares.detach(id));
	}

	/** Bagli paylasimin simdiki hali. */
	@GetMapping("/api/shipments/{id}/origin")
	@PreAuthorize("hasAuthority('shipment.view')")
	DataResponse<ShipmentShares.Origin> origin(@PathVariable long id) {
		ShipmentShares.Link link = shares.attached(id)
			.orElseThrow(() -> new BusinessRuleException("Bu sevkiyata geliş yolu bağlanmamış."));
		return DataResponse.of(read(link)
			.orElseThrow(() -> new BusinessRuleException("Gönderen bu paylaşımı kapatmış.")));
	}

	private Optional<ShipmentShares.Origin> read(ShipmentShares.Link link) {
		return companies.findBySlug(link.company()).filter(TenantContext.Company::active)
			.flatMap(found -> TenantContext.allFactories(found, () -> shares.origin(link.token())));
	}

}
