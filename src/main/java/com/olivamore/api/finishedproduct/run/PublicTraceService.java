package com.olivamore.api.finishedproduct.run;

import com.olivamore.api.finishedproduct.RunOriginDirectory;
import com.olivamore.api.inventory.MaterialDirectory;
import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.web.PublicPage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Sisedeki QR (docs/GREENOPS_FEATURES.md 5b): dolum kosusuna tahmin edilemez bir anahtar; adres
 * {@code <public-base-url>/api/public/<sirket>/runs/<anahtar>} (sirketin kisa adi: hangi semaya bakilacagi,
 * docs/MULTI_TENANCY.md). Sayfa giris istemez, yalnizca secili bilgileri gosterir:
 * urun, lot (dolum), dolum tarihi, asitlik, cesit, hasat donemi (teslimatlarin varis araligi), tedarikci ve tarla.
 * Musteri, fiyat, kullanici ve tank gosterilmez. Alan adi gelene kadar sayfa "deneme" uyarisi tasir.
 */
@Service
class PublicTraceService {

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

	private final FinishedProductRunRepository runs;
	private final RunQueries queries;
	private final MaterialDirectory materials;
	private final RunOriginDirectory origins;
	private final String baseUrl;

	PublicTraceService(FinishedProductRunRepository runs, RunQueries queries, MaterialDirectory materials,
		RunOriginDirectory origins, @Value("${olive.public-base-url}") String baseUrl) {
		this.runs = runs;
		this.queries = queries;
		this.materials = materials;
		this.origins = origins;
		this.baseUrl = baseUrl.replaceAll("/+$", "");
	}

	/** Bag yoksa acilir; {@code regenerate} ise eski QR gecersiz olur. Yalnizca baslamis ya da bitmis kosu. */
	@Transactional
	String link(long runId, boolean regenerate) {
		FinishedProductRun run = find(runId);
		if (run.getStatus() != RunStatus.IN_PROGRESS && run.getStatus() != RunStatus.COMPLETED) {
			throw new BusinessRuleException("Şişe QR'ı yalnızca başlamış ya da tamamlanmış dolum için oluşturulur.");
		}
		if (run.getPublicToken() == null || regenerate) {
			run.changePublicToken(PublicPage.token());
		}
		return url(run.getPublicToken());
	}

	/** Bag kaldirilir; basilmis QR'lar artik sayfa acmaz. */
	@Transactional
	void revoke(long runId) {
		find(runId).changePublicToken(null);
	}

	/** Istegin sirketinin kisa adiyla. */
	String url(String token) {
		String company = TenantContext.company().orElseThrow().slug();
		return token == null ? null : baseUrl + "/api/public/" + company + "/runs/" + token;
	}

	/** Herkese acik sayfa; anahtar yoksa bos (404). */
	@Transactional(readOnly = true)
	Optional<String> page(String token) {
		if (token == null || token.isBlank() || token.length() > 40) {
			return Optional.empty();
		}
		return runs.findByPublicToken(token).map(this::render);
	}

	private String render(FinishedProductRun run) {
		List<Long> sources = queries.materialDisplays(List.of(run.getId())).stream()
			.map(RunQueries.MaterialDisplay::sourceMaterialId).toList();
		List<RunOriginDirectory.Delivery> deliveries = origins.deliveries(
			materials.originBatchIds(run.getId(), sources));
		Set<String> cultivars = new LinkedHashSet<>();
		deliveries.forEach(d -> cultivars.addAll(d.cultivars()));
		List<LocalDate> days = deliveries.stream().map(RunOriginDirectory.Delivery::receivedAt)
			.filter(Objects::nonNull).map(LocalDateTime::toLocalDate).sorted().toList();
		LocalDateTime filled = run.getCompletedAt() != null ? run.getCompletedAt() : run.getStartedAt();

		StringBuilder rows = new StringBuilder();
		PublicPage.row(rows, "Ürün", run.getProduct().getName());
		PublicPage.row(rows, "Lot", "Dolum #" + run.getId());
		PublicPage.row(rows, "Dolum tarihi", filled == null ? null : DAY.format(filled));
		for (RunQueries.ValueDisplay value : queries.valueDisplays(List.of(run.getId()))) {
			BigDecimal number = value.actualValue() != null ? value.actualValue() : value.estimatedValue();
			PublicPage.row(rows, value.attributeLabel(), number == null ? null : number.stripTrailingZeros().toPlainString());
		}
		PublicPage.row(rows, "Çeşit", cultivars.isEmpty() ? null : String.join(", ", cultivars));
		PublicPage.row(rows, "Hasat dönemi", days.isEmpty() ? null : DAY.format(days.getFirst())
			+ (days.getFirst().equals(days.getLast()) ? "" : " – " + DAY.format(days.getLast())));

		StringBuilder origin = new StringBuilder();
		// tarla girilmemis teslimatta kod ve konum bos
		deliveries.stream().map(d -> String.join(" · ", Stream.of(d.supplierName(), d.fieldCode(), d.fieldLocation())
				.filter(Objects::nonNull).filter(s -> !s.isBlank()).toList()))
			.filter(s -> !s.isBlank()).distinct().sorted(Comparator.naturalOrder())
			.forEach(s -> origin.append("<li>").append(PublicPage.escape(s)).append("</li>"));

		String name = run.getProduct().getName();
		return PublicPage.of(name, "<h1>" + PublicPage.escape(name) + "</h1>\n<table>" + rows
			+ "</table>\n<h1>Zeytinin geldiği yer</h1>\n"
			+ (origin.isEmpty() ? "<p>Bilgi yok.</p>" : "<ul>" + origin + "</ul>"));
	}

	private FinishedProductRun find(long id) {
		return runs.findById(id).orElseThrow(() -> new ModelNotFoundException("FinishedProductRun", id));
	}

}
