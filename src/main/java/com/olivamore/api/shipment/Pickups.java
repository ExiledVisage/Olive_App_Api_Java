package com.olivamore.api.shipment;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.production.ExpectedDeliveries;
import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Zeytin toplama seferi (docs/FACTORY_NETWORK.md 7): fabrika araci tarlaya gonderir. Sefer, sevkiyat kaydinin bir
 * turudur (sofor ekrani, konum ve rota ortak); her durak kendi partisini {@code on_road} durumuyla acar, boylece
 * tedarikci ve tarla izi ayri kalir. Varista kantar tartimi partiyi uretime acar: {@code each} tartildikca,
 * {@code all} "toplama tamamlandi" denince. Alinmayan duragin partisi silinir. Sefer, tartilacak durak kalmayinca
 * ({@code all}: tamamlaninca) biter; ilk tartima kadar iptal edilebilir.
 */
@Service
class Pickups {

	static final String EACH = "each";
	static final String ALL = "all";
	static final String PER_STOP = "per_stop";
	static final String TOTAL = "total";

	private static final BigDecimal TOLERANCE = new BigDecimal("0.01");

	record Settings(String releaseMode, String weighingMode) {
	}

	record StopWeight(long stopId, BigDecimal quantityKg, String weighingSlipNo) {
	}

	private static final Settings DEFAULTS = new Settings(EACH, PER_STOP);

	private final JdbcClient jdbc;
	private final Shipments shipments;
	private final ExpectedDeliveries deliveries;

	Pickups(JdbcClient jdbc, Shipments shipments, ExpectedDeliveries deliveries) {
		this.jdbc = jdbc;
		this.shipments = shipments;
		this.deliveries = deliveries;
	}

	@Transactional(readOnly = true)
	Settings settings() {
		return jdbc.sql("select release_mode, weighing_mode from pickup_settings where factory_id = :factory")
			.param("factory", ShipmentLimits.factory()).query(Settings.class).optional().orElse(DEFAULTS);
	}

	@Transactional
	Settings update(Settings settings) {
		ValidationErrors errors = new ValidationErrors();
		modes(errors, settings.releaseMode(), settings.weighingMode());
		errors.throwIfAny();
		jdbc.sql("""
			insert into pickup_settings (factory_id, release_mode, weighing_mode, updated_at)
			values (:factory, :release, :weighing, :now)
			on conflict (factory_id) do update set release_mode = excluded.release_mode,
				weighing_mode = excluded.weighing_mode, updated_at = excluded.updated_at
			""").param("factory", ShipmentLimits.factory()).param("release", settings.releaseMode())
			.param("weighing", settings.weighingMode()).param("now", Timestamps.now()).update();
		return settings();
	}

	@Transactional(readOnly = true)
	Shipments.Shipment get(long id) {
		return pickup(id);
	}

	@Transactional
	Shipments.Shipment create(PickupRequest request, CurrentUser user) {
		Map<String, Object> columns = columns(request);
		LocalDateTime now = Timestamps.now();
		String number = shipments.nextNumber("TPL", now);
		long id = jdbc.sql("""
			insert into shipments (number, is_pickup, release_mode, weighing_mode, to_factory_id, vehicle_id,
				vehicle_plate, driver_user_id, driver_name, driver_phone, planned_at, note, loss_percent_limit,
				loss_piece_limit, created_by, created_at, updated_at)
			values (:number, true, :release, :weighing, :factory, :vehicle, :plate, :driverUser, :driverName,
				:driverPhone, :planned, :note, 0, 0, :user, :now, :now)
			returning id
			""").params(columns).param("number", number).param("factory", ShipmentLimits.factory())
			.param("user", user.id()).param("now", now).query(Long.class).single();
		writeStops(id, number, request.stops(), (String) columns.get("plate"), user);
		return pickup(id);
	}

	/**
	 * Yola cikmadan: arac, sofor, plan ve duraklar. {@code id}'li durak kalir (sirasi, tahmini ve notu degisir),
	 * id'siz durak eklenir, listede olmayanin partisi silinir. Kalan duragin tedarikcisi, tarlasi ve urunu degismez.
	 */
	@Transactional
	Shipments.Shipment update(long id, PickupRequest request, CurrentUser user) {
		Shipments.Shipment pickup = lock(id);
		if (!pickup.status().equals("preparing")) {
			throw new BusinessRuleException("Sefer yola çıktı ya da kapandı; artık düzenlenemez.");
		}
		Map<String, Object> columns = columns(request);
		Map<Long, Shipments.Stop> existing = new HashMap<>();
		pickup.pickup().stops().forEach(stop -> existing.put(stop.id(), stop));
		Set<Long> kept = new HashSet<>();
		ValidationErrors errors = new ValidationErrors();
		for (int i = 0; i < request.stops().size(); i++) {
			Long stopId = request.stops().get(i).id();
			if (stopId != null && (!existing.containsKey(stopId) || !kept.add(stopId))) {
				errors.add("stops." + i + ".id", MessageKeys.EXISTS);
			}
		}
		errors.throwIfAny();
		jdbc.sql("""
			update shipments set release_mode = :release, weighing_mode = :weighing, vehicle_id = :vehicle,
				vehicle_plate = :plate, driver_user_id = :driverUser, driver_name = :driverName,
				driver_phone = :driverPhone, planned_at = :planned, note = :note, updated_at = :now
			where id = :id
			""").params(columns).param("now", Timestamps.now()).param("id", id).update();
		writeStops(id, pickup.number(), request.stops(), (String) columns.get("plate"), user);
		for (Shipments.Stop stop : existing.values()) {
			if (!kept.contains(stop.id())) {
				discardBatch(stop);
				jdbc.sql("delete from pickup_stops where id = :id").param("id", stop.id()).update();
			}
		}
		return pickup(id);
	}

	/** Plaka ve sofor zorunlu; sofor yazilmadiysa aractaki sofor. */
	@Transactional
	Shipments.Shipment depart(long id, long userId) {
		Shipments.Shipment pickup = lock(id);
		if (!pickup.status().equals("preparing")) {
			throw new BusinessRuleException("Sefer zaten yola çıktı ya da kapandı.");
		}
		if (pickup.vehiclePlate() == null) {
			throw new BusinessRuleException("Yola çıkmadan önce aracı seçin ya da plakasını yazın.");
		}
		Shipments.Driver driver = pickup.driver() == null && pickup.vehicleId() != null
			? shipments.aboard(pickup.vehicleId()) : pickup.driver();
		if (driver == null) {
			throw new BusinessRuleException("Yola çıkmadan önce şoförü yazın ya da şoför kabin QR kodunu okutsun.");
		}
		jdbc.sql("""
			update shipments set status = 'in_transit', driver_user_id = :driverUser, driver_name = :driverName,
				departed_at = :now, departed_by = :user, updated_at = :now
			where id = :id
			""").param("driverUser", driver.userId()).param("driverName", driver.name())
			.param("now", Timestamps.now()).param("user", userId).param("id", id).update();
		return pickup(id);
	}

	/** Sofor duraktaki zeytini yukledi; tahmin, toplam tartim bolunurken kullanilir. Yeniden yazilabilir. */
	@Transactional
	Shipments.Shipment collect(long id, long stopId, BigDecimal estimatedKg) {
		Shipments.Shipment pickup = lock(id);
		if (!pickup.status().equals("in_transit") || pickup.arrivedAt() != null) {
			throw new BusinessRuleException("Zeytin yalnız sefer yoldayken alınır.");
		}
		jdbc.sql("update pickup_stops set collected_at = :now, collected_kg = :kg where id = :id")
			.param("now", Timestamps.now()).param("kg", estimatedKg).param("id", openStop(pickup, stopId).id())
			.update();
		return pickup(id);
	}

	/** Durak alinmadi: partisi silinir, nedeni kalir. Baska durak kalmadiysa sefer biter ya da iptal olur. */
	@Transactional
	Shipments.Shipment skip(long id, long stopId, String reason, long userId) {
		ValidationErrors errors = new ValidationErrors();
		if (reason == null) {
			errors.add("reason", "Neden alınmadığını yazın.");
		}
		errors.throwIfAny();
		Shipments.Shipment pickup = lock(id);
		if (!pickup.status().equals("in_transit")) {
			throw new BusinessRuleException("Durak yalnız sefer yoldayken geçilir; öncesinde seferi düzenleyin.");
		}
		Shipments.Stop stop = openStop(pickup, stopId);
		if (stop.weighedAt() != null) {
			throw new BusinessRuleException("Tartılmış durak geçilemez.");
		}
		discardBatch(stop);
		jdbc.sql("""
			update pickup_stops set skipped_at = :now, skip_reason = :reason, collected_at = null, collected_kg = null
			where id = :id
			""").param("now", Timestamps.now()).param("reason", reason).param("id", stopId).update();
		return settle(id, userId);
	}

	/**
	 * Fabrikanin kantari. {@code per_stop}: yazilan duraklar. {@code total}: aracin net toplami butun duraklara
	 * bolunur; {@code weights} verilirse o kilolar (toplami tutmali), verilmezse soforun ya da planin tahmini oraninda.
	 * Uretime acilmamis duragin kilosu yeniden yazilabilir. Ilk tartim varisi da isaretler.
	 */
	@Transactional
	Shipments.Shipment weigh(long id, BigDecimal totalKg, String slipNo, List<StopWeight> weights, CurrentUser user) {
		Shipments.Shipment pickup = lock(id);
		if (!pickup.status().equals("in_transit")) {
			throw new BusinessRuleException("Yalnız yoldaki seferin zeytini tartılır.");
		}
		List<Shipments.Stop> open = pickup.pickup().stops().stream().filter(Pickups::isOpen).toList();
		Map<Long, Shipments.Stop> byId = new HashMap<>();
		open.forEach(stop -> byId.put(stop.id(), stop));
		ValidationErrors errors = new ValidationErrors();
		Set<Long> seen = new HashSet<>();
		for (int i = 0; i < weights.size(); i++) {
			long stopId = weights.get(i).stopId();
			if (!byId.containsKey(stopId) || !seen.add(stopId)) {
				errors.add("stops." + i + ".id", MessageKeys.EXISTS);
			}
		}
		errors.throwIfAny();
		List<StopWeight> written = pickup.pickup().weighingMode().equals(TOTAL)
			? split(totalKg, slipNo, weights, open) : weights;
		if (written.isEmpty()) {
			throw new BusinessRuleException("En az bir durağın kilosunu yazın.");
		}
		LocalDateTime now = Timestamps.now();
		jdbc.sql("update shipments set arrived_at = coalesce(arrived_at, :now), updated_at = :now where id = :id")
			.param("now", now).param("id", id).update();
		boolean release = pickup.pickup().releaseMode().equals(EACH);
		for (StopWeight weight : written) {
			jdbc.sql("""
				update pickup_stops set weighed_at = :now, weighed_kg = :kg, weighing_slip_no = :slip where id = :id
				""").param("now", now).param("kg", weight.quantityKg()).param("slip", weight.weighingSlipNo())
				.param("id", weight.stopId()).update();
			if (release) {
				deliveries.receive(byId.get(weight.stopId()).batchId(), weight.quantityKg(), weight.weighingSlipNo(),
					pickup.vehiclePlate(), user);
			}
		}
		return settle(id, user.id());
	}

	/** {@code all}: butun duraklar tartildi ya da gecildi; partiler birlikte uretime acilir. */
	@Transactional
	Shipments.Shipment complete(long id, CurrentUser user) {
		Shipments.Shipment pickup = lock(id);
		if (!pickup.status().equals("in_transit") || !pickup.pickup().releaseMode().equals(ALL)) {
			throw new BusinessRuleException("Bu sefer ayrıca tamamlanmaz.");
		}
		List<Shipments.Stop> open = pickup.pickup().stops().stream().filter(Pickups::isOpen).toList();
		List<String> missing = open.stream().filter(stop -> stop.weighedAt() == null).map(Shipments.Stop::batchCode)
			.toList();
		if (!missing.isEmpty()) {
			throw new BusinessRuleException("Tartılmamış durak var: " + String.join(", ", missing)
				+ ". Tartın ya da alınmadı diye geçin.");
		}
		open.forEach(stop -> deliveries.receive(stop.batchId(), stop.weighedKg(), stop.weighingSlipNo(),
			pickup.vehiclePlate(), user));
		finish(id, "delivered", user.id());
		return pickup(id);
	}

	/** Ilk tartima kadar; duraklarin partileri silinir. */
	@Transactional
	Shipments.Shipment cancel(long id, long userId) {
		Shipments.Shipment pickup = lock(id);
		if (!List.of("preparing", "in_transit").contains(pickup.status())
			|| pickup.pickup().stops().stream().anyMatch(stop -> stop.weighedAt() != null)) {
			throw new BusinessRuleException("Zeytini tartılmış ya da kapanmış sefer iptal edilemez.");
		}
		pickup.pickup().stops().stream().filter(Pickups::isOpen).forEach(this::discardBatch);
		finish(id, "cancelled", userId);
		return pickup(id);
	}

	// ---- yardimcilar ------------------------------------------------------

	/** Duragi gecen ya da tartan islemden sonra: is kalmadiysa sefer biter. */
	private Shipments.Shipment settle(long id, long userId) {
		Shipments.Pickup pickup = pickup(id).pickup();
		if (pickup.stops().stream().allMatch(stop -> stop.skippedAt() != null)) {
			finish(id, "cancelled", userId);
		}
		else if (pickup.releaseMode().equals(EACH)
			&& pickup.stops().stream().allMatch(stop -> stop.skippedAt() != null || stop.weighedAt() != null)) {
			finish(id, "delivered", userId);
		}
		return pickup(id);
	}

	/** @param status {@code delivered|cancelled}; kolon adlari da bununla baslar */
	private void finish(long id, String status, long userId) {
		jdbc.sql("update shipments set status = :status, " + status + "_at = :now, " + status + "_by = :user,"
			+ " updated_at = :now where id = :id").param("status", status).param("now", Timestamps.now())
			.param("user", userId).param("id", id).update();
	}

	/** Uretime acilmamis durak: gecilmedi ve partisi hala yolda. */
	private static boolean isOpen(Shipments.Stop stop) {
		return stop.skippedAt() == null && "on_road".equals(stop.batchStatus());
	}

	private static Shipments.Stop openStop(Shipments.Shipment pickup, long stopId) {
		Shipments.Stop stop = pickup.pickup().stops().stream().filter(s -> s.id() == stopId).findFirst()
			.orElseThrow(() -> new ModelNotFoundException("PickupStop", stopId));
		if (!isOpen(stop)) {
			throw new BusinessRuleException("'" + stop.batchCode() + "' durağı kapandı.");
		}
		return stop;
	}

	private void discardBatch(Shipments.Stop stop) {
		if (stop.batchId() != null) {
			deliveries.discard(stop.batchId());
		}
	}

	private static List<StopWeight> split(BigDecimal totalKg, String slipNo, List<StopWeight> weights,
		List<Shipments.Stop> open) {
		ValidationErrors errors = new ValidationErrors();
		if (totalKg == null) {
			errors.add("total_kg", MessageKeys.REQUIRED);
		}
		errors.throwIfAny();
		if (!weights.isEmpty()) {
			BigDecimal sum = weights.stream().map(StopWeight::quantityKg).reduce(BigDecimal.ZERO, BigDecimal::add);
			if (weights.size() != open.size() || sum.subtract(totalKg).abs().compareTo(TOLERANCE) > 0) {
				throw new BusinessRuleException("Bütün durakların kilosunu yazın; toplamları aracın tartımına eşit olmalı.");
			}
			return weights.stream().map(w -> new StopWeight(w.stopId(), w.quantityKg(),
				w.weighingSlipNo() == null ? slipNo : w.weighingSlipNo())).toList();
		}
		if (open.size() == 1) {
			return List.of(new StopWeight(open.getFirst().id(), totalKg, slipNo));
		}
		List<BigDecimal> shares = open.stream()
			.map(stop -> stop.collectedKg() != null ? stop.collectedKg() : stop.estimatedKg()).toList();
		if (shares.stream().anyMatch(Objects::isNull)) {
			throw new BusinessRuleException("Tahmini kilosu olmayan durak var; toplamı duraklara elle bölün.");
		}
		BigDecimal whole = shares.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
		BigDecimal left = totalKg;
		List<StopWeight> out = new ArrayList<>();
		for (int i = 0; i < open.size(); i++) {
			BigDecimal kg = i == open.size() - 1 ? left
				: totalKg.multiply(shares.get(i)).divide(whole, 2, RoundingMode.HALF_UP);
			if (kg.signum() <= 0) {
				throw new BusinessRuleException("Toplam duraklara bölünemedi; kiloları elle yazın.");
			}
			left = left.subtract(kg);
			out.add(new StopWeight(open.get(i).id(), kg, slipNo));
		}
		return out;
	}

	private Shipments.Shipment pickup(long id) {
		Shipments.Shipment pickup = shipments.get(id);
		if (pickup.pickup() == null) {
			throw new ModelNotFoundException("Pickup", id);
		}
		return pickup;
	}

	/** Satir kilitlenir: iki kisi ayni duragi birlikte tartamasin. */
	private Shipments.Shipment lock(long id) {
		jdbc.sql("select id from shipments where id = :id for update").param("id", id).query(Long.class).optional()
			.orElseThrow(() -> new ModelNotFoundException("Pickup", id));
		Shipments.Shipment pickup = pickup(id);
		if (pickup.to().factoryId() != ShipmentLimits.factory()) {
			throw new BusinessRuleException("Bu seferi yalnız açan fabrika yürütür.");
		}
		return pickup;
	}

	private static void modes(ValidationErrors errors, String release, String weighing) {
		if (!EACH.equals(release) && !ALL.equals(release)) {
			errors.add("release_mode", MessageKeys.IN);
		}
		if (!PER_STOP.equals(weighing) && !TOTAL.equals(weighing)) {
			errors.add("weighing_mode", MessageKeys.IN);
		}
	}

	private Map<String, Object> columns(PickupRequest request) {
		Settings defaults = settings();
		String release = request.releaseMode() == null ? defaults.releaseMode() : request.releaseMode();
		String weighing = request.weighingMode() == null ? defaults.weighingMode() : request.weighingMode();
		ValidationErrors errors = new ValidationErrors();
		modes(errors, release, weighing);
		String plate = request.vehiclePlate();
		if (request.vehicleId() != null) {
			plate = jdbc.sql("select plate from vehicles where id = :id and is_active").param("id", request.vehicleId())
				.query(String.class).optional().orElse(null);
			if (plate == null) {
				errors.add("vehicle_id", MessageKeys.EXISTS);
			}
		}
		String driverName = request.driverUserId() == null ? request.driverName()
			: shipments.userName(request.driverUserId());
		if (request.driverUserId() != null && driverName == null) {
			errors.add("driver_user_id", MessageKeys.EXISTS);
		}
		errors.throwIfAny();
		Map<String, Object> columns = new HashMap<>();
		columns.put("release", release);
		columns.put("weighing", weighing);
		columns.put("vehicle", request.vehicleId());
		columns.put("plate", plate);
		columns.put("driverUser", request.driverUserId());
		columns.put("driverName", driverName);
		columns.put("driverPhone", request.driverPhone());
		columns.put("planned", request.plannedAt());
		columns.put("note", request.note());
		return columns;
	}

	/** Id'li duragin sirasi, tahmini ve notu yazilir; id'siz duragin partisi acilir. */
	private void writeStops(long id, String number, List<PickupRequest.Stop> stops, String plate, CurrentUser user) {
		int next = jdbc.sql("""
			select coalesce(max(cast(substring(batch_code from '-([0-9]+)$') as integer)), 0) from pickup_stops
			where shipment_id = :id and batch_code like :codes
			""").param("id", id).param("codes", number + "-%").query(Integer.class).single();
		for (int i = 0; i < stops.size(); i++) {
			PickupRequest.Stop stop = stops.get(i);
			if (stop.id() != null) {
				jdbc.sql("""
					update pickup_stops set position = :position, estimated_kg = :kg, note = :note where id = :id
					""").param("position", i).param("kg", stop.estimatedKg()).param("note", stop.note())
					.param("id", stop.id()).update();
				continue;
			}
			String code = stop.batchCode() != null ? stop.batchCode() : number + "-" + ++next;
			long batchId = deliveries.expect(new ExpectedDeliveries.Expected(code,
				List.of(stop.productionProductTypeId()), stop.productionLineId(), stop.supplierId(),
				stop.supplierFieldId(), stop.note()), plate, "stops." + i + ".", user);
			jdbc.sql("""
				insert into pickup_stops (shipment_id, position, supplier_id, supplier_name, supplier_field_id, batch_id,
					batch_code, estimated_kg, note)
				select :shipment, :position, s.id, s.name, :field, :batch, :code, :kg, :note
				from suppliers s where s.id = :supplier
				""").param("shipment", id).param("position", i).param("field", stop.supplierFieldId())
				.param("batch", batchId).param("code", code).param("kg", stop.estimatedKg())
				.param("note", stop.note()).param("supplier", stop.supplierId()).update();
		}
	}

}
