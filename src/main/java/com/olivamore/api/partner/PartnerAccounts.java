package com.olivamore.api.partner;

import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.time.Timestamps;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** Musterinin firma kaydi: siparisin sevkiyati firmaya gider (docs/FACTORY_NETWORK.md 5b). */
@Component
public class PartnerAccounts {

	private final JdbcClient jdbc;

	PartnerAccounts(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Musteriye bagli firma. */
	public Optional<Long> find(long customerId) {
		return jdbc.sql("select id from partners where customer_id = :customer").param("customer", customerId)
			.query(Long.class).optional();
	}

	/** Musteriye bagli firma; yoksa musterinin bilgileriyle alici olarak acilir. */
	@Transactional(propagation = Propagation.MANDATORY)
	public long ofCustomer(long customerId) {
		return find(customerId).orElseGet(() -> jdbc.sql("""
			insert into partners (name, code, tax_number, tax_office, phone, email, city, district, address, is_buyer,
				customer_id, created_at, updated_at)
			select coalesce(c.company_name, c.name), 'MUSTERI-' || c.id, c.tax_number, c.tax_office, left(c.phone, 50),
				c.email, left(a.city, 100), left(a.district, 100), a.full_address, true, c.id, :now, :now
			from customers c
			left join lateral (select * from customer_addresses where customer_id = c.id
				order by is_default desc, id limit 1) a on true
			where c.id = :customer
			returning id
			""").param("customer", customerId).param("now", Timestamps.now()).query(Long.class).optional()
			.orElseThrow(() -> new ModelNotFoundException("Customer", customerId)));
	}

}
