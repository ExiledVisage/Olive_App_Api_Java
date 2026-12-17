package com.olivamore.api.vehicle;

import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.time.Timestamps;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Soforun araca binisi (docs/FACTORY_NETWORK.md 3): kabin QR'i okutulunca acilir. Arac ayni anda tek soforde, sofor
 * ayni anda tek aracta: baska sofor alinca onceki iner ({@code taken_over}), sofor baska araca binince onceki
 * binisi kapanir ({@code switched}); yonetici onayi gerekmez, hepsi gecmiste kalir.
 */
@Service
class VehicleBoardings {

	/** Soforun su anki araci. */
	record Current(long boardingId, long vehicleId, String plate, String vehicleName, String typeName,
		LocalDateTime boardedAt) {
	}

	record Boarding(long id, long userId, String userName, LocalDateTime boardedAt, LocalDateTime leftAt,
		String endReason, Long endedBy, String endedByName) {
	}

	private final JdbcClient jdbc;

	VehicleBoardings(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	Optional<Current> current(long userId) {
		return jdbc.sql("""
			select b.id as boarding_id, v.id as vehicle_id, v.plate, v.name as vehicle_name, t.name as type_name,
				b.boarded_at
			from vehicle_boardings b
			join vehicles v on v.id = b.vehicle_id
			join vehicle_types t on t.id = v.vehicle_type_id
			where b.user_id = :user and b.left_at is null
			""").param("user", userId).query(Current.class).optional();
	}

	/** Okutulan kodun aracina biner; zaten o araçtaysa degisiklik yok. */
	@Transactional
	Current board(long userId, String code) {
		String trimmed = code == null ? "" : code.trim();
		if (!trimmed.startsWith(Vehicles.QR_PREFIX)) {
			throw new BusinessRuleException("Bu bir araç kodu değil.");
		}
		record Target(long id, boolean isActive) {
		}
		Target vehicle = jdbc.sql("select id, is_active from vehicles where qr_token = :token for update")
			.param("token", trimmed.substring(Vehicles.QR_PREFIX.length())).query(Target.class).optional()
			.orElseThrow(() -> new BusinessRuleException(
				"Araç kodu geçersiz; etiket yenilenmiş olabilir, yöneticinize sorun."));
		if (!vehicle.isActive()) {
			throw new BusinessRuleException("Bu araç pasif; binilemez.");
		}
		Optional<Current> mine = current(userId);
		if (mine.isPresent() && mine.get().vehicleId() == vehicle.id()) {
			return mine.get();
		}
		LocalDateTime now = Timestamps.now();
		mine.ifPresent(open -> close(open.boardingId(), "switched", userId, now));
		jdbc.sql("""
			update vehicle_boardings set left_at = :now, end_reason = 'taken_over', ended_by = :user
			where vehicle_id = :vehicle and left_at is null
			""").param("now", now).param("user", userId).param("vehicle", vehicle.id()).update();
		jdbc.sql("insert into vehicle_boardings (vehicle_id, user_id, boarded_at) values (:vehicle, :user, :now)")
			.param("vehicle", vehicle.id()).param("user", userId).param("now", now).update();
		return current(userId).orElseThrow();
	}

	/** Sofor aractan iner; araci yoksa hata. */
	@Transactional
	void leave(long userId) {
		Current open = current(userId).orElseThrow(() -> new BusinessRuleException("Şu an bir araçta değilsiniz."));
		close(open.boardingId(), "left", userId, Timestamps.now());
	}

	/** Yonetici araci bosaltir; aracta kimse yoksa hata. */
	@Transactional
	void release(long vehicleId, long byUserId) {
		ensureVehicle(vehicleId);
		if (endForVehicle(vehicleId, "released", byUserId) == 0) {
			throw new BusinessRuleException("Bu araçta şu an kimse yok.");
		}
	}

	@Transactional
	int endForVehicle(long vehicleId, String reason, Long byUserId) {
		return jdbc.sql("""
			update vehicle_boardings set left_at = :now, end_reason = :reason, ended_by = :by
			where vehicle_id = :vehicle and left_at is null
			""").param("now", Timestamps.now()).param("reason", reason).param("by", byUserId)
			.param("vehicle", vehicleId).update();
	}

	@Transactional(readOnly = true)
	List<Boarding> history(long vehicleId) {
		ensureVehicle(vehicleId);
		return jdbc.sql("""
			select b.id, b.user_id, u.name as user_name, b.boarded_at, b.left_at, b.end_reason, b.ended_by,
				e.name as ended_by_name
			from vehicle_boardings b
			join users u on u.id = b.user_id
			left join users e on e.id = b.ended_by
			where b.vehicle_id = :vehicle
			order by b.boarded_at desc, b.id desc
			limit 200
			""").param("vehicle", vehicleId).query(Boarding.class).list();
	}

	private void close(long boardingId, String reason, long byUserId, LocalDateTime now) {
		jdbc.sql("update vehicle_boardings set left_at = :now, end_reason = :reason, ended_by = :by where id = :id")
			.param("now", now).param("reason", reason).param("by", byUserId).param("id", boardingId).update();
	}

	private void ensureVehicle(long vehicleId) {
		if (!jdbc.sql("select exists (select 1 from vehicles where id = :id)").param("id", vehicleId)
			.query(Boolean.class).single()) {
			throw new ModelNotFoundException("Vehicle", vehicleId);
		}
	}

}
