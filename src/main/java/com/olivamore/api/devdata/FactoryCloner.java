package com.olivamore.api.devdata;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Iki fabrikali demo sirketinde ikinci fabrikanin tanimlari (docs/MULTI_TENANCY.md): ilk fabrikanin hatlari,
 * asamalari, makineleri, tanklari, depolari ve kalite dokumanlari ayni haliyle yeni fabrikaya kopyalanir. Kopyanin
 * id'si ve kopyalanan tablolara giden yabanci anahtarlar {@code 1000 x fabrika sirasi} kaydirilir (tanim verisinin
 * id'leri 1000'den kucuk). Tablolarin sahibi olarak, sirketin semasinda calisir.
 */
final class FactoryCloner {

	static final long OFFSET = 1000;

	/** Ebeveynler once. */
	private static final List<String> TABLES = List.of(
		"production_lines", "production_line_input_production_products",
		"production_line_output_production_products", "production_stages", "production_stage_extensions",
		"production_stage_extension_values", "production_stage_extension_input_production_products",
		"production_stage_extension_output_production_products", "machine_types", "machine_type_fields", "machines",
		"machine_parts", "storage_units", "storage_unit_allowed_production_products",
		"storage_unit_allowed_production_product_types", "storage_unit_attribute_rules", "finished_product_storages",
		"finished_product_storage_slots", "quality_documents");

	private final JdbcTemplate jdbc;

	FactoryCloner(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param factory yeni fabrikanin id'si (2, 3...) */
	void cloneInto(long factory) {
		long offset = OFFSET * (factory - 1);
		Map<String, Map<String, String>> foreignKeys = foreignKeys();
		Set<String> cloned = Set.copyOf(TABLES);
		for (String table : TABLES) {
			List<String> columns = jdbc.queryForList("""
				select column_name from information_schema.columns
				where table_schema = current_schema() and table_name = ? order by ordinal_position
				""", String.class, table);
			List<String> values = new ArrayList<>();
			for (String column : columns) {
				String target = foreignKeys.getOrDefault(table, Map.of()).get(column);
				if (column.equals("id") || target != null && cloned.contains(target)) {
					values.add(column + " + " + offset);
				} else if (column.equals("factory_id")) {
					values.add(Long.toString(factory));
				} else {
					values.add(column);
				}
			}
			jdbc.update("insert into " + table + " (" + String.join(", ", columns) + ") select "
				+ String.join(", ", values) + " from " + table + " where factory_id = 1");
		}
	}

	/** Tablo -> kolon -> basvurdugu tablo (tek kolonlu yabanci anahtarlar). */
	private Map<String, Map<String, String>> foreignKeys() {
		Map<String, Map<String, String>> keys = new HashMap<>();
		jdbc.query("""
			select c.conrelid::regclass::text as source, a.attname as source_column,
				c.confrelid::regclass::text as target
			from pg_constraint c
			join pg_attribute a on a.attrelid = c.conrelid and a.attnum = c.conkey[1]
			where c.contype = 'f' and cardinality(c.conkey) = 1
				and c.connamespace = current_schema()::regnamespace
			""", rs -> {
			keys.computeIfAbsent(bare(rs.getString("source")), t -> new HashMap<>())
				.put(rs.getString("source_column"), bare(rs.getString("target")));
		});
		return keys;
	}

	/** {@code regclass} metni sema adiyla gelebilir. */
	private static String bare(String table) {
		int dot = table.lastIndexOf('.');
		return dot < 0 ? table : table.substring(dot + 1);
	}

}
