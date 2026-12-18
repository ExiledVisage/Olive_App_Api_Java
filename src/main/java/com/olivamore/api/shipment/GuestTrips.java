package com.olivamore.api.shipment;

import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.web.PublicPage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;

/**
 * Hesabi olmayan sofor (docs/FACTORY_NETWORK.md 6): sevkiyati hazirlayan fabrika bir baglanti verir, sofor girissiz
 * acar ve yalniz o seferi yurutur. Baglanti sefer bittikten bir gun sonra, sevkiyatin soforu degisince ya da fabrika
 * kapatinca gecersizdir.
 * <p>
 * Sofor tarafindaki metotlar sirketin butun fabrikalarini goren kapsamda, acik islem olmadan cagrilir.
 */
@Service
class GuestTrips {

	/** Teslimden sonra sofor son durumu gorebilsin, telefonda kalan konumlar gelebilsin. */
	private static final int OPEN_DAYS_AFTER = 1;

	/** @param url bos: baglanti yok @param acceptedAt sofor konum paylasimini acti */
	record Link(String url, LocalDateTime openedAt, LocalDateTime acceptedAt) {
	}

	private record LinkRecord(String token, LocalDateTime openedAt, LocalDateTime acceptedAt) {
	}

	private record Target(boolean isPickup, Long factoryId, String status, Long driverUserId, String driverName) {
	}

	private record Guest(long shipmentId, long createdBy, LocalDateTime acceptedAt, Integer noticeVersion) {

		LocalDateTime accepted() {
			return noticeVersion != null && noticeVersion == VehicleTracking.NOTICE_VERSION ? acceptedAt : null;
		}
	}

	private static final String VALID = """
		 s.driver_user_id is null and s.driver_name = l.driver_name
			and coalesce(s.delivered_at, s.cancelled_at, 'infinity') > :since
		""";

	private final JdbcClient jdbc;
	private final Shipments shipments;
	private final Trips trips;
	private final VehicleTracking tracking;
	private final TransactionTemplate transaction;
	private final String baseUrl;

	GuestTrips(JdbcClient jdbc, Shipments shipments, Trips trips, VehicleTracking tracking,
		TransactionTemplate transaction, @Value("${olive.public-base-url}") String baseUrl) {
		this.jdbc = jdbc;
		this.shipments = shipments;
		this.trips = trips;
		this.tracking = tracking;
		this.transaction = transaction;
		this.baseUrl = baseUrl.replaceAll("/+$", "");
	}

	// ---- baglantiyi veren fabrika ------------------------------------------

	/** @param pickup zeytin toplama seferi; izni ayri oldugu icin ucun turuyle tutmali */
	Link link(long shipmentId, boolean pickup) {
		return transaction.execute(status -> {
			target(shipmentId, pickup);
			return current(shipmentId);
		});
	}

	/** Gecerli baglanti varsa ayni kalir; sofor degismisse yenisi verilir. */
	Link open(long shipmentId, boolean pickup, long userId) {
		return transaction.execute(status -> {
			Target target = target(shipmentId, pickup);
			if (!List.of("preparing", "in_transit").contains(target.status())) {
				throw new BusinessRuleException("Sefer kapandı; şoför bağlantısı verilemez.");
			}
			if (target.driverUserId() != null) {
				throw new BusinessRuleException("Şoförün hesabı var; seferi uygulamadaki Seferlerim ekranından yürütür.");
			}
			if (target.driverName() == null) {
				throw new BusinessRuleException("Önce şoförün adını yazın.");
			}
			jdbc.sql("""
				insert into driver_links (shipment_id, token, driver_name, created_by, created_at)
				values (:id, :token, :driver, :user, :now)
				on conflict (shipment_id) do update set token = excluded.token, driver_name = excluded.driver_name,
					created_by = excluded.created_by, created_at = excluded.created_at, opened_at = null,
					notice_version = null, accepted_at = null
				where driver_links.driver_name <> excluded.driver_name
				""").param("id", shipmentId).param("token", PublicPage.token()).param("driver", target.driverName())
				.param("user", userId).param("now", Timestamps.now()).update();
			return current(shipmentId);
		});
	}

	void close(long shipmentId, boolean pickup) {
		transaction.executeWithoutResult(status -> {
			target(shipmentId, pickup);
			jdbc.sql("delete from driver_links where shipment_id = :id").param("id", shipmentId).update();
		});
	}

	private Link current(long shipmentId) {
		String company = TenantContext.company().orElseThrow().slug();
		return jdbc.sql("select l.token, l.opened_at, l.accepted_at from driver_links l"
			+ " join shipments s on s.id = l.shipment_id where l.shipment_id = :id and" + VALID)
			.param("id", shipmentId).param("since", since()).query(LinkRecord.class).optional()
			.map(link -> new Link(baseUrl + "/api/public/" + company + "/trips/" + link.token(), link.openedAt(),
				link.acceptedAt()))
			.orElseGet(() -> new Link(null, null, null));
	}

	private Target target(long shipmentId, boolean pickup) {
		Target target = jdbc.sql("""
			select is_pickup, coalesce(from_factory_id, to_factory_id) as factory_id, status, driver_user_id, driver_name
			from shipments where id = :id
			""").param("id", shipmentId).query(Target.class).optional()
			.filter(found -> found.isPickup() == pickup)
			.orElseThrow(() -> new ModelNotFoundException("Shipment", shipmentId));
		if (!target.factoryId().equals(ShipmentLimits.factory())) {
			throw new BusinessRuleException("Şoför bağlantısını yalnız seferi hazırlayan fabrika verir.");
		}
		return target;
	}

	private static LocalDateTime since() {
		return Timestamps.now().minusDays(OPEN_DAYS_AFTER);
	}

	// ---- sofor -------------------------------------------------------------

	Shipments.Shipment get(String token) {
		return transaction.execute(status -> {
			Guest guest = guest(token);
			jdbc.sql("update driver_links set opened_at = :now where shipment_id = :id and opened_at is null")
				.param("now", Timestamps.now()).param("id", guest.shipmentId()).update();
			return forDriver(shipments.get(guest.shipmentId()));
		});
	}

	Shipments.Shipment depart(String token, BigDecimal gross, BigDecimal tare) {
		return act(token, (guest, trip) -> trips.depart(trip, gross, tare, guest.createdBy()));
	}

	Shipments.Shipment arrive(String token) {
		return act(token, (guest, trip) -> trips.arrive(trip));
	}

	Shipments.Shipment deliver(String token, Trips.Delivery delivery) {
		return act(token, (guest, trip) -> trips.deliver(trip, delivery, guest.createdBy()));
	}

	Shipments.Shipment collect(String token, long stopId, BigDecimal estimatedKg) {
		return act(token, (guest, trip) -> trips.collect(trip, stopId, estimatedKg));
	}

	Shipments.Shipment skip(String token, long stopId, String reason) {
		return act(token, (guest, trip) -> trips.skip(trip, stopId, reason, guest.createdBy()));
	}

	VehicleTracking.Route route(String token) {
		return tracking.route(reading(() -> guest(token)).shipmentId());
	}

	VehicleTracking.Notice notice(String token) {
		return reading(() -> new VehicleTracking.Notice(tracking.noticeText() + """

			• Tarayıcıdan paylaşırken konum yalnız bu sayfa ve ekran açıkken alınır.""", guest(token).accepted()));
	}

	VehicleTracking.Notice accept(String token, boolean accepted) {
		transaction.executeWithoutResult(status -> jdbc.sql("""
			update driver_links set notice_version = :version, accepted_at = :at where shipment_id = :id
			""").param("version", accepted ? VehicleTracking.NOTICE_VERSION : null)
			.param("at", accepted ? Timestamps.now() : null).param("id", guest(token).shipmentId()).update());
		return notice(token);
	}

	VehicleTracking.Stored positions(String token, List<VehicleTracking.Reading> points) {
		Guest guest = reading(() -> guest(token));
		if (guest.accepted() == null) {
			throw new BusinessRuleException("Konum paylaşmak için önce aydınlatma metnini onaylayın.");
		}
		return tracking.storeFor(guest.shipmentId(), points);
	}

	@FunctionalInterface
	private interface Work {
		void run(Guest guest, Shipments.Shipment trip);
	}

	/** Isi soforun kendisi yapti: sevkiyatta "yapan kullanici" bos kalir, sofor adi zaten yazili. */
	private Shipments.Shipment act(String token, Work work) {
		Guest guest = reading(() -> guest(token));
		long id = guest.shipmentId();
		Shipments.Shipment trip = reading(() -> shipments.get(id));
		return forDriver(Trips.atFactoryOf(trip, () -> transaction.execute(status -> {
			work.run(guest, trip);
			jdbc.sql("""
				update shipments set departed_by = case when :departed then departed_by end, delivered_by = null,
					cancelled_by = null where id = :id
				""").param("departed", trip.departedAt() != null).param("id", id).update();
			return shipments.get(id);
		})));
	}

	private <T> T reading(Supplier<T> work) {
		return transaction.execute(status -> work.get());
	}

	private Guest guest(String token) {
		return jdbc.sql("select l.shipment_id, l.created_by, l.accepted_at, l.notice_version from driver_links l"
			+ " join shipments s on s.id = l.shipment_id where l.token = :token and" + VALID)
			.param("token", token).param("since", since()).query(Guest.class).optional()
			.orElseThrow(() -> new ModelNotFoundException("DriverLink", 0L));
	}

	/**
	 * Disaridan gelen sofore yalniz seferi icin gerekenler: stok kaynagi, olcumler, siparis, calisan adi ve fire siniri
	 * cikar.
	 */
	private static Shipments.Shipment forDriver(Shipments.Shipment s) {
		List<Shipments.Line> lines = s.lines().stream().map(line -> new Shipments.Line(line.id(), line.kind(), null, null,
			null, null, null, null, line.description(), null, line.quantity(), line.unit(), line.weightKg(),
			line.receivedQuantity(), null, List.of(), null)).toList();
		Shipments.Driver driver = s.driver() == null ? null
			: new Shipments.Driver(null, s.driver().name(), s.driver().phone());
		return new Shipments.Shipment(s.id(), s.number(), s.direction(), s.from(), s.to(), null, s.vehiclePlate(),
			s.vehicleTypeName(), driver, s.status(), s.plannedAt(), s.note(), BigDecimal.ZERO, 0, s.departure(),
			s.departedAt(), null, s.arrival(), s.deliveredAt(), null, s.receiverName(), s.isDiscrepant(), null,
			s.cancelledAt(), false, false, s.lineCount(), s.linesWeightKg(), lines, s.createdAt(), null, false,
			s.arrivedAt(), s.hasPhoto(), s.pickup(), s.carrierName(), null);
	}

}
