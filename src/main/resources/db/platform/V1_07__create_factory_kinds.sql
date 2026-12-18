-- Fabrika turleri ve menu presetleri (docs/FACTORY_NETWORK.md 1). Butun sirketlerde ayni; yalniz super admin
-- degistirir. Bir fabrikaya tur verilince fabrikanin menu listesi bu presetlerden olusur (sirketin semasinda
-- factory_menus); preset sonradan degisirse var olan fabrikalarin listesi kendiliginden degismez.
--
-- app_menus: gizlenebilen menuler. key uygulamadaki menu satirinin anahtari; listede olmayan menuler (Mesai,
-- Bildirimler, Yonetim, Ayarlar) her fabrikada gorunur.

CREATE TABLE app_menus (
    key character varying(50) NOT NULL,
    name character varying(255) NOT NULL,
    section character varying(100) NOT NULL,
    position integer NOT NULL
);

ALTER TABLE ONLY app_menus
    ADD CONSTRAINT app_menus_pkey PRIMARY KEY (key);

CREATE TABLE factory_kinds (
    key character varying(50) NOT NULL,
    name character varying(255) NOT NULL,
    position integer NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT factory_kinds_key_check CHECK (key ~ '^[a-z][a-z0-9_]{1,49}$')
);

ALTER TABLE ONLY factory_kinds
    ADD CONSTRAINT factory_kinds_pkey PRIMARY KEY (key);

ALTER TABLE ONLY factory_kinds
    ADD CONSTRAINT factory_kinds_name_unique UNIQUE (name);

-- factory_kind_menus: turun preseti (turdeki fabrikada gorunen menuler)
CREATE TABLE factory_kind_menus (
    kind_key character varying(50) NOT NULL,
    menu_key character varying(50) NOT NULL
);

ALTER TABLE ONLY factory_kind_menus
    ADD CONSTRAINT factory_kind_menus_pkey PRIMARY KEY (kind_key, menu_key);

ALTER TABLE ONLY factory_kind_menus
    ADD CONSTRAINT factory_kind_menus_kind_fkey FOREIGN KEY (kind_key) REFERENCES factory_kinds(key) ON DELETE CASCADE;

ALTER TABLE ONLY factory_kind_menus
    ADD CONSTRAINT factory_kind_menus_menu_fkey FOREIGN KEY (menu_key) REFERENCES app_menus(key) ON DELETE CASCADE;

-- Kodda tanimli referans satirlari: menu anahtarlari uygulamadaki menuyle ayni

insert into app_menus (key, name, section, position) values
	('calendar', 'Takvim', 'Üretim', 1),
	('day_batches', 'Günlük partiler', 'Üretim', 2),
	('qr_scan', 'QR okut', 'Üretim', 3),
	('suppliers', 'Tedarikçiler', 'Üretim', 4),
	('production_products', 'Ürünler', 'Üretim', 5),
	('production_lines', 'Üretim hatları', 'Üretim', 6),
	('machines', 'Makineler', 'Üretim', 7),
	('recipes', 'Formüller', 'Üretim', 8),
	('filling_runs', 'Dolum koşuları', 'Üretim', 9),
	('storage_units', 'Depo yönetimi', 'Stok ve depo', 10),
	('materials', 'Materyaller', 'Stok ve depo', 11),
	('finished_products', 'Bitmiş ürünler', 'Stok ve depo', 12),
	('product_storages', 'Ürün depoları', 'Stok ve depo', 13),
	('packaging', 'Ambalaj', 'Stok ve depo', 14),
	('product_suppliers', 'Ürün tedarikçileri', 'Stok ve depo', 15),
	('orders', 'Siparişler', 'Satış', 16),
	('customers', 'Müşteriler', 'Satış', 17),
	('partners', 'Firmalar', 'Satış', 18),
	('shipments', 'Sevkiyatlar', 'Sevkiyat', 19),
	('vehicles', 'Araçlar', 'Sevkiyat', 20),
	('analytics', 'Analiz', 'Raporlar', 21),
	('quality', 'Kalite', 'Raporlar', 22);

-- Baslangic presetleri (super admin degistirir)

insert into factory_kinds (key, name, position, created_at, updated_at) values
	('pressing', 'Sıkım', 1, now(), now()),
	('pomace', 'Pirina', 2, now(), now()),
	('packaging', 'Paketleme', 3, now(), now()),
	('distribution', 'Dağıtım', 4, now(), now());

insert into factory_kind_menus (kind_key, menu_key)
select 'pressing', key from app_menus where key in ('calendar', 'day_batches', 'qr_scan', 'suppliers',
	'production_products', 'production_lines', 'machines', 'storage_units', 'materials', 'partners', 'shipments', 'vehicles',
	'analytics', 'quality');

insert into factory_kind_menus (kind_key, menu_key)
select 'pomace', key from app_menus where key in ('calendar', 'day_batches', 'qr_scan', 'suppliers',
	'production_products', 'production_lines', 'machines', 'storage_units', 'materials', 'partners', 'shipments', 'vehicles',
	'analytics', 'quality');

insert into factory_kind_menus (kind_key, menu_key)
select 'packaging', key from app_menus where key in ('qr_scan', 'production_products', 'production_lines',
	'machines', 'recipes', 'filling_runs', 'storage_units', 'materials', 'finished_products', 'product_storages',
	'packaging', 'product_suppliers', 'orders', 'customers', 'partners', 'shipments', 'vehicles',
	'analytics', 'quality');

insert into factory_kind_menus (kind_key, menu_key)
select 'distribution', key from app_menus where key in ('production_products', 'finished_products',
	'product_storages', 'orders', 'customers', 'partners', 'shipments', 'vehicles',
	'analytics', 'quality');
