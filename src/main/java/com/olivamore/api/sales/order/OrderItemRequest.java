package com.olivamore.api.sales.order;

import com.olivamore.api.shared.validation.MessageKeys;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

record OrderItemRequest(
	/** Verilmezse hazir urun. */
	ItemKind kind,

	Long finishedProductId,
	Long productionProductTypeId,
	Long packagingItemId,

	@NotNull(message = MessageKeys.REQUIRED)
	@DecimalMin(value = "1", message = MessageKeys.MIN)
	@Digits(integer = 9, fraction = 3, message = MessageKeys.NUMERIC)
	BigDecimal quantity,

	/** KDV dahil birim fiyat; verilmezse urunun liste fiyati. */
	@DecimalMin(value = "0", message = MessageKeys.MIN)
	@Digits(integer = 10, fraction = 2, message = MessageKeys.NUMERIC)
	BigDecimal unitPrice,

	/** KDV yuzdesi; hazir urunde urununki kullanilir, oburlerinde satissa zorunlu. */
	Integer vatRate) {

	OrderItemRequest {
		kind = kind == null ? ItemKind.PRODUCT : kind;
	}

	/** Turune gore urunun, urun tipinin ya da ambalaj kaleminin id'si. */
	Long targetId() {
		return switch (kind) {
			case PRODUCT -> finishedProductId;
			case BULK -> productionProductTypeId;
			case PACKAGING -> packagingItemId;
		};
	}

	String targetField() {
		return switch (kind) {
			case PRODUCT -> "finished_product_id";
			case BULK -> "production_product_type_id";
			case PACKAGING -> "packaging_item_id";
		};
	}

	boolean wholeQuantity() {
		return quantity.stripTrailingZeros().scale() <= 0;
	}

}
