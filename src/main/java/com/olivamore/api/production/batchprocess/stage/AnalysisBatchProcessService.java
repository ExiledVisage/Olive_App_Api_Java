package com.olivamore.api.production.batchprocess.stage;

import com.olivamore.api.inventory.StockOperations;
import com.olivamore.api.inventory.StockOperations.AttributeValue;
import com.olivamore.api.product.OliveOilGrade;
import com.olivamore.api.production.batchprocess.stage.StageQueries.AttributeDefinition;
import com.olivamore.api.production.batchprocess.stage.StageQueries.Extension;
import com.olivamore.api.production.batchprocess.stage.StageQueries.Material;
import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Materyalin attribute degerleri (tanim icin satir varsa degisir, yoksa eklenir). Zeytinyaginda yag sinifi elle
 * verilmediyse guncel degerlerden hesaplanip yazilir (docs/QUALITY.md 1); bos sinif "hesapla" demektir.
 */
@Service
class AnalysisBatchProcessService extends StageBatchProcessService {

	private static final String OLIVE_OIL = "olive_oil";

	private static final List<String> TYPED_VALUES = List.of("value_boolean", "value_integer", "value_decimal", "value_text",
		"value_json");

	AnalysisBatchProcessService(StageQueries queries, StockOperations stock) {
		super(queries, stock);
	}

	void analysis(StageProcess process, List<Extension> extensions, OperationData data) {
		Extension extension = require(extensions, "analysis", "Analysis extension bulunamadı.");
		Material material = material(process, extension, data);
		List<OperationData> attributes = data.items("attributes");
		if (attributes.isEmpty()) {
			throw new BusinessRuleException("Analysis işlemi için attributes zorunludur.");
		}
		long productId = queries.productType(material.productionProductTypeId()).orElseThrow().productionProductId();
		Long classMapping = queries.definitionByKey(productId, OliveOilGrade.CLASS_KEY).map(AttributeDefinition::id)
			.orElse(null);
		boolean manualClass = false;
		for (OperationData attribute : attributes) {
			AttributeDefinition definition = definition(productId, attribute);
			AttributeValue value = value(definition, attribute);
			if (definition.id().equals(classMapping)) {
				if (value.valueText() == null || value.valueText().isBlank()) {
					continue;
				}
				manualClass = true;
			}
			stock.recordAttribute(material.id(), definition.id(), value);
		}
		if (classMapping != null && !manualClass && OLIVE_OIL.equals(queries.productKey(productId).orElse(null))) {
			OliveOilGrade.Grade grade = OliveOilGrade.of(queries.decimalAttributes(material.id())).grade();
			if (grade != null) {
				stock.recordAttribute(material.id(), classMapping, new AttributeValue(null, null, null, grade.key(), null));
			}
		}
	}

	/**
	 * Biten analizde deger duzeltme ya da eksik girme. Analiz edilen materyal (asamanin verisindeki ya da partide bu
	 * olcumlerden birine sahip ilk materyal) ve ayni urunden bolunen parcalari guncellenir; zeytinyaginda sinif elle
	 * verilmediyse yeniden hesaplanir. Doner: duzeltilmis degerleri iceren asama verisi.
	 */
	JsonNode correct(StageProcess process, List<Extension> extensions, JsonNode stored, List<OperationData> attributes) {
		Extension extension = require(extensions, "analysis", "Analysis extension bulunamadı.");
		OperationData data = new OperationData(stored);
		List<OperationData> submitted = data.items("attributes");
		Material material = analyzedMaterial(process, extension, data, submitted);
		long productId = queries.productType(material.productionProductTypeId()).orElseThrow().productionProductId();
		List<Long> lineage = queries.sameProductLineage(material.id());
		ObjectNode out = stored instanceof ObjectNode object ? object.deepCopy() : JsonNodeFactory.instance.objectNode();
		ArrayNode rows = out.withArray("attributes");
		for (OperationData attribute : attributes) {
			AttributeDefinition definition = definition(productId, attribute);
			AttributeValue value = value(definition, attribute);
			for (long id : lineage) {
				stock.recordAttribute(id, definition.id(), value);
			}
			replaceRow(rows, productId, definition, attribute);
		}
		Long classMapping = queries.definitionByKey(productId, OliveOilGrade.CLASS_KEY).map(AttributeDefinition::id)
			.orElse(null);
		boolean manualClass = submitted.stream().anyMatch(a -> {
			AttributeDefinition d = definitionOrNull(productId, a);
			return d != null && d.id().equals(classMapping) && a.isTruthy("value");
		});
		if (classMapping != null && !manualClass && OLIVE_OIL.equals(queries.productKey(productId).orElse(null))) {
			OliveOilGrade.Grade grade = OliveOilGrade.of(queries.decimalAttributes(material.id())).grade();
			if (grade != null) {
				for (long id : lineage) {
					stock.recordAttribute(id, classMapping, new AttributeValue(null, null, null, grade.key(), null));
				}
			}
		}
		return out;
	}

	private Material analyzedMaterial(StageProcess process, Extension extension, OperationData data,
		List<OperationData> submitted) {
		Long selected = data.id("material_id");
		if (selected != null) {
			return queries.material(selected).orElseThrow(() -> new ModelNotFoundException("Material", selected));
		}
		List<Long> mappings = new ArrayList<>();
		for (Long productId : extension.inputProductIds()) {
			for (OperationData attribute : submitted) {
				AttributeDefinition definition = definitionOrNull(productId, attribute);
				if (definition != null) {
					mappings.add(definition.id());
				}
			}
		}
		long id = queries.firstMaterialWithAttributes(process.productionBatchId(), extension.inputProductIds(), mappings)
			.orElseThrow(() -> new BusinessRuleException("Analiz edilen materyal bulunamadı."));
		return queries.material(id).orElseThrow(() -> new ModelNotFoundException("Material", id));
	}

	/** Ayni olcumun satiri varsa yenisiyle degisir, yoksa eklenir. */
	private void replaceRow(ArrayNode rows, long productId, AttributeDefinition definition, OperationData attribute) {
		for (int i = 0; i < rows.size(); i++) {
			AttributeDefinition existing = definitionOrNull(productId, new OperationData(rows.get(i)));
			if (existing != null && existing.id().equals(definition.id())) {
				rows.remove(i);
				break;
			}
		}
		rows.add(attribute.root().deepCopy());
	}

	private AttributeDefinition definitionOrNull(long productId, OperationData attribute) {
		try {
			return definition(productId, attribute);
		}
		catch (BusinessRuleException | ModelNotFoundException e) {
			return null;
		}
	}

	private Material material(StageProcess process, Extension extension, OperationData data) {
		Long selected = data.id("material_id");
		if (selected != null) {
			Material material = queries.material(selected)
				.orElseThrow(() -> new ModelNotFoundException("Material", selected));
			if (!Objects.equals(material.productionBatchId(), process.productionBatchId())) {
				throw new BusinessRuleException("Seçilen material bu batch’e ait değil.");
			}
			return material;
		}
		List<Material> materials = candidateMaterials(process, extension.inputProductIds());
		if (materials.isEmpty()) {
			throw new BusinessRuleException("Analysis için uygun material bulunamadı.");
		}
		if (materials.size() > 1) {
			throw new BusinessRuleException("Birden fazla uygun material bulundu. material_id gönderilmelidir.");
		}
		return materials.getFirst();
	}

	private AttributeDefinition definition(long productId, OperationData attribute) {
		Long id = attribute.id("production_product_attribute_definition_id");
		if (id != null) {
			return queries.definition(productId, id)
				.orElseThrow(() -> new ModelNotFoundException("ProductionProductAttributeDefinition", id));
		}
		if (attribute.isTruthy("attribute_key")) {
			var found = queries.definitionByKey(productId, attribute.text("attribute_key"));
			if (found.isPresent()) {
				return found.get();
			}
		}
		throw new BusinessRuleException("Attribute definition çözümlenemedi.");
	}

	/** Tek {@code value} verilip value_* verilmediyse tanimin veri tipine gore; degilse value_* oldugu gibi. */
	private AttributeValue value(AttributeDefinition definition, OperationData attribute) {
		boolean typed = TYPED_VALUES.stream().anyMatch(attribute::has);
		if (!typed && attribute.has("value")) {
			return singleValue(definition, attribute.value("value"));
		}
		JsonNode valueInteger = attribute.value("value_integer");
		JsonNode valueBoolean = attribute.value("value_boolean");
		return new AttributeValue(valueBoolean == null ? null : valueBoolean.booleanValue(),
			OperationData.integer(valueInteger), OperationData.decimal(attribute.value("value_decimal")),
			attribute.text("value_text"), attribute.value("value_json"));
	}

	private AttributeValue singleValue(AttributeDefinition definition, JsonNode value) {
		String dataType = queries.attributeDataType(definition.attributeDefinitionId()).orElse("");
		return switch (dataType) {
			case "boolean" -> new AttributeValue(booleanValue(value), null, null, null, null);
			case "integer" -> new AttributeValue(null, integerValue(value), null, null, null);
			case "decimal" -> new AttributeValue(null, null, numberOrZero(value), null, null);
			case "string", "text" -> new AttributeValue(null, null, null, textValue(value), null);
			case "json" -> new AttributeValue(null, null, null, null, value);
			default -> throw new BusinessRuleException("Desteklenmeyen attribute data_type değeri: '" + dataType + "'.");
		};
	}

	/** Yalnizca JSON true/false; "hayir" gibi bir metin sessizce "evet" kaydedilmez. */
	static boolean booleanValue(JsonNode value) {
		if (value == null || !value.isBoolean()) {
			throw new BusinessRuleException("Attribute değeri true ya da false olmalıdır.");
		}
		return value.booleanValue();
	}

	private static BigDecimal numberOrZero(JsonNode value) {
		BigDecimal number = OperationData.decimal(value);
		return number == null ? BigDecimal.ZERO : number;
	}

	/** Metinse sayisal degeri, ondalikliysa tam kismi; sayi degilse sifir. */
	private static long integerValue(JsonNode value) {
		return numberOrZero(value).longValue();
	}

	/** Dizi metne cevrilemez; sayi sondaki sifirlar olmadan yazilir. */
	static String textValue(JsonNode value) {
		if (value == null) {
			return "";
		}
		if (value.isContainer()) {
			throw new BusinessRuleException("Attribute metin değeri dizi olamaz.");
		}
		if (value.isNumber()) {
			return plain(value.decimalValue());
		}
		if (value.isBoolean()) {
			return value.booleanValue() ? "1" : "";
		}
		return value.asString();
	}

}
