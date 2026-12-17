-- factory_menus: turu olan fabrikada gorunen menuler (docs/FACTORY_NETWORK.md 1). Tur verilince ya da "presete
-- don" ile turlerin presetlerinden (platform.factory_kind_menus) yeniden olusur; super admin tek tek degistirir.
-- Turu olmayan fabrikada kullanilmaz (butun menuler gorunur).

CREATE TABLE factory_menus (
    factory_id bigint NOT NULL,
    menu_key character varying(50) NOT NULL
);

ALTER TABLE ONLY factory_menus
    ADD CONSTRAINT factory_menus_pkey PRIMARY KEY (factory_id, menu_key);

ALTER TABLE ONLY factory_menus
    ADD CONSTRAINT factory_menus_factory_fkey FOREIGN KEY (factory_id) REFERENCES factories(id) ON DELETE CASCADE;
