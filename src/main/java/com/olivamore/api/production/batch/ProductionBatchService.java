package com.olivamore.api.production.batch;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.production.ExpectedDeliveries;
import com.olivamore.api.production.batch.BatchQueries.LineProductRow;
import com.olivamore.api.production.batch.BatchQueries.ProductType;
import com.olivamore.api.productionline.ProductionLineResources;
import com.olivamore.api.production.batchprocess.BatchProcess;
import com.olivamore.api.production.batchprocess.BatchProcessLifecycle;
import com.olivamore.api.production.batchprocess.BatchProcessRepository;
import com.olivamore.api.production.batchprocess.ProcessStatus;
import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.json.IsoDateTimeDeserializer;
import com.olivamore.api.shared.json.Patch;
import com.olivamore.api.shared.persistence.DeletionGuard;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Partiler. Girdiler hattin kabul ettigi kategori/cesitlerden, ayni "type"ta olmali; ciktilar hattin cikti
 * urunlerinden girdinin cesidine gore cozulur; hattin makine oncesi asamalari icin bekleyen prosesler acilir (makineli
 * asamalar teslimatin gruplarinda, {@link BatchGroupService}). Kilo girildiyse kantar tartimi o kiloyla tamamlanir.
 */
@Service
class ProductionBatchService implements ExpectedDeliveries {

	private static final String INPUT_TYPES = "input_production_product_type_ids";

	private static final String ONLY_PICKUP = "Yoldaki parti yalnız toplama seferiyle açılır.";

	private final ProductionBatchRepository batches;
	private final BatchInputTypeRepository inputs;
	private final BatchOutputTypeRepository outputs;
	private final BatchProcessRepository processes;
	private final BatchQueries queries;
	private final BatchProcessLifecycle lifecycle;

	private final BatchGroupService groups;

	ProductionBatchService(ProductionBatchRepository batches, BatchInputTypeRepository inputs,
		BatchOutputTypeRepository outputs, BatchProcessRepository processes, BatchQueries queries,
		BatchProcessLifecycle lifecycle, BatchGroupService groups) {
		this.batches = batches;
		this.groups = groups;
		this.inputs = inputs;
		this.outputs = outputs;
		this.processes = processes;
		this.queries = queries;
		this.lifecycle = lifecycle;
	}

	/** @return yeni parti id */
	@Transactional
	long create(CreateProductionBatchRequest request, CurrentUser user) {
		if (request.status() == BatchStatus.ON_ROAD) {
			throw new BusinessRuleException(ONLY_PICKUP);
		}
		return open(request, "", user);
	}

	@Override
	@Transactional
	public long expect(Expected expected, String truckPlate, String path, CurrentUser user) {
		return open(new CreateProductionBatchRequest(expected.batchCode(), expected.inputProductionProductTypeIds(),
			expected.productionLineId(), BatchStatus.ON_ROAD, null, truckPlate, null, expected.supplierId(),
			expected.supplierFieldId(), null, null, null, expected.note()), path, user);
	}

	@Override
	@Transactional
	public void receive(long batchId, BigDecimal quantityKg, String weighingSlipNo, String truckPlate,
		CurrentUser user) {
		ProductionBatch batch = find(batchId);
		if (!batch.isOnRoad()) {
			throw new BusinessRuleException("'" + batch.getBatchCode() + "' partisi yolda değil; kantarı partiden girin.");
		}
		batch.arrive(quantityKg, weighingSlipNo, truckPlate, Timestamps.now());
		List<ProductionLineResources.Stage> stages = StagePlan.of(queries.lineStages(batch.getProductionLineId()))
			.delivery();
		if (!stages.isEmpty() && queries.weighingTypes().contains(stages.getFirst().processTypeId())) {
			processes.findByProductionBatchId(batchId).stream()
				.filter(p -> p.getProductionStageId().equals(stages.getFirst().id())
					&& p.getStatus() == ProcessStatus.WAITING)
				.forEach(p -> lifecycle.completeWeighing(p.getId(), quantityKg, user));
		}
	}

	@Override
	@Transactional
	public void discard(long batchId) {
		ProductionBatch batch = find(batchId);
		if (!batch.isOnRoad()) {
			throw new BusinessRuleException("'" + batch.getBatchCode() + "' partisi fabrikaya girdi; seferden çıkarılamaz.");
		}
		batches.delete(batch);
		batches.flush();
	}

	private long open(CreateProductionBatchRequest request, String path, CurrentUser user) {
		ValidationErrors errors = new ValidationErrors();
		List<Long> inputIds = request.inputProductionProductTypeIds();
		if (batches.existsByBatchCode(request.batchCode())) {
			errors.add(path + "batch_code", MessageKeys.UNIQUE);
		}
		checkInputTypes(errors, path, inputIds);
		if (!queries.lineExists(request.productionLineId())) {
			errors.add(path + "production_line_id", MessageKeys.EXISTS);
		}
		checkSupplier(errors, path, request.supplierId(), request.supplierFieldId());
		LocalDateTime receivedAt = date(errors, "received_at", request.receivedAt());
		LocalDateTime startedAt = date(errors, "started_at", request.startedAt());
		LocalDateTime completedAt = date(errors, "completed_at", request.completedAt());
		errors.throwIfAny();

		long lineId = request.productionLineId();
		Map<Long, ProductType> found = queries.productTypes(inputIds);
		List<ProductType> inputTypes = new ArrayList<>(found.values());
		inputTypes.sort(Comparator.comparingInt(t -> inputIds.indexOf(t.id())));
		assertInputProductsAllowed(lineId, inputTypes);
		List<ProductType> outputTypes = outputTypesForLine(lineId, sharedInputType(inputTypes));
		assertFieldBelongsToSupplier(request.supplierId(), request.supplierFieldId());

		ProductionBatch batch = batches.save(new ProductionBatch(request.batchCode(), lineId, request.supplierId(),
			request.supplierFieldId(), user.id(), request.status() == null ? BatchStatus.PENDING : request.status(),
			request.quantityKg(), request.truckPlate(), request.weighingSlipNo(),
			receivedAt != null || request.status() == BatchStatus.ON_ROAD ? receivedAt : Timestamps.now(), startedAt, completedAt, request.note()));
		long id = batch.getId();
		for (int i = 0; i < inputTypes.size(); i++) {
			inputs.save(new BatchInputType(id, inputTypes.get(i).id(), i));
		}
		for (int i = 0; i < outputTypes.size(); i++) {
			outputs.save(new BatchOutputType(id, outputTypes.get(i).id(), i));
		}
		List<ProductionLineResources.Stage> stages = StagePlan.of(queries.lineStages(lineId)).delivery();
		List<BatchProcess> opened = stages.stream().map(s -> processes.save(new BatchProcess(id, s.id()))).toList();
		BigDecimal kg = request.quantityKg();
		if (kg != null && kg.signum() > 0 && !stages.isEmpty()
			&& queries.weighingTypes().contains(stages.getFirst().processTypeId())) {
			lifecycle.completeWeighing(opened.getFirst().getId(), kg, user);
		}
		return id;
	}

	/** Tedarikci degisip tarla verilmediyse eski tarla duser. Yalnizca gonderilen alanlar. */
	@Transactional
	void update(long id, UpdateProductionBatchRequest request) {
		ProductionBatch batch = find(id);
		if (request.status() == BatchStatus.ON_ROAD && !batch.isOnRoad()) {
			throw new BusinessRuleException(ONLY_PICKUP);
		}
		if (batch.isOnRoad() && (request.status() != null || touchesDeliveryInfo(request))) {
			throw new BusinessRuleException("'" + batch.getBatchCode() + "' partisi yolda; bilgileri toplama seferinden "
				+ "değişir.");
		}
		if (batch.isGroup() && touchesDeliveryInfo(request)) {
			throw new BusinessRuleException("'" + batch.getBatchCode() + "' bir teslimatın grubu; tedarikçi, tarla, plaka, fiş, "
				+ "varış ve kilo teslimattan gelir.");
		}
		ValidationErrors errors = new ValidationErrors();
		if (request.batchCode() != null && batches.existsByBatchCodeAndIdNot(request.batchCode(), id)) {
			errors.add("batch_code", MessageKeys.UNIQUE);
		}
		checkSupplier(errors, "", value(request.supplierId()), value(request.supplierFieldId()));
		Patch<LocalDateTime> receivedAt = patchDate(errors, "received_at", request.receivedAt());
		Patch<LocalDateTime> startedAt = patchDate(errors, "started_at", request.startedAt());
		Patch<LocalDateTime> completedAt = patchDate(errors, "completed_at", request.completedAt());
		errors.throwIfAny();

		if (request.supplierId() != null || request.supplierFieldId() != null) {
			Long current = batch.getSupplierId();
			Long supplierId = request.supplierId() != null ? request.supplierId().value() : current;
			Long fieldId = request.supplierFieldId() != null ? request.supplierFieldId().value()
				: (Objects.equals(supplierId, current) ? batch.getSupplierFieldId() : null);
			assertFieldBelongsToSupplier(supplierId, fieldId);
			batch.changeSupplier(supplierId, fieldId);
		}
		if (request.batchCode() != null) {
			batch.changeBatchCode(request.batchCode());
		}
		if (request.status() != null) {
			batch.changeStatus(request.status());
		}
		Patch.ifPresent(request.quantityKg(), batch::changeQuantityKg);
		if (request.truckPlate() != null) {
			batch.changeTruckPlate(request.truckPlate());
		}
		Patch.ifPresent(request.weighingSlipNo(), batch::changeWeighingSlipNo);
		Patch.ifPresent(receivedAt, batch::changeReceivedAt);
		Patch.ifPresent(startedAt, batch::changeStartedAt);
		Patch.ifPresent(completedAt, batch::changeCompletedAt);
		Patch.ifPresent(request.note(), batch::changeNote);
		batches.findByParentBatchIdOrderByIdAsc(id).forEach(group -> group.copyDeliveryInfo(batch));
	}

	/** Alim bilgisi yalnizca teslimata girilir; istek bilginin tamamidir. Fiyat verildiyse KDV orani zorunlu. */
	@Transactional
	void purchase(long id, UpdatePurchaseRequest request) {
		ProductionBatch batch = find(id);
		if (batch.isGroup()) {
			throw new BusinessRuleException("'" + batch.getBatchCode() + "' bir teslimatın grubu; alım fiyatı "
				+ "teslimata girilir.");
		}
		ValidationErrors errors = new ValidationErrors();
		if (request.pricePerKg() != null && request.vatRate() == null) {
			errors.add("vat_rate", MessageKeys.REQUIRED);
		}
		errors.throwIfAny();
		batch.changePurchase(request.supplyChannel(), request.pricePerKg(), request.vatRate(),
			request.transportCost(), request.priceNote());
	}

	private static boolean touchesDeliveryInfo(UpdateProductionBatchRequest request) {
		return request.supplierId() != null || request.supplierFieldId() != null || request.receivedAt() != null
			|| request.truckPlate() != null || request.weighingSlipNo() != null || request.quantityKg() != null;
	}

	/**
	 * Yalnizca hic baslamamis parti silinir (proses, materyal ya da stok hareketi varsa 422). Teslimatin islenmemis
	 * kantar tartimi baslamis sayilmaz: geri alinir, zeytini silinir. Grup baslamamissa silinir, payi teslimata doner.
	 */
	@Transactional
	void delete(long id) {
		ProductionBatch batch = find(id);
		if (batch.isOnRoad()) {
			throw new BusinessRuleException("'" + batch.getBatchCode() + "' partisi yolda; toplama seferinden çıkarın ya da "
				+ "seferi iptal edin.");
		}
		if (batch.isGroup()) {
			groups.dissolve(batch);
			return;
		}
		if (batches.countByParentBatchId(id) == 0) {
			lifecycle.undoOriginWeighing(id);
		}
		DeletionGuard.of("'" + batch.getBatchCode() + "' partisi")
			.usedBy("başlamış proses", processes.countByProductionBatchIdAndStatusNot(id, ProcessStatus.WAITING))
			.usedBy("grup", batches.countByParentBatchId(id))
			.usedBy("materyal", queries.materialCount(id))
			.usedBy("stok hareketi", queries.movementCount(id))
			.check("Başlamış bir parti silinmez; iptal etmek için durumunu cancelled yapın.");
		batches.delete(batch);
	}

	private ProductionBatch find(long id) {
		return batches.findById(id).orElseThrow(() -> new ModelNotFoundException("ProductionBatch", id));
	}

	// ---- dogrulama --------------------------------------------------------

	private void checkInputTypes(ValidationErrors errors, String path, List<Long> ids) {
		String field = path + INPUT_TYPES;
		for (int i = 0; i < ids.size(); i++) {
			if (ids.get(i) == null) {
				errors.add(field + "." + i, MessageKeys.REQUIRED);
			}
		}
		errors.distinct(field, null, ids);
		Set<Long> existing = new LinkedHashSet<>(queries.existingProductTypes(ValidationErrors.present(ids)));
		// Tekrar eden id ayrica "gecersiz" sayilmaz
		ids.stream().filter(id -> id != null && ids.indexOf(id) != ids.lastIndexOf(id)).forEach(existing::add);
		errors.exists(field, null, ids, existing);
	}

	private void checkSupplier(ValidationErrors errors, String path, Long supplierId, Long fieldId) {
		if (supplierId != null && !queries.supplierExists(supplierId)) {
			errors.add(path + "supplier_id", MessageKeys.EXISTS);
		}
		if (fieldId != null && !queries.fieldExists(fieldId)) {
			errors.add(path + "supplier_field_id", MessageKeys.EXISTS);
		}
	}

	private static Long value(Patch<Long> patch) {
		return patch == null ? null : patch.value();
	}

	private static LocalDateTime date(ValidationErrors errors, String field, String text) {
		if (text == null) {
			return null;
		}
		Optional<LocalDateTime> parsed = IsoDateTimeDeserializer.parse(text);
		if (parsed.isEmpty()) {
			errors.add(field, MessageKeys.DATE);
			return null;
		}
		return parsed.get().withNano(0);
	}

	private static Patch<LocalDateTime> patchDate(ValidationErrors errors, String field, Patch<String> raw) {
		return raw == null ? null : new Patch<>(date(errors, field, raw.value()));
	}

	// ---- kurallar ----------------------------------------------------------

	/** Hat girdiyi kategoriyle (her zaman) ve istege bagli cesitle sinirlar. */
	private void assertInputProductsAllowed(long lineId, List<ProductType> inputTypes) {
		Map<Long, List<Long>> allowed = new LinkedHashMap<>();
		for (LineProductRow row : queries.lineInputs(List.of(lineId))) {
			List<Long> types = allowed.computeIfAbsent(row.productionProductId(), k -> new ArrayList<>());
			if (row.productionProductTypeId() != null) {
				types.add(row.productionProductTypeId());
			}
		}
		for (ProductType type : inputTypes) {
			if (!allowed.containsKey(type.productionProductId())) {
				throw new BusinessRuleException("Seçilen giriş ürün tipi (" + type.name() + ") bu production line için uygun değil.");
			}
			List<Long> types = allowed.get(type.productionProductId());
			if (!types.isEmpty() && !types.contains(type.id())) {
				List<String> names = queries.productTypes(types).values().stream().map(ProductType::name).toList();
				throw new BusinessRuleException("Bu üretim hattı yalnızca " + String.join(", ", names) + " kabul ediyor; "
					+ type.name() + " ile parti açılamaz.");
			}
		}
	}

	/** Girdilerin ortak "type" degeri (kirpilmis; null ile bos metin ayni sayilir). */
	private static String sharedInputType(List<ProductType> inputTypes) {
		Set<String> types = new LinkedHashSet<>();
		for (ProductType t : inputTypes) {
			types.add(t.type() == null ? "" : t.type().strip());
		}
		if (types.size() > 1) {
			throw new BusinessRuleException("Farklı type değerine sahip giriş ürün tipleri aynı partide şu an desteklenmiyor.");
		}
		String first = inputTypes.getFirst().type();
		return first == null ? null : first.strip();
	}

	/** Hattin ciktilari (id sirasiyla): cesit kilitliyse o, degilse girdinin cesidi, yoksa cesitsiz tip. */
	private List<ProductType> outputTypesForLine(long lineId, String resolvedType) {
		List<LineProductRow> rows = new ArrayList<>(queries.lineOutputs(List.of(lineId)));
		rows.sort(Comparator.comparingLong(LineProductRow::id));
		List<ProductType> out = new ArrayList<>();
		for (LineProductRow row : rows) {
			if (row.productionProductTypeId() != null) {
				out.add(queries.productType(row.productionProductTypeId()).orElseThrow(
					() -> new ModelNotFoundException("ProductionProductType", row.productionProductTypeId())));
				continue;
			}
			out.add(outputType(row.productionProductId(), resolvedType));
		}
		return out;
	}

	private ProductType outputType(long productId, String resolvedType) {
		Optional<ProductType> matched = resolvedType == null || resolvedType.isEmpty() ? Optional.empty()
			: queries.productTypeOf(productId, resolvedType);
		return matched.or(() -> queries.untypedProductTypeOf(productId)).orElseThrow(() -> new BusinessRuleException(
			queries.productName(productId).filter(n -> !n.isEmpty()).orElse("çıkış ürün tipi")
				+ " için uygun productionProductType bulunamadı."));
	}

	private void assertFieldBelongsToSupplier(Long supplierId, Long fieldId) {
		if (fieldId == null) {
			return;
		}
		if (supplierId == null) {
			throw new BusinessRuleException("Tarla seçildiyse tedarikçi de seçilmelidir.");
		}
		if (!supplierId.equals(queries.fieldOwner(fieldId).orElse(null))) {
			throw new BusinessRuleException("Seçilen tarla bu tedarikçiye ait değil.");
		}
	}

}
