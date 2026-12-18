package com.olivamore.api.shipment;

import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Base64;

/** Teslim fotografi: JSON icinde base64 gelir ve doner, veritabaninda durur. Turu iceriginden anlasilir. */
@Component
class ShipmentPhotos {

	/** Telefon cok daha kucuk gonderir; istek siniri (2 MB) base64 ile asilmasin. */
	private static final int MAX_BYTES = 1_200_000;

	record Photo(String contentType, String data) {
	}

	private final JdbcClient jdbc;

	ShipmentPhotos(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional
	void save(long shipmentId, String base64) {
		byte[] content = decode(base64);
		String type = type(content);
		if (type == null || content.length > MAX_BYTES) {
			ValidationErrors errors = new ValidationErrors();
			errors.add("photo", type == null ? "Fotoğraf JPEG ya da PNG olmalı." : "Fotoğraf çok büyük.");
			errors.throwIfAny();
		}
		jdbc.sql("""
			insert into shipment_photos (shipment_id, content_type, content, created_at)
			values (:id, :type, :content, :now)
			""").param("id", shipmentId).param("type", type).param("content", content).param("now", Timestamps.now())
			.update();
	}

	/** Sevkiyati goremeyen fabrika fotografini da goremez (satir guvenligi). */
	@Transactional(readOnly = true)
	Photo get(long shipmentId) {
		return jdbc.sql("select content_type, content from shipment_photos where shipment_id = :id")
			.param("id", shipmentId)
			.query((rs, n) -> new Photo(rs.getString(1), Base64.getEncoder().encodeToString(rs.getBytes(2))))
			.optional().orElseThrow(() -> new ModelNotFoundException("ShipmentPhoto", shipmentId));
	}

	private static byte[] decode(String base64) {
		try {
			return Base64.getDecoder().decode(base64);
		} catch (IllegalArgumentException e) {
			return new byte[0];
		}
	}

	private static String type(byte[] content) {
		if (content.length > 3 && content[0] == (byte) 0xFF && content[1] == (byte) 0xD8 && content[2] == (byte) 0xFF) {
			return "image/jpeg";
		}
		if (content.length > 4 && content[0] == (byte) 0x89 && content[1] == 'P' && content[2] == 'N'
			&& content[3] == 'G') {
			return "image/png";
		}
		return null;
	}

}
