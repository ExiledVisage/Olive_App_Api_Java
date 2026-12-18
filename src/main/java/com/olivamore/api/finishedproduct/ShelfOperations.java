package com.olivamore.api.finishedproduct;

import com.olivamore.api.finishedproduct.storage.FinishedProductStorageService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Bitmis urun raflarinin diger modullere acik kismi: siparis hazirlanirken raftan alma ve hazir siparis
 * iptalinde rafa geri koyma, sevkiyatla raftan cikis ve rafa giris. Dort sayim depo ekranindakiyle ayni yoldan guncellenir.
 */
@Component
public class ShelfOperations {

	private final FinishedProductStorageService flow;
	private final JdbcClient jdbc;

	ShelfOperations(FinishedProductStorageService flow, JdbcClient jdbc) {
		this.flow = flow;
		this.jdbc = jdbc;
	}

	/** Raftan alinacak: raf, urun, adet. */
	public record Pick(long slotId, long productId, long quantity) {
	}

	public void pickForOrder(long orderId, List<Pick> picks, Long actorId) {
		flow.pickForOrder(orderId,
			picks.stream().map(p -> new FinishedProductStorageService.Pick(p.slotId(), p.productId(),
				p.quantity())).toList(),
			actorId);
	}

	public void returnOrderPicks(long orderId, Long actorId) {
		flow.returnOrderPicks(orderId, actorId);
	}

	/** Sevkiyatla gelen urunun konacagi raf ve adet. */
	public record Placement(long slotId, long quantity) {
	}

	/** Urunu alabilecek raf. @param stored rafta bu urunden duran adet */
	public record FreeSlot(long id, String storageName, String slotName, int free, int stored) {
	}

	/** Sevkiyat yola cikti. @param leavesCompany firmaya gidiyor: sirket stogundan da duser */
	public void shipOut(long slotId, long productId, long quantity, long shipmentLineId, boolean leavesCompany,
		long actorId, String note) {
		flow.shipOut(slotId, productId, quantity, shipmentLineId, leavesCompany, actorId, note);
	}

	/** Sevkiyat geldi. @param carried yola cikan adet; firmadan gelende 0 */
	public void receiveShipment(long productId, long carried, List<Placement> placements, long shipmentLineId,
		long actorId, String note) {
		flow.receiveShipment(productId, carried, placements.stream()
			.map(p -> new FinishedProductStorageService.SlotQuantity(p.slotId(), p.quantity())).toList(), shipmentLineId,
			actorId, note);
	}

	/** Acik depolarda hacmi uyan, baska urune ayrilmamis, yeri olan raflar; once bu urunun durduklari. */
	public List<FreeSlot> freeSlots(long productId) {
		return jdbc.sql("""
			select s.id, d.name as storage_name, s.name as slot_name, s.max_quantity - s.current_quantity as free,
				coalesce(k.quantity, 0) as stored
			from finished_product_storage_slots s
			join finished_product_storages d on d.id = s.finished_product_storage_id and d.is_active
			join finished_products p on p.id = :product and p.volume_litre = s.volume_litre
			left join finished_product_storage_slot_stocks k on k.finished_product_storage_slot_id = s.id
				and k.finished_product_id = p.id
			where s.max_quantity > s.current_quantity
				and (s.finished_product_id is null or s.finished_product_id = p.id)
			order by coalesce(k.quantity, 0) > 0 desc, d.name, s.name, s.id
			""").param("product", productId).query(FreeSlot.class).list();
	}

}
