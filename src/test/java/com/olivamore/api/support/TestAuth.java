package com.olivamore.api.support;

import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Testlerde giris: token cevabinin bicimi tek yerde. Sifre seed'deki 123. */
public final class TestAuth {

	public static final String ACCESS_TOKEN = "access_token";
	public static final String REFRESH_TOKEN = "refresh_token";
	public static final String PASSWORD = "123";
	public static final String ADMIN = "admin@olivamore.test";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private TestAuth() {
	}

	/** Giris cevabinin tamami. */
	public static JsonNode login(RestClient http, String email) {
		ApiClient.Response response = ApiClient.call(http, "POST", "/api/auth/login", null,
			JSON.createObjectNode().put("email", email).put("password", PASSWORD));
		if (response.status() != 200) {
			throw new IllegalStateException("Giris basarisiz: " + response.status() + " " + response.body());
		}
		return JSON.readTree(response.body());
	}

	public static String accessToken(RestClient http, String email) {
		return login(http, email).get(ACCESS_TOKEN).asString();
	}

	/**
	 * Demo sirketinde rolsuz yeni kullanici ve access token'i. Herkese acik kayit yok: hesabi sirketin admini acar
	 * (docs/MULTI_TENANCY.md); {@code http}'nin fabrikasina atanir.
	 */
	public static String newUser(RestClient http, String name, String email, String password) {
		ApiClient.Response created = ApiClient.call(http, "POST", "/api/users", accessToken(http, ADMIN),
			JSON.createObjectNode().put("name", name).put("email", email).put("password", password));
		if (created.status() != 201) {
			throw new IllegalStateException("Kullanici acilamadi: " + created.status() + " " + created.body());
		}
		ApiClient.Response login = ApiClient.call(http, "POST", "/api/auth/login", null,
			JSON.createObjectNode().put("email", email).put("password", password));
		if (login.status() != 200) {
			throw new IllegalStateException("Giris basarisiz: " + login.status() + " " + login.body());
		}
		return JSON.readTree(login.body()).get(ACCESS_TOKEN).asString();
	}

}
