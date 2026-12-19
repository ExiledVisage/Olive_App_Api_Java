package com.olivamore.api.shipment;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/** Secili fabrikada gonderilebilecekler: tanktaki ve partideki materyal, raftaki urun, ambalaj lotu. */
@Component
class ShipmentSources {

	static final String BULK = "bulk";
	static final String PRODUCT = "product";
	static final String PACKAGING = "packaging";
	static final String OTHER = "other";
	static final List<String> KINDS = List.of(BULK, PRODUCT, PACKAGING, OTHER);
	static final List<String> STOCKED = List.of(BULK, PRODUCT, PACKAGING);

	/** @param place {@code tank|batch|shelf|lot} @param kgPerUnit birimin agirligi; bilinmiyorsa bos (adetli urun, yogunlugu girilmemis tur) */
	record Source(String kind, Long materialId, Long finishedProductId, Long slotId, Long packagingLotId,
		Long productionProductTypeId, Long packagingItemId, String description, String place, String sourceLabel,
		BigDecimal available, String unit, BigDecimal kgPerUnit) {

		boolean matches(ShipmentRequest.Line line) {
			return switch (kind) {
				case BULK -> materialId.equals(line.materialId());
				case PRODUCT -> finishedProductId.equals(line.finishedProductId()) && slotId.equals(line.slotId());
				default -> packagingLotId.equals(line.packagingLotId());
			};
		}
	}

	/**
	 * Son tanktaki ve partideki ciktilar. Gorunmeyenler: on dinlendirme tanki (cikisi Boşalt), birden fazla tipin
	 * karistigi tank (icinden tek tip cekilemez), partinin girdisi (islenmemis zeytin).
	 */
	private static final String BULK_SQL = """
		select 'bulk' as kind, m.id as material_id, null::bigint as finished_product_id, null::bigint as slot_id,
			null::bigint as packaging_lot_id, t.id as production_product_type_id,
			null::bigint as packaging_item_id, t.name as description,
			case when u.id is not null then 'tank' else 'batch' end as place,
			case when u.id is not null then 'Tank ' || u.code else 'Parti ' || b.batch_code end as source_label,
			m.quantity as available, m.unit,
			case when m.unit = 'KG' then 1 else t.density_kg_per_litre end as kg_per_unit
		from materials m
		join production_product_types t on t.id = m.production_product_type_id
		left join storage_units u on m.current_location_type = 'storage_unit' and u.id = m.current_location_id
		left join production_batches b on m.current_location_type = 'production_batch' and b.id = m.current_location_id
		where m.status = 'active' and m.quantity > 0 and (
			(u.kind = 'final' and not exists (select 1 from materials o where o.id <> m.id and o.status = 'active'
				and o.current_location_type = 'storage_unit' and o.current_location_id = u.id))
			or (b.id is not null and not exists (
				select 1 from production_batch_input_production_product_types i
				where i.production_batch_id = b.id and i.production_product_type_id = m.production_product_type_id)))
		order by u.code nulls last, b.batch_code, t.name, m.id
		""";

	private static final String PRODUCT_SQL = """
		select 'product' as kind, null::bigint as material_id, p.id as finished_product_id, s.id as slot_id,
			null::bigint as packaging_lot_id, null::bigint as production_product_type_id,
			null::bigint as packaging_item_id, p.name as description, 'shelf' as place,
			d.name || coalesce(' · ' || s.name, '') as source_label, k.quantity::numeric as available,
			'ADET' as unit, null::numeric as kg_per_unit
		from finished_product_storage_slot_stocks k
		join finished_product_storage_slots s on s.id = k.finished_product_storage_slot_id
		join finished_product_storages d on d.id = s.finished_product_storage_id
		join finished_products p on p.id = k.finished_product_id
		where k.quantity > 0
		order by p.name, d.name, s.name, s.id
		""";

	private static final String PACKAGING_SQL = """
		select 'packaging' as kind, null::bigint as material_id, null::bigint as finished_product_id,
			null::bigint as slot_id, l.id as packaging_lot_id, null::bigint as production_product_type_id,
			i.id as packaging_item_id, i.name as description, 'lot' as place,
			'Lot ' || l.lot_code as source_label, l.quantity_remaining::numeric as available, 'ADET' as unit,
			null::numeric as kg_per_unit
		from packaging_lots l
		join packaging_items i on i.id = l.packaging_item_id
		where l.status = 'active' and l.quantity_remaining > 0
		order by i.name, l.received_at, l.id
		""";

	private final JdbcClient jdbc;

	ShipmentSources(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	List<Source> of(String kind) {
		return switch (kind) {
			case BULK -> query(BULK_SQL);
			case PRODUCT -> query(PRODUCT_SQL);
			case PACKAGING -> query(PACKAGING_SQL);
			default -> List.of();
		};
	}

	private List<Source> query(String sql) {
		return jdbc.sql(sql).query(Source.class).list();
	}

}
