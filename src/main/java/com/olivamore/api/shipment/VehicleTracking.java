package com.olivamore.api.shipment;

import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.tenant.CompanyWideReads;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Yoldaki araclarin konumu (docs/FACTORY_NETWORK.md 6). Nokta, alindigi anda soforun yolda olan sevkiyatlarina
 * yazilir: cevrimdisi birikip gec gelen de yerini bulur, sefer disindaki hic saklanmaz. Sefer varista
 * ({@code arrived_at}) ya da teslimde biter. Saklama suresi dolunca ham noktalar silinir, rotanin ozeti kalir.
 */
@Service
class VehicleTracking {

	/** Aydinlatma metninin surumu; metin degisirse artar ve soforlere yeniden sorulur. */
	static final int NOTICE_VERSION = 1;

	/** Cevrimdisi telefonun gonderebilecegi en eski nokta. */
	private static final int LATE_DAYS = 7;

	/** Bundan kaba nokta (baz istasyonu) yazilmaz, metre. */
	private static final double WORST_ACCURACY = 200;

	private static final int DEFAULT_RETENTION_DAYS = 365;

	private static final TypeReference<List<RouteMath.Point>> POINTS = new TypeReference<>() {
	};

	/**
	 * Hatali nokta istegi bozmaz, atlanir: telefon biriken noktalari hata alirsa durmadan yeniden gonderir.
	 *
	 * @param speed m/s @param accuracy metre
	 */
	record Reading(Double lat, Double lon, Double speed, Double accuracy, Instant at) {

		boolean usable(Instant now) {
			return lat != null && lon != null && at != null && Math.abs(lat) <= 90 && Math.abs(lon) <= 180
				&& (accuracy == null || accuracy <= WORST_ACCURACY) && at.isBefore(now.plusSeconds(120))
				&& at.isAfter(now.minus(LATE_DAYS, ChronoUnit.DAYS));
		}

		Map<String, Object> column() {
			Map<String, Object> point = new HashMap<>();
			point.put("lat", lat);
			point.put("lon", lon);
			point.put("speed", speed == null || speed < 0 ? null : speed);
			point.put("accuracy", accuracy);
			point.put("at", LocalDateTime.ofInstant(at, ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS).toString());
			return point;
		}
	}

	/** @param tracking yolda sefer var; degilse telefon konum almayi birakir */
	record Stored(int stored, boolean tracking) {
	}

	record Live(long shipmentId, String number, String vehiclePlate, String vehicleTypeName, String driverName,
		String fromName, String toName, LocalDateTime departedAt, LocalDateTime arrivedAt, Double lat, Double lon,
		Integer speedKmh, LocalDateTime recordedAt) {
	}

	/** @param live sefer suruyor @param points sadelestirilmis rota; konum hic gelmediyse bos */
	record Route(long shipmentId, boolean live, LocalDateTime startedAt, LocalDateTime endedAt, BigDecimal distanceKm,
		int pointCount, List<RouteMath.Point> points) {
	}

	record Settings(
		@NotNull(message = MessageKeys.REQUIRED)
		@Min(value = 30, message = MessageKeys.MIN)
		@Max(value = 3650, message = MessageKeys.MAX)
		Integer retentionDays) {
	}

	/** @param acceptedAt bos: sofor metni onaylamadi ya da paylasimi kapatti */
	record Notice(String text, LocalDateTime acceptedAt) {
	}

	private record Summary(LocalDateTime startedAt, LocalDateTime endedAt, BigDecimal distanceKm, int pointCount,
		String points) {
	}

	private final JdbcClient jdbc;
	private final CompanyWideReads companyWide;
	private final JsonMapper json;

	VehicleTracking(JdbcClient jdbc, CompanyWideReads companyWide, JsonMapper json) {
		this.jdbc = jdbc;
		this.companyWide = companyWide;
		this.json = json;
	}

	@Transactional(readOnly = true)
	String noticeText() {
		String company = TenantContext.company().map(TenantContext.Company::name).orElse("Şirketiniz");
		return """
			%s, sevkiyatın nerede olduğunu görmek ve teslimi planlamak için telefonunuzun konumunu işler.

			• Konum yalnız "Yola çıktım" ile "Vardım" ya da "Teslim ettim" arasında alınır; sefer dışında alınmaz. \
			Sefer boyunca telefonunuzda kalıcı bir bildirim durur.
			• Alınan bilgiler: konum, hız, doğruluk ve saat.
			• Konumları şirketin yöneticileri ve konum görme izni verilen çalışanlar görür; siz de kendi \
			seferlerinizin rotasını görürsünüz.
			• Ayrıntılı konumlar %d gün saklanır, sonra silinir; seferin sadeleştirilmiş rotası ve mesafesi \
			sevkiyat kaydında kalır.
			• Paylaşımı istediğiniz an bu ekrandan kapatabilirsiniz. Bilgilerinize erişmek, düzeltilmesini ya da \
			silinmesini istemek için şirket yönetimine başvurabilirsiniz.""".formatted(company,
			settings().retentionDays());
	}

	@Transactional(readOnly = true)
	Notice notice(long userId) {
		return new Notice(noticeText(), jdbc.sql(
			"select accepted_at from location_notices where user_id = :user and version = :version")
			.param("user", userId).param("version", NOTICE_VERSION).query(LocalDateTime.class).optional().orElse(null));
	}

	@Transactional
	Notice accept(long userId) {
		jdbc.sql("""
			insert into location_notices (user_id, version, accepted_at) values (:user, :version, :now)
			on conflict (user_id) do update set version = excluded.version, accepted_at = excluded.accepted_at
			where location_notices.version <> excluded.version
			""").param("user", userId).param("version", NOTICE_VERSION).param("now", Timestamps.now()).update();
		return notice(userId);
	}

	@Transactional
	Notice withdraw(long userId) {
		jdbc.sql("delete from location_notices where user_id = :user").param("user", userId).update();
		return notice(userId);
	}

	/** Sirketin butun fabrikalarini goren kapsamda cagrilir: soforun seferi secili fabrikasinda olmayabilir. */
	@Transactional
	Stored store(long userId, List<Reading> readings) {
		if (notice(userId).acceptedAt() == null) {
			throw new BusinessRuleException("Konum paylaşmak için önce aydınlatma metnini onaylayın.");
		}
		return write(readings, "s.driver_user_id = :key", userId);
	}

	/** Hesabi olmayan soforun baglantisi yalniz bu sevkiyata yazar; onayi cagiran denetler ({@link GuestTrips}). */
	@Transactional
	Stored storeFor(long shipmentId, List<Reading> readings) {
		return write(readings, "s.id = :key", shipmentId);
	}

	private Stored write(List<Reading> readings, String condition, long key) {
		Instant now = Timestamps.now().toInstant(ZoneOffset.UTC);
		List<Map<String, Object>> points = new ArrayList<>();
		for (Reading reading : readings) {
			if (reading != null && reading.usable(now)) {
				points.add(reading.column());
			}
		}
		int stored = points.isEmpty() ? 0 : jdbc.sql("""
			insert into vehicle_positions (shipment_id, recorded_at, lat, lon, speed_mps, accuracy_m)
			select s.id, p.at, p.lat, p.lon, p.speed, p.accuracy
			from jsonb_to_recordset(cast(:points as jsonb))
				as p(lat float8, lon float8, speed float8, accuracy float8, at timestamp)
			join shipments s on
			""" + condition + """
				and s.departed_at <= p.at
				and p.at <= coalesce(s.arrived_at, s.delivered_at, s.cancelled_at, 'infinity')
			on conflict do nothing
			""").param("points", json.writeValueAsString(points)).param("key", key).update();
		boolean tracking = jdbc.sql("""
			select exists (select 1 from shipments s
				where s.status = 'in_transit' and s.arrived_at is null and
			""" + condition + ")").param("key", key).query(Boolean.class).single();
		return new Stored(stored, tracking);
	}

	/** Sirketin yoldaki butun sevkiyatlari; konumu gelmeyenler de. */
	@Transactional(readOnly = true)
	List<Live> live() {
		return companyWide.read(() -> jdbc.sql("""
			select s.id as shipment_id, s.number, s.vehicle_plate, vt.name as vehicle_type_name, s.driver_name,
				case when s.is_pickup then 'Zeytin toplama' else coalesce(ff.name, fp.name) end as from_name, coalesce(tf.name, tp.name) as to_name, s.departed_at,
				s.arrived_at, p.lat, p.lon, cast(round(p.speed_mps * 3.6) as integer) as speed_kmh, p.recorded_at
			from shipments s
			left join factories ff on ff.id = s.from_factory_id
			left join partners fp on fp.id = s.from_partner_id
			left join factories tf on tf.id = s.to_factory_id
			left join partners tp on tp.id = s.to_partner_id
			left join vehicles v on v.id = s.vehicle_id
			left join vehicle_types vt on vt.id = v.vehicle_type_id
			left join lateral (select * from vehicle_positions l where l.shipment_id = s.id
				order by l.recorded_at desc limit 1) p on true
			where s.status = 'in_transit'
			order by s.departed_at desc, s.id desc
			""").query(Live.class).list());
	}

	/** Gorme hakkini cagiran denetler: {@code vehicle.track} ya da seferin soforu. */
	@Transactional(readOnly = true)
	Route route(long shipmentId) {
		return companyWide.read(() -> {
			boolean live = jdbc.sql("select status = 'in_transit' and arrived_at is null from shipments where id = :id")
				.param("id", shipmentId).query(Boolean.class).optional()
				.orElseThrow(() -> new ModelNotFoundException("Shipment", shipmentId));
			Route raw = fromPositions(shipmentId, live);
			if (raw != null) {
				return raw;
			}
			return jdbc.sql("""
				select started_at, ended_at, distance_km, point_count, points::text as points
				from shipment_routes where shipment_id = :id
				""").param("id", shipmentId).query(Summary.class).optional()
				.map(kept -> new Route(shipmentId, live, kept.startedAt(), kept.endedAt(), kept.distanceKm(),
					kept.pointCount(), json.readValue(kept.points(), POINTS)))
				.orElseGet(() -> new Route(shipmentId, live, null, null, null, 0, List.of()));
		});
	}

	private Route fromPositions(long shipmentId, boolean live) {
		List<RouteMath.Point> points = jdbc.sql("""
			select lat, lon, recorded_at as at from vehicle_positions where shipment_id = :id order by recorded_at
			""").param("id", shipmentId).query(RouteMath.Point.class).list();
		if (points.isEmpty()) {
			return null;
		}
		List<RouteMath.Point> simplified = RouteMath.simplify(points);
		return new Route(shipmentId, live, points.getFirst().at(), points.getLast().at(),
			RouteMath.kilometers(simplified), points.size(), simplified);
	}

	@Transactional(readOnly = true)
	Settings settings() {
		return new Settings(jdbc.sql("select retention_days from tracking_settings").query(Integer.class).optional()
			.orElse(DEFAULT_RETENTION_DAYS));
	}

	@Transactional
	Settings update(Settings settings) {
		jdbc.sql("""
			insert into tracking_settings (retention_days, updated_at) values (:days, :now)
			on conflict (id) do update set retention_days = excluded.retention_days, updated_at = excluded.updated_at
			""").param("days", settings.retentionDays()).param("now", Timestamps.now()).update();
		return settings();
	}

	/**
	 * Son noktasi saklama suresinden eski seferlerin ham konumlari silinir, rotasi ozetlenir. Butun fabrikalari
	 * goren kapsamda cagrilir.
	 *
	 * @return temizlenen sefer sayisi
	 */
	@Transactional
	int purge() {
		List<Long> expired = jdbc.sql("""
			select shipment_id from vehicle_positions group by shipment_id having max(recorded_at) < :cutoff
			""").param("cutoff", Timestamps.now().minusDays(settings().retentionDays())).query(Long.class).list();
		for (long shipmentId : expired) {
			Route route = fromPositions(shipmentId, false);
			jdbc.sql("""
				insert into shipment_routes (shipment_id, started_at, ended_at, distance_km, point_count, points)
				values (:id, :started, :ended, :distance, :count, cast(:points as jsonb))
				on conflict (shipment_id) do nothing
				""").param("id", shipmentId).param("started", route.startedAt()).param("ended", route.endedAt())
				.param("distance", route.distanceKm()).param("count", route.pointCount())
				.param("points", json.writeValueAsString(route.points())).update();
			jdbc.sql("delete from vehicle_positions where shipment_id = :id").param("id", shipmentId).update();
		}
		return expired.size();
	}

}
