package com.olivamore.api.inventory;

import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;

/**
 * Materyalin bir ozelligi; tanim {@code production_product_attribute_definitions}. Sevkiyat satirina kopyalanir: alan
 * fabrika gonderenin materyalini goremez.
 *
 * @param label ve {@code unit} yalniz gostermek icin; yazarken bakilmaz
 */
public record MaterialAttribute(Long definitionId, String label, String unit, Boolean valueBoolean, Long valueInteger,
	BigDecimal valueDecimal, String valueText, JsonNode valueJson) {
}
