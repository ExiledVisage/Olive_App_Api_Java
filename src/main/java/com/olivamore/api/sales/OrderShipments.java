package com.olivamore.api.sales;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Siparisin sevkiyatla gonderilmesi (docs/FACTORY_NETWORK.md 5b). Hazir siparise bir ya da birkac sevkiyat acilir;
 * hepsi yola cikinca siparis gonderildi, hepsi teslim edilince teslim edildi olur.
 */
public interface OrderShipments {

	record Order(long id, String status, long customerId, String customerName, List<Item> items) {
	}

	/** @param targetId ture gore hazir urun, urun tipi ya da ambalaj kalemi @param shipped yola cikmis miktar */
	record Item(long id, String kind, long targetId, String name, String unit, BigDecimal quantity,
		BigDecimal shipped) {
	}

	Order order(long orderId);

	/** Siparisi kilitler; hazir degilse hata. */
	void lockReady(long orderId);

	/**
	 * Yola cikan miktarlar kalemlere islenir, siseler sirket stogundan duser; kalan yoksa siparis gonderildi olur.
	 *
	 * @param quantities siparis kalemi: miktar
	 * @param shipment   durum gecmisine yazilan sevkiyat numarasi
	 */
	void departed(long orderId, Map<Long, BigDecimal> quantities, String shipment, long userId);

	/** Siparisin yolda sevkiyati kalmadi; gonderildi ise teslim edildi olur. */
	void allDelivered(long orderId, String shipment, long userId);

}
