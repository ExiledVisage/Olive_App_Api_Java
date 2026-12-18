package com.olivamore.api.sales.order;

import com.olivamore.api.sales.order.OrderStockQueries.ProductRow;
import com.olivamore.api.shared.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Entity
@Table(name = "order_items")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class OrderItem extends AuditedEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false)
	private Long orderId;

	@Column(nullable = false)
	@Convert(converter = ItemKind.KindConverter.class)
	private ItemKind kind;

	/** Yalniz hazir urunde. */
	private Long finishedProductId;

	/** Yalniz dokmede. */
	private Long productionProductTypeId;

	/** Yalniz ambalajda. */
	private Long packagingItemId;

	@Column(nullable = false)
	private BigDecimal quantity;

	@Column(nullable = false)
	private String unit;

	/** Yola cikan sevkiyatlarin toplami (docs/FACTORY_NETWORK.md 5b). */
	@Column(nullable = false)
	private BigDecimal shippedQuantity = BigDecimal.ZERO;

	/** KDV dahil birim fiyat; bos: faturada urunun liste fiyati (docs/INVOICES.md). */
	private BigDecimal unitPrice;

	/** Kalem yazilirken urunden alinan KDV yuzdesi. */
	@Column(nullable = false)
	private int vatRate;

	/** Fiyat verilmezse urunun o anki liste fiyati. */
	OrderItem(long orderId, OrderItemRequest request, ProductRow product, boolean sale) {
		this(orderId, request, "ADET", product.vatRate());
		unitPrice = !sale ? null : request.unitPrice() != null ? request.unitPrice() : product.salePrice();
	}

	/** Dokme ve ambalaj: liste fiyati yok. Bedelsizde KDV orani kullanilmaz. */
	OrderItem(long orderId, OrderItemRequest request, String unit, boolean sale) {
		this(orderId, request, unit, sale ? request.vatRate() : 0);
		unitPrice = sale ? request.unitPrice() : null;
	}

	private OrderItem(long orderId, OrderItemRequest request, String unit, int vatRate) {
		this.orderId = orderId;
		kind = request.kind();
		finishedProductId = kind == ItemKind.PRODUCT ? request.finishedProductId() : null;
		productionProductTypeId = kind == ItemKind.BULK ? request.productionProductTypeId() : null;
		packagingItemId = kind == ItemKind.PACKAGING ? request.packagingItemId() : null;
		quantity = request.quantity();
		this.unit = unit;
		this.vatRate = vatRate;
	}

	BigDecimal remaining() {
		return quantity.subtract(shippedQuantity);
	}

	void ship(BigDecimal shipped) {
		shippedQuantity = shippedQuantity.add(shipped);
	}

	boolean isProduct() {
		return kind == ItemKind.PRODUCT;
	}

	/** Hazir urunde adet hep tam sayidir. */
	int pieces() {
		return quantity.intValueExact();
	}

	/** KDV dahil kalem tutari; fiyat yoksa bos. */
	BigDecimal lineTotal() {
		return unitPrice == null ? null : unitPrice.multiply(quantity).setScale(2, RoundingMode.HALF_UP);
	}

}
