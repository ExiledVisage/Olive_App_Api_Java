package com.olivamore.api.company;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Genel sayfasi: sirketin bugunu. Kullanicinin gorme izni olmayan sayilar ve olaylar govdede yer almaz (bos degil,
 * hic yok).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record CompanyTodayResponse(String date, String company, Totals totals, List<FactoryDay> factories,
	List<Event> events) {

	/**
	 * @param oliveKg         bugun kabul edilen zeytin (teslimatlar)
	 * @param completedBatches bugun biten parti
	 * @param filledUnits     bugun biten dolumlarin adedi
	 * @param tripsDeparted   bugun yola cikan sevkiyat
	 * @param vehiclesOnRoad  su an yolda olan arac
	 * @param atWork          su an iceride olan kisi
	 * @param onLeave         bugun onayli izinde olan kisi
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Totals(Double oliveKg, Long completedBatches, Long filledUnits, Long tripsDeparted, Long vehiclesOnRoad,
		Long atWork, Long onLeave) {
	}

	/**
	 * Fabrikanin bugunu.
	 *
	 * @param activeBatches   uretimde olan parti
	 * @param runningFills    suren dolum
	 * @param waitingShipments hazirlanan (yola cikmamis) sevkiyat
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record FactoryDay(long id, String name, String code, Double oliveKg, Long activeBatches, Long runningFills,
		Long waitingShipments, Long atWork) {
	}

	/**
	 * Akisin bir satiri; metni uygulama {@code kind}'a gore kurar.
	 *
	 * @param kind     batch_received, batch_completed, stage_completed, run_completed, order_status,
	 *                 shipment_departed, shipment_arrived, shipment_delivered, leave_requested
	 * @param subject  parti kodu, urun, musteri, sevkiyat numarasi ya da kisi
	 * @param detail   tedarikci, asama, siparisin kaynagi, sevkiyatin cikis yeri
	 * @param target   sevkiyatin varis yeri
	 * @param status   siparisin yeni durumu ya da izin turu
	 * @param quantity kilo, adet ya da gun
	 */
	record Event(String kind, LocalDateTime at, Long factoryId, Long refId, String subject, String detail,
		String target, String status, Double quantity) {
	}

}
