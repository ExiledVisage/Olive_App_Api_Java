package com.olivamore.api.inventory.material;

import com.olivamore.api.shared.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/** Materyal; miktari kolon olcegine (4 basamak) cevrilerek yazilir. */
@Entity
@Table(name = "materials")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Material extends AuditedEntity {

	/** Bunun altinda kalan girdi tukenmis sayilir. */
	private static final BigDecimal CONSUMED_BELOW = new BigDecimal("0.000001");

	/** materials.quantity 4 basamak: daha kucuk kalan gurultu. */
	private static final BigDecimal DRAINED_BELOW = new BigDecimal("0.00005");

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	private Long productionBatchId;

	@Column(nullable = false)
	private Long productionProductTypeId;

	private Long parentMaterialId;

	@Column(nullable = false)
	@Convert(converter = MaterialOrigin.OriginConverter.class)
	private MaterialOrigin originType;

	@Column(nullable = false)
	private BigDecimal quantity;

	@Column(nullable = false)
	@Convert(converter = MaterialUnit.UnitConverter.class)
	private MaterialUnit unit;

	@Column(nullable = false)
	@Convert(converter = MaterialStatus.StatusConverter.class)
	private MaterialStatus status = MaterialStatus.ACTIVE;

	@Convert(converter = LocationType.LocationConverter.class)
	private LocationType currentLocationType;

	private Long currentLocationId;

	private Long sourceProductionStageId;

	private Long createdByBatchProcessId;

	private Long closedByBatchProcessId;

	private String note;

	/** Tanka alinacak yeni materyal: once konumsuz yaratilir. */
	public Material(Long productionBatchId, long productionProductTypeId, MaterialOrigin originType,
		BigDecimal quantity, MaterialUnit unit, Long sourceProductionStageId, Long createdByBatchProcessId,
		String note) {
		this.productionBatchId = productionBatchId;
		this.productionProductTypeId = productionProductTypeId;
		this.originType = originType;
		this.quantity = Quantities.material(quantity);
		this.unit = unit;
		this.sourceProductionStageId = sourceProductionStageId;
		this.createdByBatchProcessId = createdByBatchProcessId;
		this.note = note;
	}

	/** Uretim prosesinin yarattigi materyal: partinin icinde durur. */
	public static Material ofBatchProcess(long batchId, long typeId, Long parentId, BigDecimal quantity, MaterialUnit unit,
		long stageId, long processId, String note) {
		Material material = new Material(batchId, typeId, MaterialOrigin.BATCH_PROCESS, quantity, unit, stageId, processId,
			note);
		material.parentMaterialId = parentId;
		material.currentLocationType = LocationType.PRODUCTION_BATCH;
		material.currentLocationId = batchId;
		return material;
	}

	/** Son tankin tip materyali: partisiz, bos baslar ve tankta durur; girisler {@link #add} ile eklenir. */
	public static Material tankMix(long typeId, MaterialUnit unit, long unitId) {
		Material material = new Material(null, typeId, MaterialOrigin.TANK, BigDecimal.ZERO, unit, null, null, null);
		material.moveToStorageUnit(unitId);
		return material;
	}

	/** Sevkiyatla yola cikan miktar: partisiz ve konumsuz, kapali acilir; yoldaki yuku sevkiyat satiri gosterir. */
	public static Material shipped(Material source, BigDecimal quantity, String note) {
		Material material = new Material(null, source.productionProductTypeId, MaterialOrigin.SHIPMENT, quantity,
			source.unit, null, null, note);
		material.parentMaterialId = source.id;
		material.status = MaterialStatus.CONSUMED;
		return material;
	}

	/** Teslim alinan miktar; ebeveyni yola cikan materyal (firmadan gelende yok). */
	public static Material receivedByShipment(long typeId, Long shippedId, BigDecimal quantity, MaterialUnit unit,
		String note) {
		Material material = new Material(null, typeId, MaterialOrigin.SHIPMENT, quantity, unit, null, null, note);
		material.parentMaterialId = shippedId;
		return material;
	}

	public void add(BigDecimal added) {
		quantity = Quantities.material(quantity.add(added));
	}

	/**
	 * Miktar dogrudan duser, cocuk materyal acilmaz. Kalan yoksa (tolerans icinde) kapanir; kapanan materyalin
	 * miktari son haliyle kalir (donusum girdisindeki gibi).
	 */
	public void drain(BigDecimal amount, MaterialStatus closedStatus, Long batchProcessId) {
		BigDecimal remaining = quantity.subtract(amount);
		if (remaining.compareTo(DRAINED_BELOW) <= 0) {
			close(closedStatus, batchProcessId);
		}
		else {
			quantity = Quantities.material(remaining);
		}
	}

	public boolean isTankMix() {
		return originType == MaterialOrigin.TANK;
	}

	/** Bu materyalden ayrilan parca: ayni ozellikler, ayni konum, proses verilirse prosese bagli. */
	public Material splitOff(BigDecimal portion, Long batchProcessId) {
		Material child = new Material();
		child.productionBatchId = productionBatchId;
		child.productionProductTypeId = productionProductTypeId;
		child.parentMaterialId = id;
		child.originType = originType;
		child.quantity = Quantities.material(portion);
		child.unit = unit;
		child.currentLocationType = currentLocationType;
		child.currentLocationId = currentLocationId;
		child.sourceProductionStageId = sourceProductionStageId;
		child.createdByBatchProcessId = batchProcessId != null ? batchProcessId : createdByBatchProcessId;
		child.note = note;
		return child;
	}

	/**
	 * Teslimatin zeytininden grubun payi: pay grubun partisinde yeni materyal olur (ana materyali bu), bu materyalin
	 * miktari duser; kalan yoksa tuketilmis sayilir.
	 */
	public Material allocateTo(long batchId, BigDecimal portion) {
		Material child = splitOff(portion, null);
		child.createdByBatchProcessId = null;
		child.productionBatchId = batchId;
		child.currentLocationType = LocationType.PRODUCTION_BATCH;
		child.currentLocationId = batchId;
		BigDecimal remaining = quantity.subtract(portion);
		if (remaining.compareTo(CONSUMED_BELOW) <= 0) {
			status = MaterialStatus.CONSUMED;
		}
		else {
			quantity = Quantities.material(remaining);
		}
		return child;
	}

	/** Grubun payi duzeltilirken veren taraf: kalan yoksa tuketilmis sayilir. */
	public void giveAway(BigDecimal amount) {
		BigDecimal remaining = quantity.subtract(amount);
		if (remaining.compareTo(CONSUMED_BELOW) <= 0) {
			status = MaterialStatus.CONSUMED;
		}
		else {
			quantity = Quantities.material(remaining);
		}
	}

	/** Grubun payi duzeltilirken alan taraf: tamamen ayrilip tuketilmis teslimat zeytini yeniden etkinlesir. */
	public void receive(BigDecimal amount) {
		if (status == MaterialStatus.CONSUMED) {
			status = MaterialStatus.ACTIVE;
			quantity = Quantities.material(amount);
		}
		else {
			add(amount);
		}
	}

	/** Tartimda olculen miktar; konumu yoksa partiye yerlesir, proses notu varsa yazilir. */
	public void recordWeighing(BigDecimal measured, MaterialUnit measuredUnit, long stageId, long batchId,
		String processNote) {
		quantity = Quantities.material(measured);
		unit = measuredUnit;
		sourceProductionStageId = stageId;
		if (currentLocationType == null) {
			currentLocationType = LocationType.PRODUCTION_BATCH;
		}
		if (currentLocationId == null) {
			currentLocationId = batchId;
		}
		if (processNote != null) {
			note = processNote;
		}
	}

	/** Donusum girdisi: kalan yoksa proses tarafindan tuketilir (konum silinmez), varsa miktar azalir. */
	public void consumeInput(BigDecimal used, long processId, String processNote) {
		BigDecimal remaining = quantity.subtract(used);
		if (remaining.compareTo(CONSUMED_BELOW) <= 0) {
			status = MaterialStatus.CONSUMED;
			closedByBatchProcessId = processId;
		}
		else {
			quantity = Quantities.material(remaining);
		}
		if (processNote != null) {
			note = processNote;
		}
	}

	public void reduceTo(BigDecimal remaining) {
		quantity = Quantities.material(remaining);
	}

	public void moveToStorageUnit(long unitId) {
		currentLocationType = LocationType.STORAGE_UNIT;
		currentLocationId = unitId;
	}

	/** Tanktan partisine geri doner (on dinlendirme girisinin iptali). */
	public void returnToBatch() {
		currentLocationType = LocationType.PRODUCTION_BATCH;
		currentLocationId = productionBatchId;
	}

	/** Tanktan cikan miktar kapanir: konum silinir; proses verilirse kapatan proses o olur. */
	public void close(MaterialStatus closedStatus, Long batchProcessId) {
		status = closedStatus;
		currentLocationType = null;
		currentLocationId = null;
		if (batchProcessId != null) {
			closedByBatchProcessId = batchProcessId;
		}
	}

}
