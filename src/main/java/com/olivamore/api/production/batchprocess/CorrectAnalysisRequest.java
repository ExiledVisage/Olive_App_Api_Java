package com.olivamore.api.production.batchprocess;

import jakarta.validation.constraints.NotEmpty;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * Biten analizde deger duzeltme ya da eksik girme: her satir {@code attribute_key} (ya da tanim id) ve {@code value}.
 *
 * @param note neden degistigi; asamanin gecmisine yazilir
 */
public record CorrectAnalysisRequest(@NotEmpty List<JsonNode> attributes, String note) {
}
