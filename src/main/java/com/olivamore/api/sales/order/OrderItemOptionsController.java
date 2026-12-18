package com.olivamore.api.sales.order;

import com.olivamore.api.shared.web.DataResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Siparis formunda hazir urun disinda secilebilecekler: dokme urun tipleri ve aktif ambalaj kalemleri. */
@RestController
class OrderItemOptionsController {

	record Option(long id, String name, String unit) {
	}

	record Options(List<Option> productTypes, List<Option> packagingItems) {
	}

	private final JdbcClient jdbc;

	OrderItemOptionsController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@GetMapping("/api/order-item-options")
	@PreAuthorize("hasAuthority('order.create')")
	DataResponse<Options> options() {
		return DataResponse.of(new Options(
			jdbc.sql("select id, name, unit from production_product_types order by name, id").query(Option.class).list(),
			jdbc.sql("select id, name, 'ADET' as unit from packaging_items where is_active order by name, id")
				.query(Option.class).list()));
	}

}
