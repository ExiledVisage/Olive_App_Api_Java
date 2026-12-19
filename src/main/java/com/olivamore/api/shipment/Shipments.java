package com.olivamore.api.shipment;

import com.olivamore.api.finishedproduct.FinishedProductDirectory;
import com.olivamore.api.finishedproduct.ShelfOperations;
import com.olivamore.api.inventory.MaterialAttribute;
import com.olivamore.api.inventory.MaterialDirectory;
import com.olivamore.api.inventory.ReceivingTank;
import com.olivamore.api.inventory.StockOperations;
import com.olivamore.api.packaging.PackagingDirectory;
import com.olivamore.api.packaging.PackagingShipments;
import com.olivamore.api.partner.PartnerAccounts;
import com.olivamore.api.product.ProductDirectory;
import com.olivamore.api.sales.OrderShipments;
import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Sevkiyatlar (docs/FACTORY_NETWORK.md 4): hazirlaniyor, yolda, teslim edildi; iptal yalniz yola cikmadan.
 * Hazirlayan uc gonderen fabrikadir (firmadan gelende alan fabrika); teslimi alan fabrika, firmaya gidende gonderen
 * fabrika isaretler.
 * <p>
 * Satirlar stoga baglidir ({@code other} disinda): yola cikista gonderenin tankindan, partisinden, rafindan ya da
 * ambalaj lotundan duser; teslimde alan fabrikanin sectigi tanka ve raflara, ambalaj ayni numarali lota girer. Alan
 * fabrika gonderenin kaydini goremedigi icin ozellikler, lot numarasi ve tedarikci satirda tasinir. Firmaya gidende
 * teslim stogu degistirmez; firmadan gelende ozellikler ve lot numarasi teslimde yazilir.
 */
@Service
class Shipments {

	static final List<String> STATUSES = List.of("open", "preparing", "in_transit", "delivered", "cancelled");
	private static final String ORDER_PICKS = "Sipariş için ayrılan";

	static final List<String> DIRECTIONS = List.of("outgoing", "incoming");

	/** @param name fabrikanin ya da firmanin adi */
	record End(Long factoryId, Long partnerId, Long siteId, String name, String siteName) {
	}

	record Driver(Long userId, String name, String phone) {
	}

	record Weighing(BigDecimal grossKg, BigDecimal tareKg, BigDecimal netKg) {

		static Weighing of(BigDecimal gross, BigDecimal tare) {
			return gross == null || tare == null ? null : new Weighing(gross, tare, gross.subtract(tare));
		}
	}

	record Line(long id, String kind, Long materialId, Long finishedProductId, Long slotId, Long packagingLotId,
		Long productionProductTypeId, Long packagingItemId, String description, String sourceLabel, BigDecimal quantity,
		String unit, BigDecimal weightKg, BigDecimal receivedQuantity, String targetLabel,
		List<MaterialAttribute> attributes, Long orderItemId) {
	}

	/**
	 * Teslimde satir icin yazilanlar; miktardan sonrasi yalniz fabrikamiza gelende. @param storageUnitId dokmenin tanki
	 * @param placements hazir urunun raflari @param lotCode firmadan gelen ambalajin lot numarasi
	 */
	record Received(BigDecimal quantity, Long storageUnitId, List<MaterialAttribute> attributes,
		List<ShelfOperations.Placement> placements, String lotCode) {
	}

	record AttributeField(long id, String label, String unit, String dataType, boolean isRequired) {
	}

	/**
	 * @param attributes yalniz firmadan gelen dokmede; kendi fabrikamizdan gelenin ozellikleri satirda
	 * @param slots hazir urunun konabilecegi raflar @param needsLotCode firmadan gelen ambalaj
	 */
	record ReceivingLine(long lineId, String kind, List<ReceivingTank> tanks, List<AttributeField> attributes,
		List<ShelfOperations.FreeSlot> slots, boolean needsLotCode) {
	}

	/**
	 * Toplama seferinin duragi. @param batchStatus parti {@code on_road} degilse uretime acilmis; duragin partisi
	 * silindiyse bos @param collectedKg soforun tahmini @param weighedKg fabrikanin kantari
	 */
	record Stop(long id, Long supplierId, String supplierName, String supplierPhone, Long supplierFieldId,
		String fieldCode, String fieldLocation, Long batchId, String batchCode, String batchStatus,
		Long productionLineId, Long productionProductTypeId, String productTypeName, BigDecimal estimatedKg,
		String note, LocalDateTime collectedAt, BigDecimal collectedKg, LocalDateTime skippedAt, String skipReason,
		LocalDateTime weighedAt, BigDecimal weighedKg, String weighingSlipNo) {
	}

	/** @param releaseMode {@code each|all} @param weighingMode {@code per_stop|total} ({@link Pickups}) */
	record Pickup(String releaseMode, String weighingMode, List<Stop> stops) {
	}

	private record StopRecord(long shipmentId, long id, Long supplierId, String supplierName, String supplierPhone,
		Long supplierFieldId, String fieldCode, String fieldLocation, Long batchId, String batchCode,
		String batchStatus, Long productionLineId, Long productionProductTypeId, String productTypeName,
		BigDecimal estimatedKg, String note, LocalDateTime collectedAt, BigDecimal collectedKg,
		LocalDateTime skippedAt, String skipReason, LocalDateTime weighedAt, BigDecimal weighedKg,
		String weighingSlipNo) {

		Stop stop() {
			return new Stop(id, supplierId, supplierName, supplierPhone, supplierFieldId, fieldCode, fieldLocation,
				batchId, batchCode, batchStatus, productionLineId, productionProductTypeId, productTypeName,
				estimatedKg, note, collectedAt, collectedKg, skippedAt, skipReason, weighedAt, weighedKg,
				weighingSlipNo);
		}
	}

	private record LineRecord(long id, String kind, Long materialId, Long finishedProductId, Long slotId,
		Long packagingLotId, Long productionProductTypeId, Long packagingItemId, String description, String sourceLabel,
		BigDecimal quantity, String unit, BigDecimal weightKg, BigDecimal receivedQuantity, String targetLabel,
		String attributeValues, Long shippedMaterialId, String lotCode, Long productSupplierId, Long orderItemId) {
	}

	/**
	 * @param direction secili fabrikaya gore {@code outgoing} ya da {@code incoming}
	 * @param preparesHere secili fabrika duzenler, yola cikarir, iptal eder
	 * @param receivesHere secili fabrika teslimi isaretler
	 * @param linesWeightKg agirligi bilinen satirlarin toplami
	 * @param lines listede bos
	 * @param hasOrigin gonderen firmanin gelis yolu bagli ({@link ShipmentShares})
	 * @param arrivedAt soforun fabrikamiza varisini bildirdigi an ({@link Trips}); teslim alinana dek durum yolda
	 * @param hasPhoto teslim fotografi var
	 * @param carrierName nakliye ya da kargo firmasi @param trackingNumber kargonun takip numarasi ya da baglantisi
	 * @param pickup yalniz zeytin toplama seferinde; seferin cikis ucu ve yuk satiri yoktur
	 */
	record Shipment(long id, String number, String direction, End from, End to, Long vehicleId, String vehiclePlate,
		String vehicleTypeName, Driver driver, String status, LocalDateTime plannedAt, String note,
		BigDecimal lossPercentLimit, int lossPieceLimit, Weighing departure, LocalDateTime departedAt,
		String departedByName, Weighing arrival, LocalDateTime deliveredAt, String deliveredByName,
		String receiverName, boolean isDiscrepant, String discrepancyReason, LocalDateTime cancelledAt,
		boolean preparesHere, boolean receivesHere, int lineCount, BigDecimal linesWeightKg, List<Line> lines,
		LocalDateTime createdAt, Long orderId, boolean hasOrigin, LocalDateTime arrivedAt, boolean hasPhoto,
		Pickup pickup, String carrierName, String trackingNumber) {
	}

	private record ShipmentRecord(long id, String number, Long fromFactoryId, Long fromPartnerId, Long fromSiteId,
		String fromName, String fromSiteName, Long toFactoryId, Long toPartnerId, Long toSiteId, String toName,
		String toSiteName, Long vehicleId, String vehiclePlate, String vehicleTypeName, Long driverUserId,
		String driverName, String driverPhone, String status, LocalDateTime plannedAt, String note,
		BigDecimal lossPercentLimit, int lossPieceLimit, BigDecimal departureGrossKg, BigDecimal departureTareKg,
		LocalDateTime departedAt, String departedByName, BigDecimal arrivalGrossKg, BigDecimal arrivalTareKg,
		LocalDateTime deliveredAt, String deliveredByName, String receiverName, boolean isDiscrepant,
		String discrepancyReason, LocalDateTime cancelledAt, int lineCount, BigDecimal linesWeightKg,
		LocalDateTime createdAt, Long orderId, String originToken, LocalDateTime arrivedAt, boolean hasPhoto,
		boolean isPickup, String releaseMode, String weighingMode, String carrierName, String trackingNumber) {

		Shipment shipment(Long here, List<Line> lines, List<Stop> stops) {
			return new Shipment(id, number, Objects.equals(fromFactoryId, here) ? "outgoing" : "incoming",
				new End(fromFactoryId, fromPartnerId, fromSiteId, fromName, fromSiteName),
				new End(toFactoryId, toPartnerId, toSiteId, toName, toSiteName), vehicleId, vehiclePlate,
				vehicleTypeName, driverName == null ? null : new Driver(driverUserId, driverName, driverPhone), status,
				plannedAt, note, lossPercentLimit, lossPieceLimit, Weighing.of(departureGrossKg, departureTareKg),
				departedAt, departedByName, Weighing.of(arrivalGrossKg, arrivalTareKg), deliveredAt, deliveredByName,
				receiverName, isDiscrepant, discrepancyReason, cancelledAt,
				here != null && here.equals(preparingFactory()), here != null && here.equals(receivingFactory()),
				lineCount, linesWeightKg, lines, createdAt, orderId, originToken != null, arrivedAt,
				hasPhoto, isPickup ? new Pickup(releaseMode, weighingMode, stops) : null, carrierName, trackingNumber);
		}

		Long preparingFactory() {
			return fromFactoryId != null ? fromFactoryId : toFactoryId;
		}

		Long receivingFactory() {
			return toFactoryId != null ? toFactoryId : fromFactoryId;
		}
	}

	private record NewLine(ShipmentRequest.Line request, Long typeId, Long packagingItemId, String description, String sourceLabel, String unit,
		BigDecimal weightKg) {
	}

	private static final String SELECT = """
		select s.*, case when s.is_pickup then 'Zeytin toplama' else coalesce(ff.name, fp.name) end as from_name, fs.name as from_site_name,
			coalesce(tf.name, tp.name) as to_name, ts.name as to_site_name, vt.name as vehicle_type_name,
			du.name as departed_by_name, au.name as delivered_by_name,
			(select count(*) from shipment_lines l where l.shipment_id = s.id) as line_count,
			(select sum(l.weight_kg) from shipment_lines l where l.shipment_id = s.id) as lines_weight_kg,
			exists (select 1 from shipment_photos p where p.shipment_id = s.id) as has_photo
		from shipments s
		left join factories ff on ff.id = s.from_factory_id
		left join partners fp on fp.id = s.from_partner_id
		left join partner_sites fs on fs.id = s.from_site_id
		left join factories tf on tf.id = s.to_factory_id
		left join partners tp on tp.id = s.to_partner_id
		left join partner_sites ts on ts.id = s.to_site_id
		left join vehicles v on v.id = s.vehicle_id
		left join vehicle_types vt on vt.id = v.vehicle_type_id
		left join users du on du.id = s.departed_by
		left join users au on au.id = s.delivered_by
		""";

	private static final TypeReference<List<MaterialAttribute>> ATTRIBUTES = new TypeReference<>() {
	};

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

	private final JdbcClient jdbc;
	private final ShipmentSources sources;
	private final ShipmentLimits limits;
	private final StockOperations stock;
	private final MaterialDirectory materials;
	private final ProductDirectory products;
	private final ShelfOperations shelves;
	private final FinishedProductDirectory finishedProducts;
	private final PackagingShipments packaging;
	private final PackagingDirectory packagingItems;
	private final OrderShipments orders;
	private final PartnerAccounts partners;
	private final JsonMapper json;
	private final ZoneId zone;

	Shipments(JdbcClient jdbc, ShipmentSources sources, ShipmentLimits limits, StockOperations stock,
		MaterialDirectory materials, ProductDirectory products, ShelfOperations shelves,
		FinishedProductDirectory finishedProducts, PackagingShipments packaging, PackagingDirectory packagingItems,
		OrderShipments orders, PartnerAccounts partners, JsonMapper json,
		@Value("${olive.shipment.zone:Europe/Istanbul}") String zone) {
		this.jdbc = jdbc;
		this.sources = sources;
		this.limits = limits;
		this.stock = stock;
		this.materials = materials;
		this.products = products;
		this.shelves = shelves;
		this.finishedProducts = finishedProducts;
		this.packaging = packaging;
		this.packagingItems = packagingItems;
		this.orders = orders;
		this.partners = partners;
		this.json = json;
		this.zone = ZoneId.of(zone);
	}

	/**
	 * En yeni 200 sevkiyat.
	 *
	 * @param statuses bossa hepsi; {@code open}: hazirlanan ve yoldaki
	 * @param search numara, plaka, sofor ya da ucun adinda
	 */
	@Transactional(readOnly = true)
	List<Shipment> all(String direction, List<String> statuses, String search, Long orderId) {
		ValidationErrors errors = new ValidationErrors();
		if (direction != null && !DIRECTIONS.contains(direction)) {
			errors.add("direction", MessageKeys.IN);
		}
		if (statuses != null && !STATUSES.containsAll(statuses)) {
			errors.add("status", MessageKeys.IN);
		}
		errors.throwIfAny();
		Long here = TenantContext.factoryId().orElse(null);
		StringBuilder sql = new StringBuilder(SELECT).append(" where not s.is_pickup");
		Map<String, Object> params = new LinkedHashMap<>();
		if (direction != null) {
			sql.append(direction.equals("outgoing") ? " and s.from_factory_id = :here" : " and s.to_factory_id = :here");
			params.put("here", here);
		}
		if (orderId != null) {
			sql.append(" and s.order_id = :order");
			params.put("order", orderId);
		}
		if (statuses != null && !statuses.isEmpty()) {
			sql.append(" and s.status in (:statuses)");
			params.put("statuses", statuses.stream().flatMap(status -> status.equals("open")
				? Stream.of("preparing", "in_transit") : Stream.of(status)).toList());
		}
		if (search != null && !search.isBlank()) {
			sql.append(" and lower(concat_ws(' ', s.number, s.vehicle_plate, s.driver_name, ff.name, fp.name, tf.name,"
				+ " tp.name)) like :like");
			params.put("like", "%" + search.trim().toLowerCase(Locale.ROOT) + "%");
		}
		sql.append(" order by s.id desc limit 200");
		return jdbc.sql(sql.toString()).params(params).query(ShipmentRecord.class).list().stream()
			.map(row -> row.shipment(here, List.of(), List.of())).toList();
	}

	/** Secili fabrikanin toplama seferleri, en yeni 100; {@code status} {@link #all} gibi. */
	@Transactional(readOnly = true)
	List<Shipment> pickups(String status) {
		if (status != null && !STATUSES.contains(status)) {
			ValidationErrors errors = new ValidationErrors();
			errors.add("status", MessageKeys.IN);
			errors.throwIfAny();
		}
		long here = ShipmentLimits.factory();
		return withStops(here, jdbc.sql(SELECT + """
			 where s.is_pickup and s.to_factory_id = :here and (cast(:status as varchar) is null or s.status = :status
				or (:status = 'open' and s.status in ('preparing', 'in_transit')))
			order by s.id desc limit 100
			""").param("here", here).param("status", status).query(ShipmentRecord.class).list());
	}

	private List<Shipment> withStops(Long here, List<ShipmentRecord> rows) {
		Map<Long, List<Stop>> stops = stops(rows.stream().filter(ShipmentRecord::isPickup).map(ShipmentRecord::id)
			.toList());
		return rows.stream().map(row -> row.shipment(here, List.of(), stops.getOrDefault(row.id(), List.of())))
			.toList();
	}

	private Map<Long, List<Stop>> stops(List<Long> shipmentIds) {
		if (shipmentIds.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql("""
			select p.shipment_id, p.id, p.supplier_id, p.supplier_name, p.supplier_field_id, p.batch_id,
				coalesce(b.batch_code, p.batch_code) as batch_code, p.estimated_kg, p.note, p.collected_at,
				p.collected_kg, p.skipped_at, p.skip_reason, p.weighed_at, p.weighed_kg, p.weighing_slip_no,
				sp.phone as supplier_phone, f.code as field_code, f.location as field_location,
				b.status as batch_status, b.production_line_id, t.id as production_product_type_id,
				t.name as product_type_name
			from pickup_stops p
			left join suppliers sp on sp.id = p.supplier_id
			left join supplier_fields f on f.id = p.supplier_field_id
			left join production_batches b on b.id = p.batch_id
			left join lateral (
				select pt.id, pt.name from production_batch_input_production_product_types i
				join production_product_types pt on pt.id = i.production_product_type_id
				where i.production_batch_id = b.id order by i.sort_order, i.id limit 1) t on true
			where p.shipment_id in (:ids) order by p.shipment_id, p.position, p.id
			""").param("ids", shipmentIds).query(StopRecord.class).list().stream()
			.collect(Collectors.groupingBy(StopRecord::shipmentId, Collectors.mapping(StopRecord::stop,
				Collectors.toList())));
	}

	@Transactional(readOnly = true)
	Shipment get(long id) {
		ShipmentRecord row = find(id);
		return row.shipment(TenantContext.factoryId().orElse(null), lines(id), row.isPickup()
			? stops(List.of(id)).getOrDefault(id, List.of()) : List.of());
	}

	/** Soforu oldugu ya da, soforu yazilmamissa, su an bindigi aracla hazirlanan. */
	private static final String TRIP_OF = """
		 (s.driver_user_id = :user or (s.status = 'preparing' and s.driver_name is null and exists (
			select 1 from vehicle_boardings b
			where b.vehicle_id = s.vehicle_id and b.user_id = :user and b.left_at is null)))
		""";

	/** Soforun acik seferleri ve son bir haftada teslim edilenler; yoldakiler once. */
	@Transactional(readOnly = true)
	List<Shipment> trips(long userId) {
		return withStops(null, jdbc.sql(SELECT + " where " + TRIP_OF + """
			and (s.status in ('preparing', 'in_transit') or (s.status = 'delivered' and s.delivered_at > :since))
			order by case s.status when 'in_transit' then 0 when 'preparing' then 1 else 2 end,
				coalesce(s.planned_at, s.created_at), s.id
			""").param("user", userId).param("since", Timestamps.now().minusDays(7)).query(ShipmentRecord.class).list());
	}

	@Transactional(readOnly = true)
	boolean isTripOf(long userId, long id) {
		return jdbc.sql("select exists (select 1 from shipments s where s.id = :id and " + TRIP_OF + ")")
			.param("id", id).param("user", userId).query(Boolean.class).single();
	}

	/** Sofor fabrikamiza vardi: konum durur; stok, alan fabrika teslim alinca girer. */
	@Transactional
	Shipment arrive(long id) {
		ShipmentRecord shipment = lock(id);
		if (!shipment.status().equals("in_transit") || shipment.arrivedAt() != null) {
			throw new BusinessRuleException("Yalnız yoldaki sevkiyatın varışı bildirilebilir.");
		}
		if (shipment.toFactoryId() == null) {
			throw new BusinessRuleException("Firmaya giden yükte teslimi bildirin.");
		}
		jdbc.sql("update shipments set arrived_at = :now, updated_at = :now where id = :id")
			.param("now", Timestamps.now()).param("id", id).update();
		return get(id);
	}

	@Transactional
	Shipment create(ShipmentRequest sent, long userId) {
		long here = ShipmentLimits.factory();
		ShipmentRequest request = forOrder(sent);
		validateEnds(request, here);
		Map<String, Object> columns = columns(request, here);
		List<NewLine> lines = check(request, null);
		LocalDateTime now = Timestamps.now();
		long id = jdbc.sql("""
			insert into shipments (number, order_id, from_factory_id, from_partner_id, from_site_id, to_factory_id, to_partner_id,
				to_site_id, vehicle_id, vehicle_plate, driver_user_id, driver_name, driver_phone, carrier_name,
				tracking_number, planned_at, note, loss_percent_limit, loss_piece_limit, created_by, created_at, updated_at)
			values (:number, :order, :fromFactory, :fromPartner, :fromSite, :toFactory, :toPartner, :toSite, :vehicle, :plate,
				:driverUser, :driverName, :driverPhone, :carrier, :tracking, :planned, :note, :lossPercent, :lossPieces, :user, :now, :now)
			returning id
			""").params(columns).param("number", nextNumber("SVK", now))
			.param("order", request.orderId()).param("user", userId).param("now", now)
			.query(Long.class).single();
		insertLines(id, lines);
		return get(id);
	}

	@Transactional
	Shipment update(long id, ShipmentRequest sent) {
		ShipmentRequest request = forOrder(sent);
		ShipmentRecord shipment = preparing(id, "düzenlenemez");
		if ((shipment.fromPartnerId() == null) != (request.fromPartnerId() == null)) {
			throw new BusinessRuleException("Sevkiyatın yönü değişmez; iptal edip yenisini açın.");
		}
		if (!Objects.equals(shipment.orderId(), request.orderId())) {
			throw new BusinessRuleException("Sevkiyatın siparişi değişmez; iptal edip yenisini açın.");
		}
		long here = ShipmentLimits.factory();
		validateEnds(request, here);
		Map<String, Object> columns = columns(request, here);
		List<NewLine> lines = check(request, id);
		jdbc.sql("""
			update shipments set from_factory_id = :fromFactory, from_partner_id = :fromPartner,
				from_site_id = :fromSite, to_factory_id = :toFactory, to_partner_id = :toPartner, to_site_id = :toSite,
				vehicle_id = :vehicle, vehicle_plate = :plate, driver_user_id = :driverUser, driver_name = :driverName,
				driver_phone = :driverPhone, carrier_name = :carrier, tracking_number = :tracking, planned_at = :planned, note = :note, loss_percent_limit = :lossPercent,
				loss_piece_limit = :lossPieces, updated_at = :now
			where id = :id
			""").params(columns).param("now", Timestamps.now()).param("id", id).update();
		jdbc.sql("delete from shipment_lines where shipment_id = :id").param("id", id).update();
		insertLines(id, lines);
		return get(id);
	}

	/** Siparisin sevkiyati: siparis hazir olmali, yuk musterinin firmasina gider (kaydi yoksa acilir). */
	private ShipmentRequest forOrder(ShipmentRequest request) {
		if (request.orderId() == null) {
			return request;
		}
		orders.lockReady(request.orderId());
		long partner = partners.ofCustomer(orders.order(request.orderId()).customerId());
		ValidationErrors errors = new ValidationErrors();
		if (request.fromPartnerId() != null || request.toFactoryId() != null
			|| (request.toPartnerId() != null && request.toPartnerId() != partner)) {
			errors.add("to_partner_id", "Siparişin sevkiyatı yalnız siparişin müşterisine gider.");
		}
		errors.throwIfAny();
		return request.toPartner(partner);
	}

	/** Yola cikar: satir, plaka ve sofor zorunlu (takip numarali kargoda plaka ve sofor aranmaz); tartim istege bagli. Sofor bos ise aractaki sofor yazilir. */
	@Transactional
	Shipment depart(long id, BigDecimal gross, BigDecimal tare, long userId) {
		ShipmentRecord shipment = preparing(id, "yola çıkarılamaz");
		validateWeighing(gross, tare);
		if (shipment.lineCount() == 0) {
			throw new BusinessRuleException("Yük satırı olmayan sevkiyat yola çıkamaz.");
		}
		Long driverUser = shipment.driverUserId();
		String driverName = shipment.driverName();
		if (driverName == null && shipment.vehicleId() != null) {
			Driver aboard = aboard(shipment.vehicleId());
			driverUser = aboard == null ? null : aboard.userId();
			driverName = aboard == null ? null : aboard.name();
		}
		boolean cargo = shipment.trackingNumber() != null;
		if (shipment.fromFactoryId() != null) {
			if (shipment.vehiclePlate() == null && !cargo) {
				throw new BusinessRuleException("Yola çıkmadan önce aracı seçin ya da plakasını yazın.");
			}
			if (driverName == null && !cargo) {
				throw new BusinessRuleException("Yola çıkmadan önce şoförü yazın ya da şoför kabin QR kodunu okutsun.");
			}
			recheckSources(lines(id));
		}
		jdbc.sql("""
			update shipments set status = 'in_transit', departure_gross_kg = :gross, departure_tare_kg = :tare,
				driver_user_id = :driverUser, driver_name = :driverName, departed_at = :now, departed_by = :user,
				updated_at = :now
			where id = :id
			""").param("gross", gross).param("tare", tare).param("driverUser", driverUser)
			.param("driverName", driverName).param("now", Timestamps.now()).param("user", userId).param("id", id)
			.update();
		if (shipment.fromFactoryId() != null) {
			shipStock(shipment, userId);
			if (shipment.orderId() != null) {
				Map<Long, BigDecimal> quantities = new HashMap<>();
				lines(id).stream().filter(line -> line.orderItemId() != null)
					.forEach(line -> quantities.merge(line.orderItemId(), line.quantity(), BigDecimal::add));
				orders.departed(shipment.orderId(), quantities, shipment.number(), userId);
			}
		}
		return get(id);
	}

	/** Satirlar stoktan duser; alan fabrikanin goremeyecegi bilgiler satira kopyalanir. */
	private void shipStock(ShipmentRecord shipment, long userId) {
		boolean toPartner = shipment.toFactoryId() == null;
		String note = shipment.number() + " → " + shipment.toName();
		for (Line line : lines(shipment.id())) {
			switch (line.kind()) {
				case ShipmentSources.BULK -> {
					StockOperations.Shipped shipped = withLine(line, () -> stock.ship(line.materialId(), line.quantity(),
						line.id(), !toPartner, note));
					jdbc.sql("""
						update shipment_lines set shipped_material_id = :material,
							attribute_values = cast(:attributes as jsonb)
						where id = :id
						""").param("material", shipped.materialId())
						.param("attributes", json.writeValueAsString(shipped.attributes())).param("id", line.id()).update();
				}
				case ShipmentSources.PRODUCT -> withLine(line, () -> {
					if (line.orderItemId() != null) {
						return null;
					}
					shelves.shipOut(line.slotId(), line.finishedProductId(), line.quantity().longValueExact(), line.id(),
						toPartner, userId, note);
					return null;
				});
				case ShipmentSources.PACKAGING -> {
					PackagingShipments.Lot lot = withLine(line, () -> packaging.shipOut(line.packagingLotId(),
						line.quantity().intValueExact(), line.id(), note, userId));
					jdbc.sql("""
						update shipment_lines set packaging_item_id = :item, lot_code = :code,
							product_supplier_id = :supplier
						where id = :id
						""").param("item", lot.itemId()).param("code", lot.lotCode()).param("supplier", lot.supplierId())
						.param("id", line.id()).update();
				}
				default -> {
				}
			}
		}
	}

	/** Tank kuralinin reddi hangi satir icin oldugunu soylesin. */
	private static <T> T withLine(Line line, Supplier<T> work) {
		try {
			return work.get();
		} catch (BusinessRuleException e) {
			throw new BusinessRuleException(line.description() + ": " + e.getMessage());
		}
	}

	/** Teslim formunun secenekleri; fabrikamizin stoguna girecek satir yoksa bos. */
	@Transactional(readOnly = true)
	List<ReceivingLine> receiving(long id) {
		ShipmentRecord shipment = find(id);
		if (!Objects.equals(shipment.toFactoryId(), TenantContext.factoryId().orElse(null))) {
			return List.of();
		}
		boolean fromPartner = shipment.fromPartnerId() != null;
		return lines(id).stream().filter(line -> !line.kind().equals(ShipmentSources.OTHER)).map(line -> {
			boolean bulk = line.kind().equals(ShipmentSources.BULK);
			return new ReceivingLine(line.id(), line.kind(),
				bulk ? stock.receivingTanks(line.productionProductTypeId()) : List.of(),
				bulk && fromPartner ? attributeFields(line.productionProductTypeId()) : List.of(),
				line.kind().equals(ShipmentSources.PRODUCT) ? shelves.freeSlots(line.finishedProductId()) : List.of(),
				line.kind().equals(ShipmentSources.PACKAGING) && fromPartner);
		}).toList();
	}

	private List<AttributeField> attributeFields(long typeId) {
		Long productId = products.productType(typeId).map(ProductDirectory.ProductType::productionProductId).orElse(null);
		return products.attributeMappings(products.attributeMappingIdsOfProduct(productId)).values().stream()
			.sorted(Comparator.comparing(ProductDirectory.AttributeMapping::sortOrder,
				Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(ProductDirectory.AttributeMapping::id))
			.map(m -> new AttributeField(m.id(), m.label(), m.unit(), m.dataType(), Boolean.TRUE.equals(m.isRequired())))
			.toList();
	}

	/** @param received satir id'si: gelen; butun satirlar gelmeli */
	@Transactional
	Shipment deliver(long id, BigDecimal gross, BigDecimal tare, Map<Long, Received> received, String receiverName,
		String reason, long userId) {
		ShipmentRecord shipment = lock(id);
		assertNotPickup(shipment);
		if (ShipmentLimits.factory() != shipment.receivingFactory()) {
			throw new BusinessRuleException("Bu sevkiyatı yalnız alan fabrika teslim alabilir.");
		}
		// Firmanin yola cikisini biz gormeyebiliriz: hazirlanan kayit dogrudan teslim alinir
		boolean ready = shipment.status().equals("in_transit")
			|| (shipment.status().equals("preparing") && shipment.fromPartnerId() != null);
		if (!ready) {
			throw new BusinessRuleException("Yalnız yoldaki sevkiyat teslim alınabilir.");
		}
		validateWeighing(gross, tare);
		List<Line> lines = lines(id);
		if (lines.isEmpty()) {
			throw new BusinessRuleException("Yük satırı olmayan sevkiyat teslim alınamaz.");
		}
		ValidationErrors errors = new ValidationErrors();
		if (received.size() != lines.size() || lines.stream().anyMatch(line -> received.get(line.id()) == null)) {
			errors.add("lines", "Her satır için gelen miktarı yazın.");
			errors.throwIfAny();
		}
		if (shipment.toFactoryId() != null) {
			validateTargets(errors, shipment, lines, received);
		}
		errors.throwIfAny();
		List<String> excess = excess(shipment, lines, received, Weighing.of(gross, tare));
		if (!excess.isEmpty() && reason == null) {
			errors.add("reason", "Fire sınırı aşıldı (" + String.join(", ", excess) + "); nedenini yazın.");
			errors.throwIfAny();
		}
		for (Line line : lines) {
			jdbc.sql("update shipment_lines set received_quantity = :quantity where id = :id")
				.param("quantity", received.get(line.id()).quantity()).param("id", line.id()).update();
		}
		if (shipment.toFactoryId() != null) {
			receiveStock(shipment, lines, received, userId);
		}
		jdbc.sql("""
			update shipments set status = 'delivered', arrival_gross_kg = :gross, arrival_tare_kg = :tare,
				delivered_at = :now, delivered_by = :user, receiver_name = :receiver, is_discrepant = :discrepant,
				discrepancy_reason = :reason, updated_at = :now
			where id = :id
			""").param("gross", gross).param("tare", tare).param("now", Timestamps.now()).param("user", userId)
			.param("receiver", receiverName).param("discrepant", !excess.isEmpty()).param("reason", reason)
			.param("id", id).update();
		if (shipment.orderId() != null && !jdbc.sql("""
			select exists (select 1 from shipments where order_id = :order and status in ('preparing', 'in_transit'))
			""").param("order", shipment.orderId()).query(Boolean.class).single()) {
			orders.allDelivered(shipment.orderId(), shipment.number(), userId);
		}
		return get(id);
	}

	/** Fabrikamizin stoguna girecek satirlarin yeri; hic gelmeyen satirda aranmaz. */
	private void validateTargets(ValidationErrors errors, ShipmentRecord shipment, List<Line> lines,
		Map<Long, Received> received) {
		for (int i = 0; i < lines.size(); i++) {
			Line line = lines.get(i);
			Received arrived = received.get(line.id());
			String path = "lines." + i + ".";
			boolean counted = line.kind().equals(ShipmentSources.PRODUCT) || line.kind().equals(ShipmentSources.PACKAGING);
			if (counted && !whole(arrived.quantity())) {
				errors.add(path + "received_quantity", MessageKeys.INTEGER);
				continue;
			}
			if (arrived.quantity().signum() == 0) {
				continue;
			}
			switch (line.kind()) {
				case ShipmentSources.BULK -> {
					if (arrived.storageUnitId() == null) {
						errors.add(path + "storage_unit_id", line.description() + " için tank seçin.");
					} else if (!materials.tankExists(arrived.storageUnitId())) {
						errors.add(path + "storage_unit_id", MessageKeys.EXISTS);
					}
				}
				case ShipmentSources.PRODUCT -> {
					long placed = arrived.placements().stream().mapToLong(ShelfOperations.Placement::quantity).sum();
					List<Long> slots = arrived.placements().stream().map(ShelfOperations.Placement::slotId).distinct().toList();
					if (arrived.quantity().compareTo(BigDecimal.valueOf(placed)) != 0) {
						errors.add(path + "placements", line.description() + ": gelen " + number(arrived.quantity())
							+ " adedin hepsine raf seçin (seçilen " + placed + ").");
					} else if (!finishedProducts.existingSlots(slots).containsAll(slots)) {
						errors.add(path + "placements", MessageKeys.EXISTS);
					}
				}
				case ShipmentSources.PACKAGING -> {
					if (shipment.fromPartnerId() != null && arrived.lotCode() == null) {
						errors.add(path + "lot_code", line.description() + " için lot numarasını yazın.");
					}
				}
				default -> {
				}
			}
		}
	}

	/** Gelen miktar stoga girer; hazir urunde yolda eksilen sirket stogundan da duser. */
	private void receiveStock(ShipmentRecord shipment, List<Line> lines, Map<Long, Received> received, long userId) {
		boolean fromPartner = shipment.fromPartnerId() != null;
		String note = shipment.number() + " ← " + shipment.fromName();
		Map<Long, LineRecord> records = new HashMap<>();
		records(shipment.id()).forEach(row -> records.put(row.id(), row));
		for (Line line : lines) {
			Received arrived = received.get(line.id());
			LineRecord row = records.get(line.id());
			boolean nothing = arrived.quantity().signum() == 0;
			switch (line.kind()) {
				case ShipmentSources.BULK -> {
					if (nothing) {
						continue;
					}
					long material = withLine(line, () -> stock.receiveShipment(arrived.storageUnitId(),
						line.productionProductTypeId(), row.shippedMaterialId(), arrived.quantity(), line.unit(),
						fromPartner ? arrived.attributes() : line.attributes(), line.id(), note));
					target(line, "received_material_id", material, "Tank " + materials.tank(arrived.storageUnitId())
						.map(MaterialDirectory.Tank::code).orElse(""));
				}
				case ShipmentSources.PRODUCT -> {
					withLine(line, () -> {
						shelves.receiveShipment(line.finishedProductId(), fromPartner ? 0 : line.quantity().longValueExact(),
							nothing ? List.of() : arrived.placements(), line.id(), userId, note);
						return null;
					});
					if (!nothing) {
						target(line, null, null, shelfLabel(line.id()));
					}
				}
				case ShipmentSources.PACKAGING -> {
					if (nothing) {
						continue;
					}
					PackagingShipments.Lot lot = new PackagingShipments.Lot(row.packagingItemId(),
						fromPartner ? arrived.lotCode() : row.lotCode(), row.productSupplierId());
					long lotId = withLine(line, () -> packaging.receive(lot, arrived.quantity().intValueExact(), line.id(),
						note, userId));
					target(line, "received_packaging_lot_id", lotId, "Lot " + lot.lotCode());
				}
				default -> {
				}
			}
		}
	}

	/** Girdigi raflar, "Depo · Raf" olarak; cok rafliysa ilkleri. */
	private String shelfLabel(long lineId) {
		List<String> names = jdbc.sql("""
			select d.name || coalesce(' · ' || s.name, '') from finished_product_stock_movements m
			join finished_product_storage_slots s on s.id = m.finished_product_storage_slot_id
			join finished_product_storages d on d.id = s.finished_product_storage_id
			where m.shipment_line_id = :line and m.movement_type = 'shipment_in' order by m.id
			""").param("line", lineId).query(String.class).list().stream().distinct().toList();
		String shown = String.join(", ", names.subList(0, Math.min(2, names.size())));
		String label = names.size() > 2 ? shown + " ve " + (names.size() - 2) + " raf daha" : shown;
		return label.length() > 255 ? label.substring(0, 255) : label;
	}

	/** @param column giren kaydin kolonu; hazir urunde yok (raf hareketleri satira bagli) */
	private void target(Line line, String column, Long id, String label) {
		jdbc.sql("update shipment_lines set target_label = :target where id = :line").param("target", label)
			.param("line", line.id()).update();
		if (column != null) {
			jdbc.sql("update shipment_lines set " + column + " = :id where id = :line").param("id", id)
				.param("line", line.id()).update();
		}
	}

	@Transactional
	Shipment cancel(long id, long userId) {
		preparing(id, "iptal edilemez");
		jdbc.sql("""
			update shipments set status = 'cancelled', cancelled_at = :now, cancelled_by = :user, updated_at = :now
			where id = :id
			""").param("now", Timestamps.now()).param("user", userId).param("id", id).update();
		return get(id);
	}

	private ShipmentRecord find(long id) {
		return jdbc.sql(SELECT + " where s.id = :id").param("id", id).query(ShipmentRecord.class).optional()
			.orElseThrow(() -> new ModelNotFoundException("Shipment", id));
	}

	private ShipmentRecord lock(long id) {
		jdbc.sql("select id from shipments where id = :id for update").param("id", id).query(Long.class).optional()
			.orElseThrow(() -> new ModelNotFoundException("Shipment", id));
		return find(id);
	}

	private ShipmentRecord preparing(long id, String refusal) {
		ShipmentRecord shipment = lock(id);
		assertNotPickup(shipment);
		if (ShipmentLimits.factory() != shipment.preparingFactory()) {
			throw new BusinessRuleException("Bu sevkiyatı yalnız hazırlayan fabrika değiştirebilir.");
		}
		if (!shipment.status().equals("preparing")) {
			throw new BusinessRuleException("Sevkiyat artık hazırlanmıyor; " + refusal + ".");
		}
		return shipment;
	}

	private static void assertNotPickup(ShipmentRecord shipment) {
		if (shipment.isPickup()) {
			throw new BusinessRuleException("Bu bir zeytin toplama seferi; kendi ekranından yürütülür.");
		}
	}

	private List<LineRecord> records(long shipmentId) {
		return jdbc.sql("""
			select id, kind, material_id, finished_product_id, slot_id, packaging_lot_id, production_product_type_id,
				packaging_item_id, lot_code, product_supplier_id, order_item_id, description, source_label, quantity, unit, weight_kg, received_quantity, target_label,
				attribute_values::text as attribute_values, shipped_material_id
			from shipment_lines where shipment_id = :id order by position, id
			""").param("id", shipmentId).query(LineRecord.class).list();
	}

	private List<Line> lines(long shipmentId) {
		return records(shipmentId).stream().map(row -> new Line(row.id(), row.kind(), row.materialId(),
			row.finishedProductId(), row.slotId(), row.packagingLotId(), row.productionProductTypeId(),
			row.packagingItemId(),
			row.description(), row.sourceLabel(), row.quantity(), row.unit(), row.weightKg(), row.receivedQuantity(),
			row.targetLabel(), row.attributeValues() == null ? List.of()
				: json.readValue(row.attributeValues(), ATTRIBUTES), row.orderItemId())).toList();
	}

	private void validateEnds(ShipmentRequest request, long here) {
		ValidationErrors errors = new ValidationErrors();
		if (request.fromPartnerId() != null) {
			partner(errors, "from_partner_id", request.fromPartnerId(), "from_site_id", request.fromSiteId());
		} else if (request.toFactoryId() != null) {
			if (request.toFactoryId() == here) {
				errors.add("to_factory_id", "Sevkiyat aynı fabrikaya gönderilemez.");
			} else if (!jdbc.sql("select exists (select 1 from factories where id = :id and is_active)")
				.param("id", request.toFactoryId()).query(Boolean.class).single()) {
				errors.add("to_factory_id", MessageKeys.EXISTS);
			}
			if (request.toPartnerId() != null) {
				errors.add("to_partner_id", "Varış ya fabrika ya firma olur.");
			}
		} else if (request.toPartnerId() != null) {
			partner(errors, "to_partner_id", request.toPartnerId(), "to_site_id", request.toSiteId());
		} else {
			errors.add("to_factory_id", MessageKeys.REQUIRED);
		}
		if (request.vehicleId() != null && !jdbc.sql(
			"select exists (select 1 from vehicles where id = :id and is_active)").param("id", request.vehicleId())
			.query(Boolean.class).single()) {
			errors.add("vehicle_id", MessageKeys.EXISTS);
		}
		if (request.trackingNumber() != null && request.carrierName() == null) {
			errors.add("carrier_name", "Takip numarası için kargo firmasını da yazın.");
		}
		if (request.driverUserId() != null && userName(request.driverUserId()) == null) {
			errors.add("driver_user_id", MessageKeys.EXISTS);
		}
		errors.throwIfAny();
	}

	private void partner(ValidationErrors errors, String field, long partnerId, String siteField, Long siteId) {
		if (!jdbc.sql("select exists (select 1 from partners where id = :id and is_active)").param("id", partnerId)
			.query(Boolean.class).single()) {
			errors.add(field, MessageKeys.EXISTS);
		} else if (siteId != null && !jdbc.sql(
			"select exists (select 1 from partner_sites where id = :id and partner_id = :partner)").param("id", siteId)
			.param("partner", partnerId).query(Boolean.class).single()) {
			errors.add(siteField, MessageKeys.EXISTS);
		}
	}

	/** Dogrulanmis istegin kolonlari; arac seciliyse plakasi, sofor yazilmadiysa aractaki sofor. */
	private Map<String, Object> columns(ShipmentRequest request, long here) {
		boolean inbound = request.fromPartnerId() != null;
		boolean toPartner = !inbound && request.toFactoryId() == null;
		ShipmentLimits.Limits defaults = limits.get();
		Long driverUser = request.driverUserId();
		String driverName = driverUser != null ? userName(driverUser) : request.driverName();
		if (driverName == null && request.vehicleId() != null) {
			Driver aboard = aboard(request.vehicleId());
			driverUser = aboard == null ? null : aboard.userId();
			driverName = aboard == null ? null : aboard.name();
		}
		Map<String, Object> params = new HashMap<>();
		params.put("fromFactory", inbound ? null : here);
		params.put("fromPartner", request.fromPartnerId());
		params.put("fromSite", inbound ? request.fromSiteId() : null);
		params.put("toFactory", inbound ? Long.valueOf(here) : request.toFactoryId());
		params.put("toPartner", toPartner ? request.toPartnerId() : null);
		params.put("toSite", toPartner ? request.toSiteId() : null);
		params.put("vehicle", request.vehicleId());
		params.put("plate", request.vehicleId() == null ? request.vehiclePlate()
			: jdbc.sql("select plate from vehicles where id = :id").param("id", request.vehicleId())
				.query(String.class).single());
		params.put("driverUser", driverUser);
		params.put("driverName", driverName);
		params.put("driverPhone", request.driverPhone());
		params.put("carrier", request.carrierName());
		params.put("tracking", request.trackingNumber());
		params.put("planned", request.plannedAt());
		params.put("note", request.note());
		params.put("lossPercent", request.lossPercentLimit() == null ? defaults.lossPercent()
			: request.lossPercentLimit());
		params.put("lossPieces", request.lossPieceLimit() == null ? defaults.lossPieces() : request.lossPieceLimit());
		return params;
	}

	Driver aboard(long vehicleId) {
		return jdbc.sql("""
			select b.user_id, u.name, null::varchar as phone from vehicle_boardings b join users u on u.id = b.user_id
			where b.vehicle_id = :vehicle and b.left_at is null
			""").param("vehicle", vehicleId).query(Driver.class).optional().orElse(null);
	}

	String userName(long userId) {
		return jdbc.sql("select name from users where id = :id").param("id", userId).query(String.class).optional()
			.orElse(null);
	}

	/** Kaynakli satirda ad, birim ve agirlik stoktan gelir; ayni kaynagin satirlari toplami eldekini gecemez. */
	private List<NewLine> check(ShipmentRequest request, Long shipmentId) {
		List<ShipmentRequest.Line> requested = request.lines();
		boolean fromStock = request.fromPartnerId() == null;
		ValidationErrors errors = new ValidationErrors();
		Map<Long, OrderShipments.Item> orderItems = new HashMap<>();
		Map<Long, BigDecimal> left = new HashMap<>();
		if (request.orderId() != null) {
			orders.order(request.orderId()).items().forEach(item -> orderItems.put(item.id(), item));
			left.putAll(remaining(request.orderId(), shipmentId));
		}
		Map<String, List<ShipmentSources.Source>> loaded = new HashMap<>();
		Map<ShipmentSources.Source, BigDecimal> used = new HashMap<>();
		List<NewLine> lines = new ArrayList<>();
		for (int i = 0; i < requested.size(); i++) {
			ShipmentRequest.Line line = requested.get(i);
			String path = "lines." + i + ".";
			if (!ShipmentSources.KINDS.contains(line.kind())) {
				errors.add(path + "kind", MessageKeys.IN);
				continue;
			}
			OrderShipments.Item item = line.orderItemId() == null ? null : orderItems.get(line.orderItemId());
			if (line.orderItemId() != null && (item == null || !item.kind().equals(line.kind()))) {
				errors.add(path + "order_item_id", MessageKeys.EXISTS);
				continue;
			}
			if (request.orderId() != null && item == null && !line.kind().equals(ShipmentSources.OTHER)) {
				errors.add(path + "order_item_id", "Siparişin sevkiyatında yalnız sipariş kalemleri gider.");
				continue;
			}
			if (item != null && left.merge(item.id(), line.quantity(), BigDecimal::subtract).signum() < 0) {
				errors.add(path + "quantity", item.name() + ": siparişte gönderilecek "
					+ number(left.get(item.id()).add(line.quantity())) + " " + item.unit() + " kaldı.");
				continue;
			}
			if (item != null && picked(line.kind(), item.id())) {
				if (!whole(line.quantity())) {
					errors.add(path + "quantity", MessageKeys.INTEGER);
					continue;
				}
				lines.add(new NewLine(new ShipmentRequest.Line(line.kind(), null, item.targetId(), null, null, null, null,
					item.id(), null, line.quantity(), null), null, null, item.name(), ORDER_PICKS, item.unit(), null));
				continue;
			}
			if (!fromStock && line.kind().equals(ShipmentSources.BULK)) {
				ProductDirectory.ProductType type = line.productionProductTypeId() == null ? null
					: products.productType(line.productionProductTypeId()).orElse(null);
				if (type == null) {
					errors.add(path + "production_product_type_id",
						line.productionProductTypeId() == null ? MessageKeys.REQUIRED : MessageKeys.EXISTS);
					continue;
				}
				BigDecimal kgPerUnit = type.unit().equals("KG") ? BigDecimal.ONE : type.effectiveDensity();
				lines.add(new NewLine(withoutSource(line), type.id(), null,
					line.description() == null ? type.name() : line.description(), null, type.unit(),
					kgPerUnit == null ? null : line.quantity().multiply(kgPerUnit)));
				continue;
			}
			if (!fromStock && !line.kind().equals(ShipmentSources.OTHER)) {
				NewLine counted = countedFromPartner(line, path, errors);
				if (counted != null) {
					lines.add(counted);
				}
				continue;
			}
			if (line.kind().equals(ShipmentSources.OTHER)) {
				if (line.description() == null) {
					errors.add(path + "description", MessageKeys.REQUIRED);
				}
				if (line.unit() == null) {
					errors.add(path + "unit", MessageKeys.REQUIRED);
				}
				lines.add(new NewLine(withoutSource(line), null, null, line.description(), null, line.unit(),
					"KG".equalsIgnoreCase(line.unit()) ? line.quantity() : null));
				continue;
			}
			ShipmentSources.Source source = loaded.computeIfAbsent(line.kind(), sources::of).stream()
				.filter(candidate -> candidate.matches(line)).findFirst().orElse(null);
			if (source == null) {
				errors.add(path + sourceField(line.kind()), MessageKeys.EXISTS);
				continue;
			}
			if (item != null && !sameTarget(item, source)) {
				errors.add(path + sourceField(line.kind()), source.description() + " siparişteki " + item.name()
					+ " değil; doğru kaynağı seçin.");
				continue;
			}
			if (source.unit().equals("ADET") && !whole(line.quantity())) {
				errors.add(path + "quantity", MessageKeys.INTEGER);
				continue;
			}
			if (used.merge(source, line.quantity(), BigDecimal::add).compareTo(source.available()) > 0) {
				errors.add(path + "quantity", tooMuch(source));
			}
			lines.add(new NewLine(line, source.productionProductTypeId(), null, source.description(), source.sourceLabel(),
				source.unit(),
				source.kgPerUnit() == null ? null : line.quantity().multiply(source.kgPerUnit())));
		}
		errors.throwIfAny();
		return lines;
	}

	/** Firmadan gelen hazir urun ya da ambalaj: ne oldugu tanimlardan secilir, adet tam sayi. */
	private NewLine countedFromPartner(ShipmentRequest.Line line, String path, ValidationErrors errors) {
		boolean product = line.kind().equals(ShipmentSources.PRODUCT);
		Long id = product ? line.finishedProductId() : line.packagingItemId();
		String field = path + (product ? "finished_product_id" : "packaging_item_id");
		if (id == null) {
			errors.add(field, MessageKeys.REQUIRED);
			return null;
		}
		String name = product
			? finishedProducts.productName(id).orElse(null)
			: packagingItems.items(List.of(id)).values().stream().map(PackagingDirectory.Item::name).findFirst().orElse(null);
		if (name == null) {
			errors.add(field, MessageKeys.EXISTS);
			return null;
		}
		if (!whole(line.quantity())) {
			errors.add(path + "quantity", MessageKeys.INTEGER);
			return null;
		}
		ShipmentRequest.Line stored = new ShipmentRequest.Line(line.kind(), null, product ? id : null, null, null, null,
			null, null, null, line.quantity(), null);
		return new NewLine(stored, null, product ? null : id, name, null, "ADET", null);
	}

	private static boolean whole(BigDecimal quantity) {
		return quantity.stripTrailingZeros().scale() <= 0;
	}

	private static ShipmentRequest.Line withoutSource(ShipmentRequest.Line line) {
		return new ShipmentRequest.Line(line.kind(), null, null, null, null, null, null, null, line.description(),
			line.quantity(), line.unit());
	}

	/** Kayittan sonra stok azalmis olabilir: yola cikarken yeniden bakilir. */
	private void recheckSources(List<Line> lines) {
		Map<String, List<ShipmentSources.Source>> loaded = new HashMap<>();
		Map<ShipmentSources.Source, BigDecimal> used = new HashMap<>();
		for (Line line : lines) {
			if (line.kind().equals(ShipmentSources.OTHER) || picked(line.kind(), line.orderItemId())) {
				continue;
			}
			ShipmentRequest.Line key = new ShipmentRequest.Line(line.kind(), line.materialId(),
				line.finishedProductId(), line.slotId(), line.packagingLotId(), null, null, null, null, line.quantity(), null);
			ShipmentSources.Source source = loaded.computeIfAbsent(line.kind(), sources::of).stream()
				.filter(candidate -> candidate.matches(key)).findFirst()
				.orElseThrow(() -> new BusinessRuleException(line.description() + " (" + line.sourceLabel()
					+ ") artık stokta yok; satırı düzeltin."));
			if (used.merge(source, line.quantity(), BigDecimal::add).compareTo(source.available()) > 0) {
				throw new BusinessRuleException(line.description() + ": " + tooMuch(source));
			}
		}
	}

	private static String tooMuch(ShipmentSources.Source source) {
		return source.sourceLabel() + " içinde " + number(source.available()) + " " + source.unit() + " var.";
	}

	private static String sourceField(String kind) {
		return switch (kind) {
			case ShipmentSources.BULK -> "material_id";
			case ShipmentSources.PRODUCT -> "slot_id";
			default -> "packaging_lot_id";
		};
	}

	/** Siparisin siseleri hazirlanirken raftan alindi; sevkiyat rafa dokunmaz. */
	private static boolean picked(String kind, Long orderItemId) {
		return orderItemId != null && kind.equals(ShipmentSources.PRODUCT);
	}

	private static boolean sameTarget(OrderShipments.Item item, ShipmentSources.Source source) {
		Long target = item.kind().equals(ShipmentSources.BULK) ? source.productionProductTypeId()
			: source.packagingItemId();
		return Objects.equals(target, item.targetId());
	}

	/** Siparis kaleminde gonderilmemis ve baska hazirlanan sevkiyata yazilmamis miktar. */
	private Map<Long, BigDecimal> remaining(long orderId, Long exceptShipmentId) {
		Map<Long, BigDecimal> left = new LinkedHashMap<>();
		orders.order(orderId).items().forEach(item -> left.put(item.id(), item.quantity().subtract(item.shipped())));
		jdbc.sql("""
			select l.order_item_id, sum(l.quantity) as quantity
			from shipment_lines l join shipments s on s.id = l.shipment_id
			where s.order_id = :order and s.status = 'preparing' and l.order_item_id is not null
				and s.id is distinct from cast(:except as bigint)
			group by l.order_item_id
			""").param("order", orderId).param("except", exceptShipmentId).query((rs, n) ->
			left.merge(rs.getLong(1), rs.getBigDecimal(2), BigDecimal::subtract)).list();
		return left;
	}

	/** Siparisten sevkiyat formu: musterinin firmasi (kaydi yoksa id bos) ve kalemlerin kalani. */
	record OrderLine(long orderItemId, String kind, long targetId, String name, String unit, BigDecimal quantity,
		BigDecimal remaining) {
	}

	record OrderPlan(long orderId, String status, String customerName, Long partnerId, List<OrderLine> lines) {
	}

	/** @param shipmentId duzenlenen sevkiyat; kendi satirlari kalandan dusulmez */
	@Transactional(readOnly = true)
	OrderPlan plan(long orderId, Long shipmentId) {
		OrderShipments.Order order = orders.order(orderId);
		Map<Long, BigDecimal> left = remaining(orderId, shipmentId);
		return new OrderPlan(orderId, order.status(), order.customerName(), partners.find(order.customerId()).orElse(null),
			order.items().stream().map(item -> new OrderLine(item.id(), item.kind(), item.targetId(), item.name(),
				item.unit(), item.quantity(), left.get(item.id()))).toList());
	}

	private void insertLines(long shipmentId, List<NewLine> lines) {
		int position = 0;
		for (NewLine line : lines) {
			jdbc.sql("""
				insert into shipment_lines (shipment_id, position, kind, order_item_id, material_id, finished_product_id, slot_id,
					packaging_lot_id, production_product_type_id, packaging_item_id, description, source_label, quantity,
					unit, weight_kg)
				values (:shipment, :position, :kind, :orderItem, :material, :product, :slot, :lot, :type, :item, :description, :label,
					:quantity, :unit, :weight)
				""").param("shipment", shipmentId).param("position", ++position).param("kind", line.request().kind())
				.param("orderItem", line.request().orderItemId())
				.param("material", line.request().materialId()).param("product", line.request().finishedProductId())
				.param("slot", line.request().slotId()).param("lot", line.request().packagingLotId())
				.param("type", line.typeId()).param("item", line.packagingItemId()).param("description", line.description()).param("label", line.sourceLabel())
				.param("quantity", line.request().quantity()).param("unit", line.unit())
				.param("weight", line.weightKg()).update();
		}
	}

	/** Siniri asan farklar: kg ve litrede yuzde, digerlerinde adet; iki tartim varsa net fark da yuzdeyle. */
	private static List<String> excess(ShipmentRecord shipment, List<Line> lines, Map<Long, Received> received,
		Weighing arrival) {
		List<String> excess = new ArrayList<>();
		for (Line line : lines) {
			BigDecimal difference = line.quantity().subtract(received.get(line.id()).quantity()).abs();
			boolean weighed = line.unit().equalsIgnoreCase("KG") || line.unit().equalsIgnoreCase("LITRE");
			boolean over = weighed ? overPercent(difference, line.quantity(), shipment.lossPercentLimit())
				: difference.compareTo(BigDecimal.valueOf(shipment.lossPieceLimit())) > 0;
			if (over) {
				excess.add(line.description() + " " + number(difference) + " " + line.unit());
			}
		}
		Weighing departure = Weighing.of(shipment.departureGrossKg(), shipment.departureTareKg());
		if (departure != null && arrival != null) {
			BigDecimal difference = departure.netKg().subtract(arrival.netKg()).abs();
			if (overPercent(difference, departure.netKg(), shipment.lossPercentLimit())) {
				excess.add("tartım " + number(difference) + " KG");
			}
		}
		return excess;
	}

	private static boolean overPercent(BigDecimal difference, BigDecimal whole, BigDecimal limit) {
		return difference.multiply(BigDecimal.valueOf(100)).compareTo(whole.multiply(limit)) > 0;
	}

	private static String number(BigDecimal value) {
		return value.stripTrailingZeros().toPlainString().replace('.', ',');
	}

	private static void validateWeighing(BigDecimal gross, BigDecimal tare) {
		ValidationErrors errors = new ValidationErrors();
		if (gross == null && tare != null) {
			errors.add("gross_kg", MessageKeys.REQUIRED);
		} else if (gross != null && tare == null) {
			errors.add("tare_kg", MessageKeys.REQUIRED);
		} else if (gross != null && (tare.signum() < 0 || gross.compareTo(tare) <= 0)) {
			errors.add("gross_kg", "Brüt, daradan büyük olmalı.");
		} else if (gross != null && gross.compareTo(BigDecimal.valueOf(9_999_999)) > 0) {
			errors.add("gross_kg", MessageKeys.MAX, "value", 9_999_999);
		}
		errors.throwIfAny();
	}

	/** Sira sirketin butun fabrikalarinda tek; gun fabrikanin saatiyle. */
	/** @param prefix sevkiyatta {@code SVK}, toplama seferinde {@code TPL}; sira ortak */
	String nextNumber(String prefix, LocalDateTime now) {
		LocalDate day = now.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDate();
		int sequence = jdbc.sql("""
			insert into shipment_counters (day, last_number) values (:day, 1)
			on conflict (day) do update set last_number = shipment_counters.last_number + 1
			returning last_number
			""").param("day", day).query(Integer.class).single();
		return prefix + "-" + DAY.format(day) + "-" + String.format("%03d", sequence);
	}

}
