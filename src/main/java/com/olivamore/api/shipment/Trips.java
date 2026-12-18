package com.olivamore.api.shipment;

import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.tenant.CompanyWideReads;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Soforun seferleri (docs/FACTORY_NETWORK.md 6): soforu oldugu sevkiyatlar, hangi fabrikada olursa olsun. Yola cikis
 * sevkiyati hazirlayan fabrikada, teslim gonderen fabrikada islenir; sofor o fabrikayi secmek zorunda degil. Kendi
 * fabrikamiza gelende sofor yalniz varisini bildirir; alan fabrika tank ve raflari secip teslim alir.
 * <p>
 * Fabrika kapsami acik islemde degismez: metotlar islem acmadan calisir.
 */
@Service
class Trips {

	/** @param quantities satir id'si: gelen; yazilmayan satir tam teslim edilmis sayilir */
	record Delivery(BigDecimal grossKg, BigDecimal tareKg, Map<Long, BigDecimal> quantities, String receiverName,
		String reason, String photo) {
	}

	private final Shipments shipments;
	private final Pickups pickups;
	private final ShipmentPhotos photos;
	private final CompanyWideReads companyWide;
	private final TransactionTemplate transaction;

	Trips(Shipments shipments, Pickups pickups, ShipmentPhotos photos, CompanyWideReads companyWide,
		TransactionTemplate transaction) {
		this.shipments = shipments;
		this.pickups = pickups;
		this.photos = photos;
		this.companyWide = companyWide;
		this.transaction = transaction;
	}

	List<Shipments.Shipment> all(long userId) {
		return companyWide.read(() -> shipments.trips(userId));
	}

	Shipments.Shipment get(long userId, long id) {
		return companyWide.read(() -> {
			if (!shipments.isTripOf(userId, id)) {
				throw new ModelNotFoundException("Shipment", id);
			}
			return shipments.get(id);
		});
	}

	Shipments.Shipment depart(long userId, long id, BigDecimal gross, BigDecimal tare) {
		return depart(get(userId, id), gross, tare, userId);
	}

	Shipments.Shipment depart(Shipments.Shipment trip, BigDecimal gross, BigDecimal tare, long userId) {
		return atFactoryOf(trip, () -> trip.pickup() != null ? pickups.depart(trip.id(), userId)
			: shipments.depart(trip.id(), gross, tare, userId));
	}

	/** Toplama seferinde duragin zeytini yuklendi. */
	Shipments.Shipment collect(long userId, long id, long stopId, BigDecimal estimatedKg) {
		return collect(get(userId, id), stopId, estimatedKg);
	}

	Shipments.Shipment collect(Shipments.Shipment trip, long stopId, BigDecimal estimatedKg) {
		requirePickup(trip);
		return atFactoryOf(trip, () -> pickups.collect(trip.id(), stopId, estimatedKg));
	}

	Shipments.Shipment skip(long userId, long id, long stopId, String reason) {
		return skip(get(userId, id), stopId, reason, userId);
	}

	Shipments.Shipment skip(Shipments.Shipment trip, long stopId, String reason, long userId) {
		requirePickup(trip);
		return atFactoryOf(trip, () -> pickups.skip(trip.id(), stopId, reason, userId));
	}

	private static void requirePickup(Shipments.Shipment trip) {
		if (trip.pickup() == null) {
			throw new ModelNotFoundException("Pickup", trip.id());
		}
	}

	Shipments.Shipment arrive(long userId, long id) {
		return arrive(get(userId, id));
	}

	Shipments.Shipment arrive(Shipments.Shipment trip) {
		return atFactoryOf(trip, () -> shipments.arrive(trip.id()));
	}

	Shipments.Shipment deliver(long userId, long id, Delivery delivery) {
		return deliver(get(userId, id), delivery, userId);
	}

	Shipments.Shipment deliver(Shipments.Shipment trip, Delivery delivery, long userId) {
		long id = trip.id();
		if (trip.to().factoryId() != null) {
			throw new BusinessRuleException("Fabrikaya gelen yükü fabrika teslim alır; siz varışı bildirin.");
		}
		if (delivery.receiverName() == null) {
			ValidationErrors errors = new ValidationErrors();
			errors.add("receiver_name", "Teslim alanın adını yazın.");
			errors.throwIfAny();
		}
		Map<Long, Shipments.Received> received = new HashMap<>();
		trip.lines().forEach(line -> received.put(line.id(), new Shipments.Received(
			delivery.quantities().getOrDefault(line.id(), line.quantity()), null, List.of(), List.of(), null)));
		return atFactoryOf(trip, () -> transaction.execute(status -> {
			shipments.deliver(id, delivery.grossKg(), delivery.tareKg(), received, delivery.receiverName(),
				delivery.reason(), userId);
			if (delivery.photo() != null) {
				photos.save(id, delivery.photo());
			}
			return shipments.get(id);
		}));
	}

	/** Isin islenecegi fabrika: hazirlayan uc. */
	static Shipments.Shipment atFactoryOf(Shipments.Shipment trip, Supplier<Shipments.Shipment> work) {
		return TenantContext.withFactory(trip.from().factoryId() != null ? trip.from().factoryId()
			: trip.to().factoryId(), work);
	}

}
