package com.olivamore.api.factory;

import com.olivamore.api.identity.Permissions;
import org.springframework.security.core.Authentication;

/** Butun fabrikalara erisim: {@code factory.all} izni ya da admin rolu. */
final class FactoryAccess {

	static final String ALL = "factory.all";

	private FactoryAccess() {
	}

	static boolean allAccess(Authentication authentication) {
		return Permissions.granted(authentication, ALL);
	}

}
