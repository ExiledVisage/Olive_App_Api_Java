/**
 * Sirketler ve fabrikalar (docs/MULTI_TENANCY.md): fabrika listesi, kullanicinin girebildigi fabrikalar ve istegin
 * fabrikasi. Giris yapmis istek {@code X-Factory-Id} basligiyla bir fabrikayi secer ({@link FactoryFilter});
 * fabrikanin tablolari satir guvenligiyle o fabrikaya suzulur
 * ({@link com.olivamore.api.shared.factory.FactoryContext}).
 */
@ApplicationModule(displayName = "Factory")
package com.olivamore.api.factory;

import org.springframework.modulith.ApplicationModule;
