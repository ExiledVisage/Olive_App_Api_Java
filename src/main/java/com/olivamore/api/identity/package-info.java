/**
 * Kimlik ve yetki: kullanicilar, roller, izinler (kullaniciya dogrudan ya da rol uzerinden), JWT access token'lar,
 * donen refresh token'lar, giris ve rate limit. Herkese acik kayit yok: sirketi ve ilk admini super admin
 * acar, digerlerini sirketin admini (docs/MULTI_TENANCY.md).
 * <p>
 * {@code /api/**} altindaki her endpoint giris ister (acik olanlar SecurityConfig'te). Diger moduller yetkiyi
 * controller'da {@code @PreAuthorize("hasAuthority('izin')")}, giris yapan kullaniciyi
 * {@code @AuthenticationPrincipal} {@link com.olivamore.api.identity.CurrentUser} ile alir.
 */
@ApplicationModule(displayName = "Identity")
package com.olivamore.api.identity;

import org.springframework.modulith.ApplicationModule;
