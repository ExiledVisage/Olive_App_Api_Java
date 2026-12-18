package com.olivamore.api.finishedproduct.run;

import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.PublicPage;
import com.olivamore.api.shared.web.throttle.Throttle;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sisedeki QR: kosuya herkese acik bag (giris gerekir) ve QR'in actigi sayfa (giris gerekmez, adres basina
 * dakikada 30 istek). Sayfa HTML.
 */
@RestController
class PublicTraceController {

	private final PublicTraceService traces;
	private final CompanyDirectory companies;

	PublicTraceController(PublicTraceService traces, CompanyDirectory companies) {
		this.traces = traces;
		this.companies = companies;
	}

	record Link(String url) {
	}

	/** Bag yoksa acilir, varsa aynisi; {@code ?regenerate=true} yeni anahtar (eski QR gecersiz). */
	@PostMapping("/api/finished-product-runs/{id}/public-link")
	@PreAuthorize("hasAuthority('finished_product_run.complete')")
	DataResponse<Link> link(@PathVariable long id,
		@RequestParam(name = "regenerate", defaultValue = "false") boolean regenerate) {
		return DataResponse.of(new Link(traces.link(id, regenerate)));
	}

	/** Cevap 204. */
	@DeleteMapping("/api/finished-product-runs/{id}/public-link")
	@PreAuthorize("hasAuthority('finished_product_run.complete')")
	ResponseEntity<Void> revoke(@PathVariable long id) {
		traces.revoke(id);
		return ResponseEntity.noContent().build();
	}

	/**
	 * Istemcinin Accept basligindan bagimsiz HTML (QR'i okutan her tarayici). Sirket kisa addan; kosu sirketin
	 * hangi fabrikasinda olursa olsun bulunur. Bilinmeyen ya da pasif sirket de "kayit yok".
	 */
	@GetMapping("/api/public/{company}/runs/{token}")
	@Throttle(maxAttempts = 30, decayMinutes = 1)
	ResponseEntity<String> page(@PathVariable String company, @PathVariable String token) {
		return PublicPage.response(companies.findBySlug(company).filter(TenantContext.Company::active)
			.flatMap(found -> TenantContext.allFactories(found, () -> traces.page(token))));
	}

}
