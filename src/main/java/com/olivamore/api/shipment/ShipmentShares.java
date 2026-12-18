package com.olivamore.api.shipment;

import com.olivamore.api.finishedproduct.RunOriginDirectory;
import com.olivamore.api.finishedproduct.ShippedBottles;
import com.olivamore.api.inventory.MaterialAttribute;
import com.olivamore.api.inventory.MaterialDirectory;
import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.web.PublicPage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Sevkiyatin gelis yolu paylasimi (docs/FACTORY_NETWORK.md 5): firmaya giden, yola cikmis sevkiyata tahmin edilemez
 * anahtar ve neyin gorunecegi. Fiyat, alici, calisan ve baska musteri hicbir secenekle gorunmez.
 * <p>
 * Alan sirket de OleOS kullaniyorsa QR'i kendi sevkiyatina baglar: yalniz kisa ad ve anahtar yazilir, icerik her
 * acilista gonderenin sirketinden, sayfadakiyle ayni sinirla okunur.
 */
@Service
class ShipmentShares {

	/** Sayfada gorunecekler. */
	record Options(boolean measurements, boolean harvest, boolean fields, boolean suppliers, boolean steps) {

		static final Options DEFAULTS = new Options(true, true, false, false, false);
	}

	/** @param url paylasim kapaliyken null; secenekler o zaman baslangic degerleri */
	record Share(String url, boolean measurements, boolean harvest, boolean fields, boolean suppliers, boolean steps) {
	}

	record Fact(String label, String value) {
	}

	/** @param places tedarikci ve/veya tarla; paylasilmadiysa bos @param steps islem adimlari */
	record Item(String name, BigDecimal quantity, String unit, List<Fact> facts, List<String> places,
		List<String> steps) {
	}

	/** Okutanin gordugu her sey. */
	record Origin(String company, String number, LocalDateTime departedAt, List<Item> items) {
	}

	/** Baska sirketin paylasimi. */
	record Link(String company, String token) {
	}

	private record ShareRecord(long shipmentId, String token, boolean measurements, boolean harvest, boolean fields,
		boolean suppliers, boolean steps, String number, LocalDateTime departedAt, Long orderId) {
	}

	private record Ends(Long fromFactoryId, Long fromPartnerId, Long toFactoryId, Long toPartnerId, String status) {
	}

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

	private final JdbcClient jdbc;
	private final Shipments shipments;
	private final MaterialDirectory materials;
	private final RunOriginDirectory origins;
	private final ShippedBottles bottles;
	private final String baseUrl;
	private final ZoneId zone;

	ShipmentShares(JdbcClient jdbc, Shipments shipments, MaterialDirectory materials, RunOriginDirectory origins,
		ShippedBottles bottles, @Value("${olive.public-base-url}") String baseUrl,
		@Value("${olive.shipment.zone:Europe/Istanbul}") String zone) {
		this.jdbc = jdbc;
		this.shipments = shipments;
		this.materials = materials;
		this.origins = origins;
		this.bottles = bottles;
		this.baseUrl = baseUrl.replaceAll("/+$", "");
		this.zone = ZoneId.of(zone);
	}

	// ---- gonderen ----------------------------------------------------------

	@Transactional(readOnly = true)
	Share get(long shipmentId) {
		requireShareable(shipmentId);
		return share(shipmentId);
	}

	/** Acar ya da acik paylasimda gorunenleri degistirir (QR ayni kalir). */
	@Transactional
	Share open(long shipmentId, Options options, long userId) {
		requireShareable(shipmentId);
		jdbc.sql("""
			insert into shipment_shares (shipment_id, token, measurements, harvest, fields, suppliers, steps, created_by,
				created_at, updated_at)
			values (:id, :token, :measurements, :harvest, :fields, :suppliers, :steps, :user, :now, :now)
			on conflict (shipment_id) do update set measurements = excluded.measurements, harvest = excluded.harvest,
				fields = excluded.fields, suppliers = excluded.suppliers, steps = excluded.steps,
				updated_at = excluded.updated_at
			""").param("id", shipmentId).param("token", PublicPage.token()).param("measurements", options.measurements())
			.param("harvest", options.harvest()).param("fields", options.fields()).param("suppliers", options.suppliers())
			.param("steps", options.steps()).param("user", userId).param("now", Timestamps.now()).update();
		return share(shipmentId);
	}

	/** Basilmis QR artik acilmaz; yeniden acilirsa adres degisir. */
	@Transactional
	void close(long shipmentId) {
		requireShareable(shipmentId);
		jdbc.sql("delete from shipment_shares where shipment_id = :id").param("id", shipmentId).update();
	}

	private Share share(long shipmentId) {
		String company = TenantContext.company().orElseThrow().slug();
		return find("h.shipment_id = :key", shipmentId)
			.map(s -> new Share(baseUrl + "/api/public/" + company + "/shipments/" + s.token(), s.measurements(),
				s.harvest(), s.fields(), s.suppliers(), s.steps()))
			.orElseGet(() -> {
				Options o = Options.DEFAULTS;
				return new Share(null, o.measurements(), o.harvest(), o.fields(), o.suppliers(), o.steps());
			});
	}

	private void requireShareable(long shipmentId) {
		Ends ends = ends(shipmentId);
		if (!Objects.equals(ends.fromFactoryId(), ShipmentLimits.factory()) || ends.toPartnerId() == null
			|| !List.of("in_transit", "delivered").contains(ends.status())) {
			throw new BusinessRuleException("Geliş yolu yalnız bu fabrikadan firmaya yola çıkmış sevkiyatta paylaşılır.");
		}
	}

	// ---- okutan ------------------------------------------------------------

	/** Sirketin butun fabrikalari gorunurken cagrilir; paylasim kapaliysa bos. */
	@Transactional(readOnly = true)
	Optional<Origin> origin(String token) {
		if (token == null || token.isBlank() || token.length() > 40) {
			return Optional.empty();
		}
		return find("h.token = :key", token).map(share -> new Origin(TenantContext.company().orElseThrow().name(),
			share.number(), share.departedAt(),
			shipments.get(share.shipmentId()).lines().stream().map(line -> item(share, line)).toList()));
	}

	private Item item(ShareRecord share, Shipments.Line line) {
		List<Fact> facts = new ArrayList<>();
		Set<Long> batches = new LinkedHashSet<>();
		switch (line.kind()) {
			case ShipmentSources.BULK -> {
				if (share.measurements()) {
					line.attributes().forEach(a -> fact(facts, a.label(), text(a)));
				}
				if (share.steps()) {
					fact(facts, "Çıktığı yer", line.sourceLabel());
				}
				jdbc.sql("select shipped_material_id from shipment_lines where id = :id and shipped_material_id is not null")
					.param("id", line.id()).query(Long.class).optional()
					.ifPresent(material -> batches.addAll(materials.originBatchIds(material)));
			}
			case ShipmentSources.PRODUCT -> {
				List<ShippedBottles.Filling> fillings = line.orderItemId() != null && share.orderId() != null
					? bottles.ofOrder(share.orderId(), line.finishedProductId()) : bottles.ofShipmentLine(line.id());
				for (ShippedBottles.Filling filling : fillings) {
					fact(facts, "Lot", "Dolum #" + filling.runId()
						+ (filling.filledAt() == null ? "" : " · " + day(filling.filledAt())));
					if (share.measurements()) {
						filling.values().forEach(v -> fact(facts, v.label()
							+ (fillings.size() > 1 ? " (#" + filling.runId() + ")" : ""), number(v.value())));
					}
					batches.addAll(filling.batchIds());
				}
			}
			case ShipmentSources.PACKAGING -> fact(facts, "Lot", jdbc.sql(
				"select coalesce(lot_code, '') from shipment_lines where id = :id").param("id", line.id())
				.query(String.class).single());
			default -> {
			}
		}
		List<RunOriginDirectory.Delivery> deliveries = share.harvest() || share.fields() || share.suppliers()
			? origins.deliveries(batches) : List.of();
		if (share.harvest()) {
			fact(facts, "Çeşit", String.join(", ", deliveries.stream().map(RunOriginDirectory.Delivery::cultivars)
				.flatMap(Collection::stream).distinct().toList()));
			fact(facts, "Hasat dönemi", period(deliveries));
		}
		List<String> places = deliveries.stream().map(d -> String.join(" · ", Stream.of(
				share.suppliers() ? d.supplierName() : null, share.fields() ? d.fieldCode() : null,
				share.fields() ? d.fieldLocation() : null).filter(Objects::nonNull).filter(s -> !s.isBlank()).toList()))
			.filter(s -> !s.isBlank()).distinct().sorted().toList();
		return new Item(line.description(), line.quantity(), line.unit(), facts, places,
			share.steps() ? origins.completedStages(batches) : List.of());
	}

	private String period(List<RunOriginDirectory.Delivery> deliveries) {
		List<LocalDateTime> times = deliveries.stream().map(RunOriginDirectory.Delivery::receivedAt)
			.filter(Objects::nonNull).sorted().toList();
		if (times.isEmpty()) {
			return null;
		}
		String first = day(times.getFirst());
		String last = day(times.getLast());
		return first.equals(last) ? first : first + " – " + last;
	}

	private String day(LocalDateTime utc) {
		return DAY.format(utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone));
	}

	private static void fact(List<Fact> facts, String label, String value) {
		if (label != null && value != null && !value.isBlank()) {
			facts.add(new Fact(label, value));
		}
	}

	private static String text(MaterialAttribute a) {
		String value = a.valueDecimal() != null ? number(a.valueDecimal())
			: a.valueInteger() != null ? a.valueInteger().toString()
			: a.valueBoolean() != null ? (a.valueBoolean() ? "Evet" : "Hayır") : a.valueText();
		return value == null || a.unit() == null || a.unit().isBlank() ? value : value + " " + a.unit();
	}

	private static String number(BigDecimal value) {
		return value.stripTrailingZeros().toPlainString().replace('.', ',');
	}

	String html(Origin origin) {
		StringBuilder body = new StringBuilder("<h1>").append(PublicPage.escape(origin.company())).append("</h1>\n<table>");
		PublicPage.row(body, "Sevkiyat", origin.number());
		PublicPage.row(body, "Yola çıkış", origin.departedAt() == null ? null : day(origin.departedAt()));
		body.append("</table>\n");
		for (Item item : origin.items()) {
			body.append("<h1>").append(PublicPage.escape(item.name())).append("</h1>\n<table>");
			PublicPage.row(body, "Miktar", number(item.quantity()) + " " + switch (item.unit()) {
				case "ADET" -> "adet";
				case "KG" -> "kg";
				case "LITRE" -> "L";
				default -> item.unit();
			});
			item.facts().forEach(fact -> PublicPage.row(body, fact.label(), fact.value()));
			body.append("</table>\n");
			list(body, "Geldiği yer", item.places());
			list(body, "İşlem adımları", item.steps());
		}
		return PublicPage.of(origin.company() + " " + origin.number(), body.toString());
	}

	private static void list(StringBuilder body, String title, List<String> entries) {
		if (!entries.isEmpty()) {
			body.append("<h2>").append(title).append("</h2>\n<ul>");
			entries.forEach(entry -> body.append("<li>").append(PublicPage.escape(entry)).append("</li>"));
			body.append("</ul>\n");
		}
	}

	// ---- alan sirket -------------------------------------------------------

	/** Firmadan gelen sevkiyata gonderenin paylasimi; gecerliligine cagiran bakar. */
	@Transactional
	Shipments.Shipment attach(long shipmentId, Link link) {
		requireReceived(shipmentId);
		jdbc.sql("update shipments set origin_company = :company, origin_token = :token, updated_at = :now where id = :id")
			.param("company", link.company()).param("token", link.token()).param("now", Timestamps.now())
			.param("id", shipmentId).update();
		return shipments.get(shipmentId);
	}

	@Transactional
	Shipments.Shipment detach(long shipmentId) {
		return attach(shipmentId, new Link(null, null));
	}

	@Transactional(readOnly = true)
	Optional<Link> attached(long shipmentId) {
		ends(shipmentId);
		return jdbc.sql("select origin_company as company, origin_token as token from shipments"
			+ " where id = :id and origin_token is not null").param("id", shipmentId).query(Link.class).optional();
	}

	private void requireReceived(long shipmentId) {
		Ends ends = ends(shipmentId);
		if (ends.fromPartnerId() == null || !Objects.equals(ends.toFactoryId(), ShipmentLimits.factory())
			|| ends.status().equals("cancelled")) {
			throw new BusinessRuleException("Geliş yolu yalnız bu fabrikaya firmadan gelen sevkiyata bağlanır.");
		}
	}

	private Ends ends(long shipmentId) {
		return jdbc.sql("select from_factory_id, from_partner_id, to_factory_id, to_partner_id, status from shipments"
			+ " where id = :id").param("id", shipmentId).query(Ends.class).optional()
			.orElseThrow(() -> new ModelNotFoundException("Shipment", shipmentId));
	}

	private Optional<ShareRecord> find(String condition, Object key) {
		return jdbc.sql("select h.*, s.number, s.departed_at, s.order_id from shipment_shares h"
			+ " join shipments s on s.id = h.shipment_id where " + condition).param("key", key)
			.query(ShareRecord.class).optional();
	}

}
