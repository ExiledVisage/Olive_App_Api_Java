/**
 * Sirket geneli (docs/COMPANY_OVERVIEW.md): fabrika secmeden butun sirketin ekranlari. Uclar {@code /api/company/**}
 * altinda, butun fabrikalarla acilir ({@code FactoryFilter}); her uc {@code company.overview} ister, sayfanin
 * bolumleri ayrica kendi gorme iznine bakar ve izin yoksa govdede yer almaz.
 */
@ApplicationModule(displayName = "Company")
package com.olivamore.api.company;

import org.springframework.modulith.ApplicationModule;
