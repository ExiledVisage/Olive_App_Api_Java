package com.olivamore.api.shared.tenant;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.function.Supplier;

/**
 * Acik islemin icinde sirketin butun fabrikalarini okumak: fabrika sinirini gecen izler (soy agaci, geri cagirma).
 * Secili fabrika ve yazilan satirlarin fabrikasi degismez. Neyin gosterilebilecegini cagiran once kendi fabrikasinda
 * dogrular. Ayar isleme ozeldir: hata olursa islem geri alinir, ayar da onunla gider.
 */
@Component
public class CompanyWideReads {

	private final JdbcClient jdbc;

	CompanyWideReads(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public <T> T read(Supplier<T> work) {
		String previous = jdbc.sql("select coalesce(nullif(current_setting('app.all_factories', true), ''), 'off')")
			.query(String.class).single();
		set("on");
		T result = work.get();
		set(previous);
		return result;
	}

	private void set(String value) {
		jdbc.sql("select set_config('app.all_factories', :value, true)").param("value", value).query(String.class)
			.single();
	}

}
