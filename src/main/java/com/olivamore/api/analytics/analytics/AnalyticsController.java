package com.olivamore.api.analytics.analytics;

import com.olivamore.api.analytics.analytics.AnalyticsResponse.CustomerDetail;
import com.olivamore.api.analytics.analytics.AnalyticsResponse.Customers;
import com.olivamore.api.analytics.analytics.AnalyticsResponse.Ias;
import com.olivamore.api.analytics.analytics.AnalyticsResponse.Report;
import com.olivamore.api.analytics.analytics.AnalyticsResponse.Suppliers;
import com.olivamore.api.analytics.analytics.AnalyticsResponse.Yield;
import com.olivamore.api.shared.web.DataResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Analiz ekrani ve rapor olusturucu; hepsi {@code ?from=Y-m-d&to=Y-m-d} ister, en fazla iki yil. */
@RestController
@PreAuthorize("hasAuthority('analytics.view')")
class AnalyticsController {

	private final AnalyticsService analytics;
	private final Comparison comparison;

	AnalyticsController(AnalyticsService analytics, Comparison comparison) {
		this.analytics = analytics;
		this.comparison = comparison;
	}

	/** {@code ?product_type_id=}, {@code ?supplier_id=} ile daraltilabilir. */
	@GetMapping("/api/analytics/yield")
	DataResponse<Yield> yield(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
		@RequestParam(name = "product_type_id", required = false) String productTypeId,
		@RequestParam(name = "supplier_id", required = false) String supplierId) {
		return DataResponse.of(analytics.yield(from, to, productTypeId, supplierId));
	}

	/** IAS sekmesi; {@code ?product_type_id=}, {@code ?supplier_id=} ile daraltilabilir. */
	@GetMapping("/api/analytics/ias")
	DataResponse<Ias> ias(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
		@RequestParam(name = "product_type_id", required = false) String productTypeId,
		@RequestParam(name = "supplier_id", required = false) String supplierId) {
		return DataResponse.of(analytics.ias(from, to, productTypeId, supplierId));
	}

	@GetMapping("/api/analytics/suppliers")
	DataResponse<Suppliers> suppliers(@RequestParam(required = false) String from,
		@RequestParam(required = false) String to,
		@RequestParam(name = "product_type_id", required = false) String productTypeId) {
		return DataResponse.of(analytics.suppliers(from, to, productTypeId));
	}

	/** Karsilastirilabilen gruplar (alim kanali yalnizca fiyat yetkisiyle). */
	@GetMapping("/api/analytics/compare")
	DataResponse<List<Comparison.Subject>> compareSubjects(Authentication authentication) {
		return DataResponse.of(comparison.subjects(prices(authentication)));
	}

	/** Grubun karsilastirilabilen ozellikleri (fiyat yetkisi yoksa maliyet ve kanal yok). */
	@GetMapping("/api/analytics/compare/{subject}/metrics")
	DataResponse<List<CompareSubject.Metric>> compareMetrics(@PathVariable String subject,
		Authentication authentication) {
		return DataResponse.of(comparison.metrics(subject, prices(authentication)));
	}

	/** Secicideki kalemler: hareketli gruplarda donemdekiler, en buyukten. */
	@GetMapping("/api/analytics/compare/{subject}/options")
	DataResponse<List<CompareSubject.Item>> compareOptions(@PathVariable String subject,
		@RequestParam(required = false) String from, @RequestParam(required = false) String to,
		@RequestParam(name = "product_type_id", required = false) String productTypeId,
		Authentication authentication) {
		return DataResponse.of(comparison.options(subject, from, to, productTypeId, prices(authentication)));
	}

	/**
	 * Karsilastirma: {@code ?ids=} (2-50), {@code ?metrics=} (verilmezse hepsi), donem (donem grubunda yok), istege
	 * bagli {@code product_type_id}, {@code supplier_id}, {@code field_id}; {@code ?series=} tek ozelligin aylik
	 * degerleri.
	 */
	@GetMapping("/api/analytics/compare/{subject}")
	DataResponse<Comparison.Result> compare(@PathVariable String subject, @RequestParam(required = false) String ids,
		@RequestParam(required = false) String metrics, @RequestParam(required = false) String from,
		@RequestParam(required = false) String to,
		@RequestParam(name = "product_type_id", required = false) String productTypeId,
		@RequestParam(name = "supplier_id", required = false) String supplierId,
		@RequestParam(name = "field_id", required = false) String fieldId,
		@RequestParam(required = false) String series, Authentication authentication) {
		return DataResponse.of(comparison.compare(subject, new Comparison.Query(ids, metrics, from, to, productTypeId,
			supplierId, fieldId, series), prices(authentication)));
	}

	private static boolean prices(Authentication authentication) {
		return authentication != null && authentication.getAuthorities().stream()
			.anyMatch(a -> Comparison.PRICE_PERMISSION.equals(a.getAuthority()));
	}

	@GetMapping("/api/analytics/customers")
	DataResponse<Customers> customers(@RequestParam(required = false) String from,
		@RequestParam(required = false) String to) {
		return DataResponse.of(analytics.customers(from, to));
	}

	@GetMapping("/api/analytics/customers/{id}")
	DataResponse<CustomerDetail> customer(@PathVariable long id, @RequestParam(required = false) String from,
		@RequestParam(required = false) String to) {
		return DataResponse.of(analytics.customer(id, from, to));
	}

	@GetMapping("/api/analytics/catalog")
	DataResponse<ReportSpec.Catalog> catalog() {
		return DataResponse.of(ReportSpec.catalog());
	}

	/** {@code ?metric=&group=&chart=} ve kaynaga uyan filtreler; tutarsiz secim 422. */
	@GetMapping("/api/analytics/query")
	DataResponse<Report> query(@ModelAttribute ReportQuery query) {
		return DataResponse.of(analytics.report(query));
	}

}
