/**
 * Platform yonetimi, super admin (docs/MULTI_TENANCY.md): sirket listesi ve ozeti, yeni sirket (sema, ilk fabrika,
 * ilk admin), pasiflestirme, ek admin, sirkete admin olarak girip cikma ve denetim kaydi. Uclar
 * {@code /api/platform/} altinda; hicbir sirketin kapsaminda calismaz, sirket verisine her sirketin kendi roluyle
 * ulasir. Ilk super admin komut satirindan acilir ({@link SuperAdminCommand}).
 */
@ApplicationModule(displayName = "Platform")
package com.olivamore.api.platform;

import org.springframework.modulith.ApplicationModule;
