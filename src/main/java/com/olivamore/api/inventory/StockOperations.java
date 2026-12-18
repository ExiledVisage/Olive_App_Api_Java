package com.olivamore.api.inventory;

import com.olivamore.api.inventory.material.Material;
import com.olivamore.api.inventory.material.MaterialAttributeValue;
import com.olivamore.api.inventory.material.MaterialAttributeValueRepository;
import com.olivamore.api.inventory.material.MaterialQueries;
import com.olivamore.api.inventory.material.MaterialRepository;
import com.olivamore.api.inventory.material.MaterialUnit;
import com.olivamore.api.inventory.storagemovement.StorageMovementService;
import com.olivamore.api.shared.error.ModelNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Stok hareketlerinin diger modullere acik kismi: uretim asamasinin (depo hareketi, on dinlendirme) yaptigi tank
 * girisi, cikisi ve transferi; dolum kosusunun tanktan cekisi; uretim isleyicilerinin (tartim, donusum, analiz)
 * materyal yazimlari. Kurallar ve bakiye {@code StorageMovementService}'te, tank sayfasindakiyle ayni. Proses
 * hareketleri {@code BATCH_PROCESS} kaynakli yazilir, bolunen materyal prosese baglanir; dolum kosusunun cikisi
 * {@code MANUAL} kaynakli ve kosuya bagli. Materyal yazimlari ayni islemde SQL ile okundugu icin hemen islenir.
 */
@Component
public class StockOperations {

	/** Analizle yazilan attribute degeri (tek tanim icin tek satir). */
	public record AttributeValue(Boolean valueBoolean, Long valueInteger, BigDecimal valueDecimal, String valueText,
		JsonNode valueJson) {
	}

	/** Yola cikan materyal ve alan tarafa tasinacak ozellikleri. */
	public record Shipped(long materialId, List<MaterialAttribute> attributes) {
	}

	private final StorageMovementService movements;
	private final MaterialRepository materials;
	private final MaterialAttributeValueRepository attributeValues;
	private final MaterialQueries queries;

	@PersistenceContext
	private EntityManager entityManager;

	StockOperations(StorageMovementService movements, MaterialRepository materials,
		MaterialAttributeValueRepository attributeValues, MaterialQueries queries) {
		this.movements = movements;
		this.materials = materials;
		this.attributeValues = attributeValues;
		this.queries = queries;
	}

	/** Partideki materyalin (ya da bir kisminin) tanka alinmasi. */
	public void inbound(long unitId, long materialId, BigDecimal quantity, long batchProcessId, String note) {
		movements.inbound(unitId, materialId, quantity, batchProcessId, note);
	}

	/** Tanktan cikan miktar tuketilir. */
	public void outbound(long unitId, long materialId, BigDecimal quantity, long batchProcessId, String note) {
		movements.outbound(unitId, materialId, quantity, batchProcessId, note, null);
	}

	/** Dolum kosusunun tanktan cektigi yag (MANUAL kaynakli). */
	public void outboundForRun(long unitId, long materialId, BigDecimal quantity, String note, long runId) {
		movements.outbound(unitId, materialId, quantity, null, note, runId);
	}

	/** Tanklar arasi transfer. */
	public void transfer(long fromUnitId, long toUnitId, long materialId, BigDecimal quantity, long batchProcessId,
		String note) {
		movements.transfer(fromUnitId, toUnitId, materialId, quantity, batchProcessId, note);
	}

	/** On dinlendirme asamasinin girisi: partideki materyal (ya da bir kismi) on dinlendirme tankina alinir. */
	public void enterPreSettling(long unitId, long materialId, BigDecimal quantity, long batchProcessId, String note) {
		movements.enterPreSettling(unitId, materialId, quantity, batchProcessId, note);
	}

	/** Dinlenmedeki asamanin iptali: prosesin tankta duran materyalleri partiye doner. */
	public void cancelPreSettling(long batchProcessId, String note) {
		movements.cancelPreSettling(batchProcessId, note);
	}

	/** Sevkiyatin yola cikisi: miktar son tanktan ya da partiden duser. */
	@Transactional
	public Shipped ship(long materialId, BigDecimal quantity, long shipmentLineId, boolean entersOurTank, String note) {
		long shipped = movements.shipOut(materialId, quantity, shipmentLineId, entersOurTank, note).getId();
		List<MaterialAttributeValue> values = attributeValues.findByMaterialIdOrderByIdAsc(shipped);
		Map<Long, MaterialQueries.Definition> definitions = queries.definitions(
			values.stream().map(MaterialAttributeValue::getDefinitionId).toList());
		return new Shipped(shipped, values.stream().map(value -> {
			MaterialQueries.Definition definition = definitions.get(value.getDefinitionId());
			return new MaterialAttribute(value.getDefinitionId(), definition == null ? null : definition.label(),
				definition == null ? null : definition.unit(), value.getValueBoolean(), value.getValueInteger(),
				value.getValueDecimal(), value.getValueText(), value.getValueJson());
		}).toList());
	}

	/** Sevkiyatin teslimi: gelen miktar son tanka girer. @return giren materyal */
	public long receiveShipment(long unitId, long typeId, Long shippedId, BigDecimal quantity, String unit,
		List<MaterialAttribute> attributes, long shipmentLineId, String note) {
		return movements.receiveShipment(unitId, typeId, shippedId, quantity, unit, attributes, shipmentLineId, note)
			.getId();
	}

	/** Tipi kabul edebilecek, bos yeri olan son tanklar. */
	public List<ReceivingTank> receivingTanks(long typeId) {
		return movements.receivingTanks(typeId);
	}

	/** Uretim prosesinin yarattigi, partinin icindeki materyal. @return materyal id */
	@Transactional
	public long createBatchMaterial(long batchId, long typeId, Long parentId, BigDecimal quantity, String unit,
		long stageId, long processId, String note) {
		long id = materials.save(Material.ofBatchProcess(batchId, typeId, parentId, quantity, MaterialUnit.of(unit), stageId,
			processId, note)).getId();
		entityManager.flush();
		return id;
	}

	/** Teslimatin materyalinden grubun payi grubun partisine aktarilir. @return grubun materyali */
	@Transactional
	public long allocateToBatch(long materialId, long batchId, BigDecimal portion) {
		long id = materials.save(material(materialId).allocateTo(batchId, portion)).getId();
		entityManager.flush();
		return id;
	}

	/** Teslimat ile grubu arasinda zeytin aktarimi (grubun payi duzeltilir). */
	@Transactional
	public void shiftQuantity(long fromMaterialId, long toMaterialId, BigDecimal amount) {
		material(fromMaterialId).giveAway(amount);
		material(toMaterialId).receive(amount);
		entityManager.flush();
	}

	/** Silinen grubun payi teslimatin zeytinine doner; grubun materyali silinir. */
	@Transactional
	public void returnAllocation(long groupMaterialId, long deliveryMaterialId) {
		Material share = material(groupMaterialId);
		material(deliveryMaterialId).receive(share.getQuantity());
		materials.delete(share);
		entityManager.flush();
	}

	/** Geri alinan kantar tartiminin yarattigi (islenmemis) materyaller silinir. */
	@Transactional
	public void deleteCreatedBy(long batchProcessId) {
		materials.deleteAll(materials.findByCreatedByBatchProcessId(batchProcessId));
		entityManager.flush();
	}

	/** Tartimda olculen miktar kaydedilir. */
	@Transactional
	public void recordWeighing(long materialId, BigDecimal quantity, String unit, long stageId, long batchId,
		String processNote) {
		material(materialId).recordWeighing(quantity, MaterialUnit.of(unit), stageId, batchId, processNote);
		entityManager.flush();
	}

	/** Donusum girdisinin kullanilan miktari dusulur; kalan yoksa proses tarafindan tuketilir. */
	@Transactional
	public void consumeInput(long materialId, BigDecimal used, long processId, String processNote) {
		material(materialId).consumeInput(used, processId, processNote);
		entityManager.flush();
	}

	/** Analiz degeri: tanim icin satir varsa degisir, yoksa eklenir. */
	@Transactional
	public void recordAttribute(long materialId, long definitionId, AttributeValue value) {
		attributeValues.findByMaterialIdAndDefinitionId(materialId, definitionId).ifPresentOrElse(
			existing -> existing.update(value.valueBoolean(), value.valueInteger(), value.valueDecimal(), value.valueText(),
				value.valueJson()),
			() -> attributeValues.save(new MaterialAttributeValue(materialId, definitionId, value.valueBoolean(),
				value.valueInteger(), value.valueDecimal(), value.valueText(), value.valueJson())));
		entityManager.flush();
	}

	private Material material(long id) {
		return materials.findById(id).orElseThrow(() -> new ModelNotFoundException("Material", id));
	}

}
