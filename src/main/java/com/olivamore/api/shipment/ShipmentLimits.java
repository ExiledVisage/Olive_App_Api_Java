package com.olivamore.api.shipment;

import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/** Fabrikanin fire siniri: kg ve litrede yuzde, adetli yukte adet. Acik sevkiyatlarin siniri degismez. */
@Service
class ShipmentLimits {

	record Limits(
		@NotNull(message = MessageKeys.REQUIRED)
		@DecimalMin(value = "0", message = MessageKeys.MIN)
		@DecimalMax(value = "100", message = MessageKeys.MAX)
		BigDecimal lossPercent,

		@NotNull(message = MessageKeys.REQUIRED)
		@Min(value = 0, message = MessageKeys.MIN)
		Integer lossPieces) {
	}

	private static final Limits DEFAULTS = new Limits(new BigDecimal("0.50"), 0);

	private final JdbcClient jdbc;

	ShipmentLimits(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	Limits get() {
		return jdbc.sql("select loss_percent, loss_pieces from shipment_limits where factory_id = :factory")
			.param("factory", factory()).query(Limits.class).optional().orElse(DEFAULTS);
	}

	@Transactional
	Limits set(Limits limits) {
		jdbc.sql("""
			insert into shipment_limits (factory_id, loss_percent, loss_pieces, updated_at)
			values (:factory, :percent, :pieces, :now)
			on conflict (factory_id) do update set loss_percent = excluded.loss_percent,
				loss_pieces = excluded.loss_pieces, updated_at = excluded.updated_at
			""").param("factory", factory()).param("percent", limits.lossPercent())
			.param("pieces", limits.lossPieces()).param("now", Timestamps.now()).update();
		return get();
	}

	static long factory() {
		return TenantContext.factoryId().orElseThrow(() -> new BusinessRuleException("Önce bir fabrika seçin."));
	}

}
