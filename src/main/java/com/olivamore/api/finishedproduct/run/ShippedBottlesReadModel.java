package com.olivamore.api.finishedproduct.run;

import com.olivamore.api.finishedproduct.ShippedBottles;
import com.olivamore.api.inventory.MaterialDirectory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** Raf hareketlerinde cikistan geriye yurur; geri cagirmanin ileri yuruyusunun tersi. */
@Component
class ShippedBottlesReadModel implements ShippedBottles {

	private record Move(long id, long slotId, long productId, String movementType, long quantity, UUID transferReference,
		Long orderId, Long shipmentLineId, Long runId) {

		boolean entry() {
			return switch (movementType) {
				case "stock_in", "transfer_in", "order_return", "shipment_in" -> true;
				default -> false;
			};
		}
	}

	private record Run(long id, LocalDateTime filledAt) {
	}

	private static final String SELECT = """
		select id, finished_product_storage_slot_id as slot_id, finished_product_id as product_id, movement_type, quantity,
			transfer_reference, order_id, shipment_line_id, finished_product_run_id as run_id
		from finished_product_stock_movements
		""";

	private final JdbcClient jdbc;
	private final RunQueries queries;
	private final MaterialDirectory materials;

	ShippedBottlesReadModel(JdbcClient jdbc, RunQueries queries, MaterialDirectory materials) {
		this.jdbc = jdbc;
		this.queries = queries;
		this.materials = materials;
	}

	@Override
	public List<Filling> ofShipmentLine(long shipmentLineId) {
		return fillings(departures(shipmentLineId));
	}

	@Override
	public List<Filling> ofOrder(long orderId, long productId) {
		return fillings(picks(orderId, productId));
	}

	private List<Filling> fillings(List<Move> exits) {
		Set<Long> runIds = runsBehind(exits);
		if (runIds.isEmpty()) {
			return List.of();
		}
		return jdbc.sql("""
			select id, coalesce(completed_at, started_at) as filled_at from finished_product_runs
			where id in (:ids) order by coalesce(completed_at, started_at) nulls last, id
			""").param("ids", runIds).query(Run.class).list().stream().map(run -> {
				List<Long> sources = queries.materialDisplays(List.of(run.id())).stream()
					.map(RunQueries.MaterialDisplay::sourceMaterialId).toList();
				List<Value> values = queries.valueDisplays(List.of(run.id())).stream()
					.map(v -> new Value(v.attributeLabel(), v.actualValue() != null ? v.actualValue() : v.estimatedValue()))
					.filter(v -> v.value() != null).toList();
				return new Filling(run.id(), run.filledAt(), values, materials.originBatchIds(run.id(), sources));
			}).toList();
	}

	private Set<Long> runsBehind(List<Move> exits) {
		Set<Long> runs = new TreeSet<>();
		Set<Long> visited = new HashSet<>();
		Deque<Move> queue = new ArrayDeque<>(exits);
		while (!queue.isEmpty()) {
			Move exit = queue.poll();
			if (!visited.add(exit.id())) {
				continue;
			}
			for (Move entry : entriesBefore(exit)) {
				switch (entry.movementType()) {
					case "stock_in" -> {
						if (entry.runId() != null) {
							runs.add(entry.runId());
						}
					}
					case "transfer_in" -> queue.addAll(entry.transferReference() == null ? List.of() : jdbc.sql(SELECT
							+ " where transfer_reference = :ref and movement_type = 'transfer_out' and finished_product_id = :product")
						.param("ref", entry.transferReference()).param("product", entry.productId()).query(Move.class).list());
					case "shipment_in" -> queue.addAll(departures(entry.shipmentLineId()));
					case "order_return" -> {
						if (entry.orderId() != null) {
							queue.addAll(picks(entry.orderId(), entry.productId()));
						}
					}
					default -> {
					}
				}
			}
		}
		return runs;
	}

	/** Rafin son bosalmasindan bu cikisa kadar girenler. */
	private List<Move> entriesBefore(Move exit) {
		List<Move> entries = new ArrayList<>();
		long balance = 0;
		for (Move move : jdbc.sql(SELECT + " where finished_product_storage_slot_id = :slot and finished_product_id = :product"
			+ " order by moved_at, id").param("slot", exit.slotId()).param("product", exit.productId()).query(Move.class).list()) {
			if (move.id() == exit.id()) {
				break;
			}
			balance += move.entry() ? move.quantity() : -move.quantity();
			if (balance <= 0) {
				balance = 0;
				entries.clear();
			} else if (move.entry()) {
				entries.add(move);
			}
		}
		return entries;
	}

	private List<Move> departures(Long shipmentLineId) {
		return jdbc.sql(SELECT + " where shipment_line_id = :line and movement_type = 'shipment_out' order by id")
			.param("line", shipmentLineId).query(Move.class).list();
	}

	private List<Move> picks(long orderId, long productId) {
		return jdbc.sql(SELECT + " where order_id = :order and finished_product_id = :product"
			+ " and movement_type = 'order_pick' order by id").param("order", orderId).param("product", productId)
			.query(Move.class).list();
	}

}
