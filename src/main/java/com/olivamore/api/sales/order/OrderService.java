package com.olivamore.api.sales.order;

import com.olivamore.api.finishedproduct.ShelfOperations;
import com.olivamore.api.packaging.PackagingDirectory;
import com.olivamore.api.product.ProductDirectory;
import com.olivamore.api.sales.SalesOrderStatusChanged;
import com.olivamore.api.sales.customer.Customer;
import com.olivamore.api.sales.customer.CustomerAddress;
import com.olivamore.api.sales.customer.CustomerAddressRepository;
import com.olivamore.api.sales.customer.CustomerRepository;
import com.olivamore.api.sales.invoice.InvoiceDirectory;
import com.olivamore.api.sales.order.OrderStockQueries.ProductRow;
import com.olivamore.api.sales.order.OrderStockQueries.SlotStock;
import com.olivamore.api.sales.order.StockCheckResponse.Item;
import com.olivamore.api.sales.order.StockCheckResponse.Product;
import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ValidationFailedException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Siparis olusturma, duzenleme ve durum gecisleri. Hazirlamada siseler raftan, sevkiyatta fabrika stogundan
 * duser, hazir siparis iptalinde raflara geri konur; hepsi durum degisikligiyle ayni transaction'da.
 */
@Service
class OrderService {

	private static final Set<Integer> VAT_RATES = Set.of(0, 1, 10, 20);

	private final SalesOrderRepository orders;
	private final OrderItemRepository items;
	private final OrderStatusHistoryRepository histories;
	private final CustomerRepository customers;
	private final CustomerAddressRepository addresses;
	private final OrderStockQueries stock;
	private final ShelfOperations shelves;
	private final ApplicationEventPublisher events;
	private final InvoiceDirectory invoices;
	private final ProductDirectory productTypes;
	private final PackagingDirectory packaging;

	OrderService(SalesOrderRepository orders, OrderItemRepository items, OrderStatusHistoryRepository histories,
		CustomerRepository customers, CustomerAddressRepository addresses, OrderStockQueries stock,
		ShelfOperations shelves, ApplicationEventPublisher events, InvoiceDirectory invoices,
		ProductDirectory productTypes, PackagingDirectory packaging) {
		this.orders = orders;
		this.items = items;
		this.histories = histories;
		this.customers = customers;
		this.addresses = addresses;
		this.stock = stock;
		this.shelves = shelves;
		this.events = events;
		this.invoices = invoices;
		this.productTypes = productTypes;
		this.packaging = packaging;
	}

	/** Taslak siparis; teslimat adresi musterinin olmali. */
	@Transactional
	long create(CreateOrderRequest request, long userId) {
		Customer customer = customer(request.customerId());
		CustomerAddress address = address(request.deliveryAddressId());
		assertSale(request.isSale(), request.noSaleReason());
		assertItems(request.items(), request.isSale());
		SalesOrder order = new SalesOrder(customer, address, request.orderDate().toLocalDate(), request.note(), userId);
		order.changeSale(request.isSale(), request.noSaleReason());
		assertAddress(order);
		orders.save(order);
		saveItems(order.getId(), request.items(), order.isSale());
		histories.save(new OrderStatusHistory(order.getId(), null, OrderStatus.DRAFT, userId, null));
		return order.getId();
	}

	/** Yalnizca taslak ya da onayli siparis. */
	@Transactional
	void update(long id, UpdateOrderRequest request) {
		SalesOrder order = find(id);
		if (!order.getStatus().editable()) {
			throw new BusinessRuleException("Sipariş '" + order.getStatus().value() + "' durumundayken düzenlenemez.");
		}
		assertNotInvoiced(id, "düzenlemek");
		if (request.customerId() != null) {
			order.changeCustomer(customer(request.customerId()));
		}
		if (request.deliveryAddressId() != null) {
			order.changeAddress(address(request.deliveryAddressId()));
		}
		if (request.orderDate() != null) {
			order.changeOrderDate(request.orderDate().toLocalDate());
		}
		order.changeNote(request.note());
		assertAddress(order);
		if (request.isSale() != null || request.noSaleReason() != null) {
			boolean sale = request.isSale() == null ? order.isSale() : request.isSale();
			String reason = request.noSaleReason() != null ? request.noSaleReason() : order.getNoSaleReason();
			assertSale(sale, reason);
			if (sale != order.isSale() && request.items() == null) {
				throw ValidationFailedException.of("items", MessageKeys.REQUIRED);
			}
			order.changeSale(sale, reason);
		}
		if (request.items() != null) {
			assertItems(request.items(), order.isSale());
			items.deleteForOrder(id);
			saveItems(id, request.items(), order.isSale());
		}
	}

	/** Once stok isi, sonra durum: raftan alma, fabrika stogundan dusme, raflara geri koyma. */
	@Transactional
	void updateStatus(long id, UpdateOrderStatusRequest request, long userId) {
		OrderStatus to = request.status();
		if (to == OrderStatus.DRAFT) {
			throw ValidationFailedException.of("status", MessageKeys.IN);
		}
		assertPickReferences(request.picks());
		SalesOrder order = orders.findForUpdate(id).orElseThrow(() -> new ModelNotFoundException("Order", id));
		OrderStatus from = order.getStatus();
		if (!from.transitions().contains(to)) {
			throw new BusinessRuleException("'" + from.value() + "' durumundan '" + to.value() + "' durumuna geçiş yapılamaz.");
		}
		if ((to == OrderStatus.CANCELLED || to == OrderStatus.SHIPPED) && stock.hasShipments(id)) {
			throw new BusinessRuleException(to == OrderStatus.SHIPPED
				? "Siparişin sevkiyatı var; hepsi yola çıkınca sipariş kendiliğinden gönderildi olur."
				: "Siparişin sevkiyatı var; önce sevkiyatı iptal edin.");
		}
		if (to == OrderStatus.CANCELLED) {
			assertNotInvoiced(id, "iptal etmek");
		}
		if (to == OrderStatus.READY) {
			pickFromShelves(id, request.picks(), userId);
		}
		if (to == OrderStatus.SHIPPED) {
			releaseTotalStock(id);
		}
		if (to == OrderStatus.CANCELLED && from == OrderStatus.READY) {
			shelves.returnOrderPicks(id, userId);
		}
		order.changeStatus(to);
		histories.save(new OrderStatusHistory(id, from, to, userId, request.note()));
		events.publishEvent(new SalesOrderStatusChanged(id, from.value(), to.value()));
	}

	@Transactional
	void delete(long id) {
		SalesOrder order = find(id);
		if (order.getStatus() != OrderStatus.DRAFT) {
			throw new BusinessRuleException("Sadece taslak (draft) durumdaki siparişler silinebilir.");
		}
		orders.delete(order);
	}

	/** Her hazir urun kalemi icin fabrikada yeterli sise var mi ve hangi depo/raftan alinir. Hicbir seyi kilitlemez.
	 * Dokme ve ambalaj burada yok: tanki ve lotu sevkiyatta secilir. */
	@Transactional(readOnly = true)
	StockCheckResponse stockCheck(long id) {
		SalesOrder order = find(id);
		List<OrderItem> orderItems = products(items.findByOrderIdOrderByIdAsc(id));
		List<Long> productIds = orderItems.stream().map(OrderItem::getFinishedProductId).toList();
		Map<Long, ProductRow> products = stock.products(productIds);
		Map<Long, Long> inStorages = stock.inStorages(productIds);
		Map<Long, Long> committed = stock.committed(productIds, id);
		Map<Long, Long> awaiting = stock.awaitingShipment(productIds);
		Map<Long, Long> elsewhere = stock.elsewhere(productIds);
		var locations = stock.locations(productIds);
		List<Item> out = new ArrayList<>();
		boolean fulfillable = true;
		for (OrderItem item : orderItems) {
			ProductRow product = products.get(item.getFinishedProductId());
			long requested = item.pieces();
			long stored = inStorages.getOrDefault(product.id(), 0L);
			long reserved = committed.getOrDefault(product.id(), 0L);
			long available = Math.max(0, product.totalStock() - reserved);
			long shortage = Math.max(0, requested - available);
			fulfillable &= shortage == 0;
			out.add(new Item(item.getId(),
				new Product(product.id(), product.name(), product.volumeLitre().doubleValue()), requested,
				product.totalStock(), stored,
				Math.max(0, product.totalStock() - stored - awaiting.getOrDefault(product.id(), 0L)
					- elsewhere.getOrDefault(product.id(), 0L)), reserved, available,
				shortage, shortage == 0, locations.getOrDefault(product.id(), List.of())));
		}
		return new StockCheckResponse(id, order.getStatus(), fulfillable, out);
	}

	private void pickFromShelves(long orderId, List<UpdateOrderStatusRequest.Pick> picks, long actorId) {
		List<OrderItem> orderItems = items.findByOrderIdOrderByIdAsc(orderId);
		if (orderItems.isEmpty()) {
			throw new BusinessRuleException("Kalemi olmayan sipariş hazırlanamaz.");
		}
		orderItems = products(orderItems);
		if (orderItems.isEmpty()) {
			return;
		}
		Map<Long, ProductRow> products = stock.products(
			orderItems.stream().map(OrderItem::getFinishedProductId).toList());
		List<ShelfOperations.Pick> resolved = picks == null || picks.isEmpty()
			? autoPicks(orderItems, products)
			: chosenPicks(orderItems, products, picks);
		shelves.pickForOrder(orderId, resolved, actorId);
	}

	/** Raf secimi yoksa: her kalem icin urunun rafa en eski girisinden baslayarak (FIFO). */
	private List<ShelfOperations.Pick> autoPicks(List<OrderItem> orderItems, Map<Long, ProductRow> products) {
		List<ShelfOperations.Pick> resolved = new ArrayList<>();
		for (OrderItem item : orderItems) {
			long productId = item.getFinishedProductId();
			long remaining = item.pieces();
			for (SlotStock slot : stock.shelvesFifo(productId)) {
				if (remaining <= 0) {
					break;
				}
				long take = Math.min(remaining, slot.quantity());
				resolved.add(new ShelfOperations.Pick(slot.slotId(), productId, take));
				remaining -= take;
			}
			if (remaining > 0) {
				throw new BusinessRuleException(productName(products, productId) + " için raflarda yeterli adet yok: "
					+ remaining + " adet eksik. Önce dolum yapılıp ürün rafa konulmalı.");
			}
		}
		return resolved;
	}

	/** Iscinin sectigi raflar: her secim bu siparisin bir kalemine ait, kalem basina toplam istenen adede esit. */
	private List<ShelfOperations.Pick> chosenPicks(List<OrderItem> orderItems, Map<Long, ProductRow> products,
		List<UpdateOrderStatusRequest.Pick> picks) {
		Map<Long, OrderItem> byId = orderItems.stream()
			.collect(Collectors.toMap(OrderItem::getId, Function.identity()));
		Map<Long, Long> perItem = new LinkedHashMap<>();
		List<ShelfOperations.Pick> resolved = new ArrayList<>();
		for (UpdateOrderStatusRequest.Pick pick : picks) {
			OrderItem item = byId.get(pick.orderItemId());
			if (item == null) {
				throw new BusinessRuleException("#" + pick.orderItemId() + " numaralı kalem bu siparişe ait değil.");
			}
			perItem.merge(item.getId(), pick.quantity().longValue(), Long::sum);
			resolved.add(new ShelfOperations.Pick(pick.slotId(), item.getFinishedProductId(), pick.quantity()));
		}
		for (OrderItem item : orderItems) {
			long picked = perItem.getOrDefault(item.getId(), 0L);
			if (picked != item.pieces()) {
				throw new BusinessRuleException(productName(products, item.getFinishedProductId()) + " için "
					+ item.pieces() + " adet gerekiyor, " + picked + " adet seçildi.");
			}
		}
		return resolved;
	}

	/** Elle "gonderildi": yalniz siseler; dokme ve ambalaj tanktan ve lottan ancak sevkiyatla duser. */
	private void releaseTotalStock(long orderId) {
		List<OrderItem> orderItems = items.findByOrderIdOrderByIdAsc(orderId);
		if (!orderItems.stream().allMatch(OrderItem::isProduct)) {
			throw new BusinessRuleException("Siparişte dökme ya da ambalaj var; gönderildi yapmak için sevkiyat açın.");
		}
		Map<Long, ProductRow> products = stock.products(
			orderItems.stream().map(OrderItem::getFinishedProductId).toList());
		for (OrderItem item : orderItems) {
			stock.releaseTotalStock(products.get(item.getFinishedProductId()), item.pieces());
		}
	}

	/** Fiyati verilmeyen kalem urunun liste fiyatini, her kalem urunun KDV oranini alir. */
	private void saveItems(long orderId, List<OrderItemRequest> requests, boolean sale) {
		Map<Long, ProductRow> products = stock.products(targets(requests, ItemKind.PRODUCT));
		Map<Long, ProductDirectory.ProductType> types = productTypes.productTypes(targets(requests, ItemKind.BULK));
		requests.forEach(request -> items.save(switch (request.kind()) {
			case PRODUCT -> new OrderItem(orderId, request, products.get(request.finishedProductId()), sale);
			case BULK -> new OrderItem(orderId, request, types.get(request.productionProductTypeId()).unit(), sale);
			case PACKAGING -> new OrderItem(orderId, request, "ADET", sale);
		}));
	}

	private static List<Long> targets(List<OrderItemRequest> requests, ItemKind kind) {
		return requests.stream().filter(request -> request.kind() == kind).map(OrderItemRequest::targetId)
			.filter(Objects::nonNull).toList();
	}

	private static List<OrderItem> products(List<OrderItem> orderItems) {
		return orderItems.stream().filter(OrderItem::isProduct).toList();
	}

	private static void assertSale(boolean sale, String reason) {
		if (!sale && reason == null) {
			throw ValidationFailedException.of("no_sale_reason", MessageKeys.REQUIRED);
		}
	}

	/** Faturasi kesilmis siparis degismez; once fatura iptal edilir. */
	private void assertNotInvoiced(long orderId, String action) {
		invoices.issuedFor(orderId).ifPresent(invoice -> {
			throw new BusinessRuleException("Siparişin faturası kesildi (" + invoice.number() + "). Siparişi " + action
				+ " için önce faturayı iptal edin.");
		});
	}

	private void assertItems(List<OrderItemRequest> requests, boolean sale) {
		Map<ItemKind, Set<Long>> existing = Map.of(
			ItemKind.PRODUCT, stock.products(targets(requests, ItemKind.PRODUCT)).keySet(),
			ItemKind.BULK, productTypes.existingTypes(targets(requests, ItemKind.BULK)),
			ItemKind.PACKAGING, packaging.items(targets(requests, ItemKind.PACKAGING)).keySet());
		ValidationErrors errors = new ValidationErrors();
		for (int i = 0; i < requests.size(); i++) {
			OrderItemRequest request = requests.get(i);
			String path = "items." + i + ".";
			if (request.targetId() == null) {
				errors.add(path + request.targetField(), MessageKeys.REQUIRED);
			} else if (!existing.get(request.kind()).contains(request.targetId())) {
				errors.add(path + request.targetField(), MessageKeys.EXISTS);
			}
			if (request.kind() != ItemKind.BULK && !request.wholeQuantity()) {
				errors.add(path + "quantity", MessageKeys.INTEGER);
			}
			if (sale && request.kind() != ItemKind.PRODUCT) {
				if (request.vatRate() == null) {
					errors.add(path + "vat_rate", MessageKeys.REQUIRED);
				} else if (!VAT_RATES.contains(request.vatRate())) {
					errors.add(path + "vat_rate", MessageKeys.IN);
				}
			}
		}
		for (ItemKind kind : ItemKind.values()) {
			// Baska turun satiri bos sayilir, bos tekrar etmez; satir numarasi korunur
			errors.distinct("items", field(kind), requests.stream()
				.map(request -> request.kind() == kind ? request.targetId() : null).toList());
		}
		errors.throwIfAny();
	}

	private static String field(ItemKind kind) {
		return switch (kind) {
			case PRODUCT -> "finished_product_id";
			case BULK -> "production_product_type_id";
			case PACKAGING -> "packaging_item_id";
		};
	}

	private void assertPickReferences(List<UpdateOrderStatusRequest.Pick> picks) {
		if (picks == null || picks.isEmpty()) {
			return;
		}
		List<Long> itemIds = picks.stream().map(UpdateOrderStatusRequest.Pick::orderItemId).toList();
		List<Long> slotIds = picks.stream().map(UpdateOrderStatusRequest.Pick::slotId).toList();
		ValidationErrors errors = new ValidationErrors();
		errors.exists("picks", "order_item_id", itemIds, items.findAllById(itemIds).stream().map(OrderItem::getId).toList());
		errors.exists("picks", "slot_id", slotIds, stock.existingSlots(slotIds));
		errors.throwIfAny();
	}

	private static void assertAddress(SalesOrder order) {
		if (!order.addressBelongsToCustomer()) {
			throw new BusinessRuleException("Teslimat adresi bu müşteriye ait değil.");
		}
	}

	private static String productName(Map<Long, ProductRow> products, long id) {
		ProductRow product = products.get(id);
		return product != null && product.name() != null ? product.name() : "#" + id;
	}

	private SalesOrder find(long id) {
		return orders.findById(id).orElseThrow(() -> new ModelNotFoundException("Order", id));
	}

	private Customer customer(long id) {
		return customers.findById(id).orElseThrow(() -> invalid("customer_id"));
	}

	private CustomerAddress address(long id) {
		return addresses.findById(id).orElseThrow(() -> invalid("delivery_address_id"));
	}

	private static ValidationFailedException invalid(String field) {
		return ValidationFailedException.of(field, MessageKeys.EXISTS);
	}

}
