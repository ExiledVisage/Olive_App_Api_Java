package com.olivamore.api.sales.order;

import com.olivamore.api.finishedproduct.FinishedProductDirectory;
import com.olivamore.api.identity.UserDirectory;
import com.olivamore.api.packaging.PackagingDirectory;
import com.olivamore.api.product.ProductDirectory;
import com.olivamore.api.sales.invoice.InvoiceDirectory;
import com.olivamore.api.sales.customer.CustomerAddressResponse;
import com.olivamore.api.sales.customer.CustomerResponse;
import com.olivamore.api.sales.order.OrderResponse.History;
import com.olivamore.api.sales.order.OrderResponse.Item;
import com.olivamore.api.sales.order.OrderResponse.Product;
import com.olivamore.api.sales.order.OrderResponse.UserSummary;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.validation.ValidationErrors;
import com.olivamore.api.shared.web.Pages;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Entity'den API cevabina. Urun ve kullanici bilgileri salt okunur. */
@Component
class OrderResponses {

	private static final Sort NEWEST_FIRST =
		Sort.by(Sort.Order.desc("orderDate"), Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

	private final SalesOrderRepository orders;
	private final OrderItemRepository items;
	private final OrderStatusHistoryRepository histories;
	private final FinishedProductDirectory finishedProducts;
	private final UserDirectory users;
	private final InvoiceDirectory invoices;
	private final ProductDirectory productTypes;
	private final PackagingDirectory packaging;

	OrderResponses(SalesOrderRepository orders, OrderItemRepository items, OrderStatusHistoryRepository histories,
		FinishedProductDirectory finishedProducts, UserDirectory users, InvoiceDirectory invoices,
		ProductDirectory productTypes, PackagingDirectory packaging) {
		this.orders = orders;
		this.items = items;
		this.histories = histories;
		this.finishedProducts = finishedProducts;
		this.users = users;
		this.invoices = invoices;
		this.productTypes = productTypes;
		this.packaging = packaging;
	}

	@Transactional(readOnly = true)
	List<OrderResponse> list(String status, Long customerId) {
		return responses(orders.findAll(matching(status, customerId), NEWEST_FIRST));
	}

	@Transactional(readOnly = true)
	Page<OrderResponse> page(String status, Long customerId, Pageable pageable) {
		Page<SalesOrder> rows = orders.findAll(matching(status, customerId), Pages.sorted(pageable, NEWEST_FIRST));
		Map<Long, OrderResponse> responses = responses(rows.getContent()).stream()
			.collect(Collectors.toMap(OrderResponse::id, Function.identity()));
		return rows.map(order -> responses.get(order.getId()));
	}

	/** Olusturan kullanici ve durum gecmisiyle. */
	@Transactional(readOnly = true)
	OrderResponse detail(long id) {
		SalesOrder order = orders.findById(id).orElseThrow(() -> new ModelNotFoundException("Order", id));
		List<OrderStatusHistory> rows = histories.findByOrderIdOrderByChangedAtAscIdAsc(id);
		List<Long> userIds = new ArrayList<>(rows.stream().map(OrderStatusHistory::getChangedByUserId).toList());
		userIds.add(order.getCreatedByUserId());
		Map<Long, UserSummary> users = users(userIds);
		List<History> history = rows.stream()
			.map(row -> new History(row.getFromStatus(), row.getToStatus(), user(users, row.getChangedByUserId()),
				row.getNote(), row.getChangedAt()))
			.toList();
		return response(order, itemsOf(List.of(order)).getOrDefault(id, List.of()),
			invoices.issuedFor(id).orElse(null), user(users, order.getCreatedByUserId()), history);
	}

	private List<OrderResponse> responses(List<SalesOrder> rows) {
		Map<Long, List<Item>> byOrder = itemsOf(rows);
		Map<Long, InvoiceDirectory.Summary> issued = invoices.issuedFor(rows.stream().map(SalesOrder::getId).toList());
		return rows.stream()
			.map(order -> response(order, byOrder.getOrDefault(order.getId(), List.of()), issued.get(order.getId()),
				null, null))
			.toList();
	}

	private static OrderResponse response(SalesOrder order, List<Item> orderItems, InvoiceDirectory.Summary invoice,
		UserSummary creator, List<History> history) {
		return new OrderResponse(order.getId(), order.getStatus(), order.getStatus().transitions(),
			order.getOrderDate().atStartOfDay(), order.getNote(), order.getSource(), order.getExternalRef(),
			order.isSale(), order.getNoSaleReason(),
			CustomerResponse.withoutAddresses(order.getCustomer()),
			CustomerAddressResponse.of(order.getDeliveryAddress()), orderItems, total(orderItems),
			invoice == null ? null : new OrderResponse.Invoice(invoice.id(), invoice.number(), invoice.issueDate(),
				invoice.grossTotal()), creator, history, order.getCreatedAt(), order.getUpdatedAt());
	}

	/** Fiyati olmayan kalem varsa bos. */
	private static BigDecimal total(List<Item> orderItems) {
		BigDecimal sum = BigDecimal.ZERO;
		for (Item item : orderItems) {
			if (item.lineTotal() == null) {
				return null;
			}
			sum = sum.add(item.lineTotal());
		}
		return orderItems.isEmpty() ? null : sum;
	}

	private Map<Long, List<Item>> itemsOf(List<SalesOrder> rows) {
		List<OrderItem> orderItems = items.findByOrderIdInOrderByIdAsc(rows.stream().map(SalesOrder::getId).toList());
		Map<Long, Product> products = products(orderItems.stream().map(OrderItem::getFinishedProductId).toList());
		Map<Long, ProductDirectory.ProductType> types = productTypes.productTypes(
			ValidationErrors.present(orderItems.stream().map(OrderItem::getProductionProductTypeId).toList()));
		Map<Long, PackagingDirectory.Item> packagingItems = packaging.items(
			ValidationErrors.present(orderItems.stream().map(OrderItem::getPackagingItemId).toList()));
		return orderItems.stream().collect(Collectors.groupingBy(OrderItem::getOrderId,
			Collectors.mapping(item -> new Item(item.getId(), item.getKind(), switch (item.getKind()) {
				case PRODUCT -> products.get(item.getFinishedProductId()).name();
				case BULK -> types.get(item.getProductionProductTypeId()).name();
				case PACKAGING -> packagingItems.get(item.getPackagingItemId()).name();
			}, products.get(item.getFinishedProductId()), item.getProductionProductTypeId(), item.getPackagingItemId(),
				plain(item.getQuantity()), item.getUnit(), plain(item.getShippedQuantity()), item.getUnitPrice(), item.getVatRate(), item.lineTotal()), Collectors.toList())));
	}

	/** 3.000 yerine 3. */
	private static BigDecimal plain(BigDecimal value) {
		BigDecimal stripped = value.stripTrailingZeros();
		return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
	}

	private Map<Long, Product> products(List<Long> ids) {
		return finishedProducts.products(ids).values().stream().collect(Collectors.toMap(
			FinishedProductDirectory.Product::id,
			p -> new Product(p.id(), p.name(), p.volumeLitre(), (int) p.totalStock(), null, null, null, p.isActive(),
				p.createdAt(), p.updatedAt())));
	}

	private Map<Long, UserSummary> users(List<Long> ids) {
		return users.users(ids).values().stream().collect(Collectors.toMap(UserDirectory.User::id,
			u -> new UserSummary(u.id(), u.name())));
	}

	private static UserSummary user(Map<Long, UserSummary> users, Long id) {
		return id == null ? null : users.get(id);
	}

	/** Bos filtre uygulanmaz; bilinmeyen durum sonuc dondurmez. */
	private static Specification<SalesOrder> matching(String status, Long customerId) {
		return (root, query, cb) -> {
			var predicate = cb.conjunction();
			if (customerId != null) {
				predicate = cb.and(predicate, cb.equal(root.get("customer").get("id"), customerId));
			}
			if (status != null && !status.isBlank()) {
				var filter = Arrays.stream(OrderStatus.values())
					.filter(candidate -> candidate.value().equals(status))
					.findFirst()
					.map(candidate -> cb.equal(root.get("status"), candidate))
					.orElseGet(cb::disjunction);
				predicate = cb.and(predicate, filter);
			}
			return predicate;
		};
	}

}
