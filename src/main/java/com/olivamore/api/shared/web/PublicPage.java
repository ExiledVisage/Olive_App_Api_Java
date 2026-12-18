package com.olivamore.api.shared.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

/** QR'larin actigi girissiz sayfalar: ortak gorunum, kacis ve tahmin edilemez anahtar. Cevap her tarayiciya HTML. */
public final class PublicPage {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final MediaType HTML = new MediaType("text", "html", StandardCharsets.UTF_8);
	private static final String NOT_FOUND = """
		<!doctype html><html lang="tr"><head><meta charset="utf-8">
		<meta name="viewport" content="width=device-width, initial-scale=1"><title>Bulunamadı</title></head>
		<body style="font-family:system-ui,sans-serif;padding:24px">Bu QR koduna ait bir kayıt yok.</body></html>
		""";

	private PublicPage() {
	}

	/** @param body kacisi yapilmis HTML */
	public static String of(String title, String body) {
		return """
			<!doctype html>
			<html lang="tr"><head><meta charset="utf-8">
			<meta name="viewport" content="width=device-width, initial-scale=1">
			<title>%s - Olivamore</title>
			<style>
			body{font-family:system-ui,sans-serif;margin:0;background:#f6f5ef;color:#2b2b2b}
			main{max-width:560px;margin:0 auto;padding:20px}
			.demo{background:#fff3cd;border:1px solid #e0c36b;border-radius:8px;padding:10px 12px;font-size:14px}
			h1{font-size:22px;color:#556b2f;margin:18px 0 6px}
			h2{font-size:17px;margin:14px 0 6px}
			table{width:100%%;border-collapse:collapse;background:#fff;border-radius:8px}
			td{padding:10px 12px;border-bottom:1px solid #eee;vertical-align:top}
			td:first-child{color:#777;width:40%%}
			ul{background:#fff;border-radius:8px;padding:10px 12px 10px 30px}
			footer{color:#999;font-size:12px;margin-top:24px}
			</style></head><body><main>
			<div class="demo">Bu sayfa deneme amaçlıdır; bilgiler geliştirme sunucusundaki örnek verilerdir.</div>
			%s
			<footer>Olivamore izlenebilirlik</footer>
			</main></body></html>
			""".formatted(escape(title), body);
	}

	/** Bos ise 404 sayfasi. */
	public static ResponseEntity<String> response(Optional<String> html) {
		return html.map(page -> ResponseEntity.ok().contentType(HTML).body(page))
			.orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(HTML).body(NOT_FOUND));
	}

	/** Degeri bos satir yazilmaz. */
	public static void row(StringBuilder rows, String label, String value) {
		if (value != null && !value.isBlank()) {
			rows.append("<tr><td>").append(escape(label)).append("</td><td>").append(escape(value))
				.append("</td></tr>");
		}
	}

	public static String escape(String text) {
		if (text == null) {
			return "";
		}
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
			.replace("'", "&#39;");
	}

	public static String token() {
		byte[] bytes = new byte[24];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
