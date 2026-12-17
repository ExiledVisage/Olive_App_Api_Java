package com.olivamore.api.sales;

import com.olivamore.api.shared.time.Timestamps;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Baska bir modulun kaydina bagli musteri (alici firma, docs/FACTORY_NETWORK.md 2): siparis ve fatura musteriyle
 * calistigi icin firma "alici" olunca musteri kaydi buradan acilir, firma degistikce guncellenir. Adres yalniz
 * acilista eklenir (sonraki adresler musteride yonetilir).
 */
@Component
public class CustomerAccounts {

	/** Firmanin musteriye gecen bilgileri; {@code city} bossa adres eklenmez. */
	public record Account(String name, String phone, String email, String taxNumber, String taxOffice, String city,
		String district, String address, boolean active) {
	}

	private static final String ADDRESS_LABEL = "Merkez";

	private final JdbcClient jdbc;

	CustomerAccounts(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Vergi numarasi ayni olan musteri (baglamak icin). */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Long> findByTaxNumber(String taxNumber) {
		if (taxNumber == null || taxNumber.isBlank()) {
			return Optional.empty();
		}
		return jdbc.sql("select id from customers where tax_number = :tax order by id limit 1")
			.param("tax", taxNumber).query(Long.class).optional();
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public boolean exists(long customerId) {
		return jdbc.sql("select exists (select 1 from customers where id = :id)").param("id", customerId)
			.query(Boolean.class).single();
	}

	/** Yeni musteri ve (il varsa) varsayilan adresi; id'sini dondurur. */
	@Transactional(propagation = Propagation.MANDATORY)
	public long open(Account account) {
		LocalDateTime now = Timestamps.now();
		long id = jdbc.sql("""
			insert into customers (name, company_name, phone, email, tax_number, tax_office, is_active, created_at,
				updated_at)
			values (:name, :name, :phone, :email, :tax, :office, :active, :now, :now) returning id
			""").param("name", account.name()).param("phone", account.phone()).param("email", account.email())
			.param("tax", account.taxNumber()).param("office", account.taxOffice()).param("active", account.active())
			.param("now", now).query(Long.class).single();
		if (account.city() != null && !account.city().isBlank()) {
			jdbc.sql("""
				insert into customer_addresses (customer_id, label, city, district, full_address, is_default,
					created_at, updated_at)
				values (:customer, :label, :city, :district, :address, true, :now, :now)
				""").param("customer", id).param("label", ADDRESS_LABEL).param("city", account.city())
				.param("district", account.district()).param("address", account.address()).param("now", now).update();
		}
		return id;
	}

	/** Ad, iletisim ve vergi bilgisi firmayla esitlenir; adresler musteride kalir. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void update(long customerId, Account account) {
		jdbc.sql("""
			update customers set name = :name, company_name = :name, phone = :phone, email = :email,
				tax_number = :tax, tax_office = :office, updated_at = :now where id = :id
			""").param("name", account.name()).param("phone", account.phone()).param("email", account.email())
			.param("tax", account.taxNumber()).param("office", account.taxOffice()).param("now", Timestamps.now())
			.param("id", customerId).update();
	}

}
