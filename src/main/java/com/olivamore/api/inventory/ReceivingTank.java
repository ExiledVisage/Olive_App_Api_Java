package com.olivamore.api.inventory;

import java.math.BigDecimal;
import java.util.List;

/**
 * Verilen urun tipini kabul edebilecek son tank. Ozellik kurallari burada bakilmaz, giriste bakilir.
 *
 * @param free bos kapasite, {@code unit} biriminde
 * @param contents tanktaki urun tiplerinin adlari; bossa tank bos
 */
public record ReceivingTank(long id, String name, String code, BigDecimal free, String unit, List<String> contents) {
}
