package com.olivamore.api.production.batch;

import com.olivamore.api.finishedproduct.RunOriginDirectory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Izlenebilirlik sayfasi icin teslimatlar: gruplar teslimatina cikar; tedarikci, tarla ve girdi cesitleri. */
@Component
class RunOriginReadModel implements RunOriginDirectory {

	private final ProductionBatchRepository batches;
	private final BatchQueries queries;
	private final SupplierDeliveryReadModel deliveries;
	private final JdbcClient jdbc;

	RunOriginReadModel(ProductionBatchRepository batches, BatchQueries queries, SupplierDeliveryReadModel deliveries,
		JdbcClient jdbc) {
		this.batches = batches;
		this.queries = queries;
		this.deliveries = deliveries;
		this.jdbc = jdbc;
	}

	@Override
	public List<String> completedStages(Collection<Long> batchIds) {
		List<Long> ids = batchIds.stream().filter(Objects::nonNull).distinct().toList();
		return ids.isEmpty() ? List.of() : jdbc.sql("""
			select s.name from batch_processes p join production_stages s on s.id = p.production_stage_id
			where p.completed_at is not null and s.name is not null and p.production_batch_id in (
				select id from production_batches where id in (:ids)
				union select parent_batch_id from production_batches where id in (:ids) and parent_batch_id is not null)
			group by s.name order by min(s.stage_order), s.name
			""").param("ids", ids).query(String.class).list();
	}

	@Override
	public List<Delivery> deliveries(Collection<Long> batchIds) {
		List<Long> ids = batchIds.stream().filter(Objects::nonNull).distinct().toList();
		if (ids.isEmpty()) {
			return List.of();
		}
		List<Long> deliveryIds = batches.findAllById(ids).stream()
			.map(b -> b.isGroup() ? b.getParentBatchId() : b.getId()).distinct().toList();
		List<ProductionBatch> rows = batches.findAllById(deliveryIds).stream()
			.sorted(Comparator.comparing(ProductionBatch::getReceivedAt, Comparator.nullsLast(Comparator.naturalOrder()))
				.thenComparing(ProductionBatch::getId))
			.toList();
		Map<Long, BatchQueries.Supplier> suppliers = queries.suppliers(rows.stream()
			.map(ProductionBatch::getSupplierId).filter(Objects::nonNull).distinct().toList());
		Map<Long, BatchQueries.SupplierField> fields = queries.supplierFields(rows.stream()
			.map(ProductionBatch::getSupplierFieldId).filter(Objects::nonNull).distinct().toList());
		Map<Long, List<String>> cultivars = deliveries.inputProductNames(deliveryIds);
		return rows.stream().map(b -> {
			BatchQueries.Supplier supplier = suppliers.get(b.getSupplierId());
			BatchQueries.SupplierField field = fields.get(b.getSupplierFieldId());
			return new Delivery(b.getId(), b.getBatchCode(), b.getReceivedAt(),
				supplier == null ? null : supplier.name(), field == null ? null : field.code(),
				field == null ? null : field.location(), cultivars.getOrDefault(b.getId(), List.of()));
		}).toList();
	}

}
