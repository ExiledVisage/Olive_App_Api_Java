package com.olivamore.api.sales.order;

import com.olivamore.api.shared.persistence.ValueEnum;
import com.olivamore.api.shared.persistence.ValueEnumConverter;
import jakarta.persistence.Converter;

/** Siparis kaleminin turu: hazir urun, dokme (urun tipi) ya da ambalaj kalemi. */
enum ItemKind implements ValueEnum {

	PRODUCT("product"),
	BULK("bulk"),
	PACKAGING("packaging");

	private final String value;

	ItemKind(String value) {
		this.value = value;
	}

	@Override
	public String value() {
		return value;
	}

	@Converter
	static class KindConverter extends ValueEnumConverter<ItemKind> {

		KindConverter() {
			super(ItemKind.class);
		}

	}

}
