package com.olivamore.api.vehicle;

import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.persistence.DeletionGuard;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Araclar ve turleri (docs/FACTORY_NETWORK.md 3). Kabin QR'i {@code OLVVEH1.<token>}: token rastgele ve saklanir,
 * yenilenince eskisi gecersiz olur; pasif aracin kodu okutulamaz.
 */
@Service
class Vehicles {

	static final String QR_PREFIX = "OLVVEH1.";
	static final List<String> OWNER_TYPES = List.of("factory", "company", "partner", "rented");

	record Type(long id, String name, int position) {
	}

	record Driver(long userId, String name, LocalDateTime since) {
	}

	record Vehicle(long id, String plate, long vehicleTypeId, String typeName, String name, BigDecimal capacityKg,
		BigDecimal capacityLiters, String ownerType, Long factoryId, String factoryName, Long partnerId,
		String partnerName, String rentedFrom, LocalDate rentalEndsOn, LocalDate inspectionUntil,
		LocalDate insuranceUntil, String note, boolean isActive, Driver driver, LocalDateTime createdAt,
		LocalDateTime updatedAt) {
	}

	record Qr(long vehicleId, String plate, String code) {
	}

	private record VehicleRow(long id, String plate, long vehicleTypeId, String typeName, String name,
		BigDecimal capacityKg, BigDecimal capacityLiters, String ownerType, Long factoryId, String factoryName,
		Long partnerId, String partnerName, String rentedFrom, LocalDate rentalEndsOn, LocalDate inspectionUntil,
		LocalDate insuranceUntil, String note, boolean isActive, Long driverId, String driverName,
		LocalDateTime driverSince, LocalDateTime createdAt, LocalDateTime updatedAt) {

		Vehicle vehicle() {
			return new Vehicle(id, plate, vehicleTypeId, typeName, name, capacityKg, capacityLiters, ownerType,
				factoryId, factoryName, partnerId, partnerName, rentedFrom, rentalEndsOn, inspectionUntil,
				insuranceUntil, note, isActive, driverId == null ? null : new Driver(driverId, driverName, driverSince),
				createdAt, updatedAt);
		}
	}

	private static final String SELECT = """
		select v.id, v.plate, v.vehicle_type_id, t.name as type_name, v.name, v.capacity_kg, v.capacity_liters,
			v.owner_type, v.factory_id, f.name as factory_name, v.partner_id, p.name as partner_name, v.rented_from,
			v.rental_ends_on, v.inspection_until, v.insurance_until, v.note, v.is_active, b.user_id as driver_id,
			u.name as driver_name, b.boarded_at as driver_since, v.created_at, v.updated_at
		from vehicles v
		join vehicle_types t on t.id = v.vehicle_type_id
		left join factories f on f.id = v.factory_id
		left join partners p on p.id = v.partner_id
		left join vehicle_boardings b on b.vehicle_id = v.id and b.left_at is null
		left join users u on u.id = b.user_id
		""";

	private final JdbcClient jdbc;
	private final VehicleBoardings boardings;
	private final SecureRandom random = new SecureRandom();

	Vehicles(JdbcClient jdbc, VehicleBoardings boardings) {
		this.jdbc = jdbc;
		this.boardings = boardings;
	}

	@Transactional(readOnly = true)
	List<Type> types() {
		return jdbc.sql("select id, name, position from vehicle_types order by position, id").query(Type.class).list();
	}

	@Transactional
	Type createType(String rawName) {
		String name = Texts.trim(rawName);
		ValidationErrors errors = new ValidationErrors();
		if (name == null || name.isEmpty()) {
			errors.add("name", MessageKeys.REQUIRED);
		} else if (name.length() > 100) {
			errors.add("name", MessageKeys.SIZE_MAX, "max", 100);
		} else if (jdbc.sql("select exists (select 1 from vehicle_types where lower(name) = lower(:name))")
			.param("name", name).query(Boolean.class).single()) {
			errors.add("name", MessageKeys.UNIQUE);
		}
		errors.throwIfAny();
		LocalDateTime now = Timestamps.now();
		return jdbc.sql("""
			insert into vehicle_types (name, position, created_at, updated_at)
			values (:name, (select coalesce(max(position), 0) + 1 from vehicle_types), :now, :now)
			returning id, name, position
			""").param("name", name).param("now", now).query(Type.class).single();
	}

	/**
	 * @param search plaka, ad ya da tur adinda; bos ise filtre yok
	 */
	@Transactional(readOnly = true)
	List<Vehicle> all(Boolean isActive, Long factoryId, String search) {
		StringBuilder sql = new StringBuilder(SELECT).append(" where true");
		Map<String, Object> params = new LinkedHashMap<>();
		if (isActive != null) {
			sql.append(" and v.is_active = :active");
			params.put("active", isActive);
		}
		if (factoryId != null) {
			sql.append(" and v.factory_id = :factory");
			params.put("factory", factoryId);
		}
		if (search != null && !search.isBlank()) {
			sql.append(" and (lower(v.plate) like :like or lower(coalesce(v.name, '')) like :like"
				+ " or lower(t.name) like :like)");
			params.put("like", "%" + search.trim().toLowerCase(Locale.ROOT) + "%");
		}
		sql.append(" order by v.plate, v.id");
		return jdbc.sql(sql.toString()).params(params).query(VehicleRow.class).list().stream()
			.map(VehicleRow::vehicle).toList();
	}

	@Transactional(readOnly = true)
	Vehicle get(long id) {
		return jdbc.sql(SELECT + " where v.id = :id").param("id", id).query(VehicleRow.class).optional()
			.map(VehicleRow::vehicle).orElseThrow(() -> new ModelNotFoundException("Vehicle", id));
	}

	@Transactional
	Vehicle create(VehicleRequest request) {
		validate(request, null);
		LocalDateTime now = Timestamps.now();
		long id = jdbc.sql("""
			insert into vehicles (plate, vehicle_type_id, name, capacity_kg, capacity_liters, owner_type, factory_id,
				partner_id, rented_from, rental_ends_on, inspection_until, insurance_until, note, qr_token, is_active,
				created_at, updated_at)
			values (:plate, :type, :name, :kg, :liters, :owner, :factory, :partner, :rentedFrom, :rentalEnds,
				:inspection, :insurance, :note, :token, :active, :now, :now)
			returning id
			""").params(columns(request)).param("token", token())
			.param("active", request.isActive() == null || request.isActive()).param("now", now)
			.query(Long.class).single();
		return get(id);
	}

	/** Pasiflesen aractaki sofor iner. */
	@Transactional
	Vehicle update(long id, VehicleRequest request) {
		get(id);
		validate(request, id);
		boolean active = request.isActive() == null
			? jdbc.sql("select is_active from vehicles where id = :id").param("id", id).query(Boolean.class).single()
			: request.isActive();
		jdbc.sql("""
			update vehicles set plate = :plate, vehicle_type_id = :type, name = :name, capacity_kg = :kg,
				capacity_liters = :liters, owner_type = :owner, factory_id = :factory, partner_id = :partner,
				rented_from = :rentedFrom, rental_ends_on = :rentalEnds, inspection_until = :inspection,
				insurance_until = :insurance, note = :note, is_active = :active, updated_at = :now
			where id = :id
			""").params(columns(request)).param("active", active).param("now", Timestamps.now()).param("id", id)
			.update();
		if (!active) {
			boardings.endForVehicle(id, "deactivated", null);
		}
		return get(id);
	}

	@Transactional
	void delete(long id) {
		Vehicle vehicle = get(id);
		DeletionGuard.of("'" + vehicle.plate() + "' aracı")
			.usedBy("biniş kaydı", jdbc.sql("select count(*) from vehicle_boardings where vehicle_id = :id")
				.param("id", id).query(Long.class).single())
			.check("Pasife alabilirsiniz.");
		jdbc.sql("delete from vehicles where id = :id").param("id", id).update();
	}

	@Transactional(readOnly = true)
	Qr qr(long id) {
		return jdbc.sql("select id, plate, qr_token from vehicles where id = :id").param("id", id)
			.query((rs, n) -> new Qr(rs.getLong("id"), rs.getString("plate"), QR_PREFIX + rs.getString("qr_token")))
			.optional().orElseThrow(() -> new ModelNotFoundException("Vehicle", id));
	}

	/** Yeni kod; eski etiket gecersiz olur. */
	@Transactional
	Qr renewQr(long id) {
		get(id);
		jdbc.sql("update vehicles set qr_token = :token, updated_at = :now where id = :id").param("token", token())
			.param("now", Timestamps.now()).param("id", id).update();
		return qr(id);
	}

	private void validate(VehicleRequest request, Long id) {
		ValidationErrors errors = new ValidationErrors();
		if (jdbc.sql("select exists (select 1 from vehicles where plate = :plate and id <> coalesce(:id, 0))")
			.param("plate", request.plate()).param("id", id).query(Boolean.class).single()) {
			errors.add("plate", MessageKeys.UNIQUE);
		}
		if (!exists("vehicle_types", request.vehicleTypeId())) {
			errors.add("vehicle_type_id", MessageKeys.EXISTS);
		}
		String owner = request.ownerType();
		if (!OWNER_TYPES.contains(owner)) {
			errors.add("owner_type", MessageKeys.IN);
		} else if (owner.equals("factory")) {
			if (request.factoryId() == null) {
				errors.add("factory_id", MessageKeys.REQUIRED);
			} else if (!exists("factories", request.factoryId())) {
				errors.add("factory_id", MessageKeys.EXISTS);
			}
		} else if (owner.equals("partner") || owner.equals("rented")) {
			if (owner.equals("partner") && request.partnerId() == null) {
				errors.add("partner_id", MessageKeys.REQUIRED);
			} else if (request.partnerId() != null && !jdbc.sql(
				"select exists (select 1 from partners where id = :id and (is_carrier or :rented))")
				.param("id", request.partnerId()).param("rented", owner.equals("rented")).query(Boolean.class).single()) {
				// firma araci yalniz nakliyeci firmanin olur; kiralikta her firma olabilir
				errors.add("partner_id", MessageKeys.EXISTS);
			}
		}
		errors.throwIfAny();
	}

	private Map<String, Object> columns(VehicleRequest request) {
		String owner = request.ownerType();
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("plate", request.plate());
		params.put("type", request.vehicleTypeId());
		params.put("name", request.name());
		params.put("kg", request.capacityKg());
		params.put("liters", request.capacityLiters());
		params.put("owner", owner);
		params.put("factory", owner.equals("factory") ? request.factoryId() : null);
		params.put("partner", owner.equals("partner") || owner.equals("rented") ? request.partnerId() : null);
		params.put("rentedFrom", owner.equals("rented") ? request.rentedFrom() : null);
		params.put("rentalEnds", owner.equals("rented") ? request.rentalEndsOn() : null);
		params.put("inspection", request.inspectionUntil());
		params.put("insurance", request.insuranceUntil());
		params.put("note", request.note());
		return params;
	}

	private boolean exists(String table, Long id) {
		return id != null && jdbc.sql("select exists (select 1 from " + table + " where id = :id)").param("id", id)
			.query(Boolean.class).single();
	}

	private String token() {
		byte[] bytes = new byte[18];
		random.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
