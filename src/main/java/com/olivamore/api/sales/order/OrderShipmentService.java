package com.olivamore.api.sales.order;

import com.olivamore.api.sales.OrderShipments;
import com.olivamore.api.sales.SalesOrderStatusChanged;
import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Siparisin sevkiyatla gonderilmesi; cagiranin transaction'ina katilir. */
@Service
class OrderShipmentService implements OrderShipments {

	private final SalesOrderRepository orders;
	private final OrderItemRepository items;
	private final OrderStatusHistoryRepository histories;
	private final OrderResponses responses;
	private final OrderStockQueries stock;
	private final ApplicationEventPublisher events;

	OrderShipmentService(SalesOrderRepository orders, OrderItemRepository items,
		OrderStatusHistoryRepository histories, OrderResponses responses, OrderStockQueries stock,
		ApplicationEventPublisher events) {
		this.orders = orders;
		this.items = items;
		this.histories = histories;
		this.responses = responses;
		this.stock = stock;
		this.events = events;
	}

	@Override
	@Transactional(readOnly = true)
	public Order order(long orderId) {
		OrderResponse order = responses.detail(orderId);
		return new Order(orderId, order.status().value(), order.customer().id(),
			order.customer().companyName() != null ? order.customer().companyName() : order.customer().name(), order.items().stream()
			.map(item -> new Item(item.id(), item.kind().value(), item.finishedProduct() != null
				? item.finishedProduct().id() : item.productionProductTypeId() != null ? item.productionProductTypeId()
				: item.packagingItemId(), item.name(), item.unit(), item.quantity(), item.shippedQuantity())).toList());
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void lockReady(long orderId) {
		if (locked(orderId).getStatus() != OrderStatus.READY) {
			throw new BusinessRuleException("Yalnız 'hazır' durumundaki siparişe sevkiyat açılır.");
		}
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void departed(long orderId, Map<Long, BigDecimal> quantities, String shipment, long userId) {
		lockReady(orderId);
		List<OrderItem> orderItems = items.findByOrderIdOrderByIdAsc(orderId);
		for (OrderItem item : orderItems) {
			BigDecimal quantity = quantities.get(item.getId());
			if (quantity == null) {
				continue;
			}
			if (quantity.compareTo(item.remaining()) > 0) {
				throw new BusinessRuleException("Siparişte kalandan fazlası gönderilemez; sevkiyat satırlarını düzeltin.");
			}
			item.ship(quantity);
			if (item.isProduct()) {
				// Raftan hazirlamada dustu; simdi sirketten cikar
				stock.releaseTotalStock(stock.products(List.of(item.getFinishedProductId()))
					.get(item.getFinishedProductId()), quantity.intValueExact());
			}
		}
		items.flush();
		if (orderItems.stream().allMatch(item -> item.remaining().signum() == 0)) {
			move(orderId, OrderStatus.SHIPPED, shipment, userId);
		}
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void allDelivered(long orderId, String shipment, long userId) {
		if (locked(orderId).getStatus() == OrderStatus.SHIPPED) {
			move(orderId, OrderStatus.DELIVERED, shipment, userId);
		}
	}

	private void move(long orderId, OrderStatus to, String note, long userId) {
		SalesOrder order = locked(orderId);
		OrderStatus from = order.getStatus();
		order.changeStatus(to);
		histories.save(new OrderStatusHistory(orderId, from, to, userId, note));
		orders.flush();
		events.publishEvent(new SalesOrderStatusChanged(orderId, from.value(), to.value()));
	}

	private SalesOrder locked(long orderId) {
		return orders.findForUpdate(orderId).orElseThrow(() -> new ModelNotFoundException("Order", orderId));
	}

}
