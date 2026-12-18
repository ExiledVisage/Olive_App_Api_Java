-- shipments: sevkiyatlar (docs/FACTORY_NETWORK.md 4). Her uc ya sirketin fabrikasi ya da bir firma (istenirse
-- tesisi); en az biri fabrika. Iki ucun fabrikasi da satiri gorur. Plaka ve sofor adi kayda kopyalanir: arac ya da
-- hesap silinse de sevkiyatta kalir. origin_company ve origin_token: firmadan gelende gonderenin okutulan paylasimi
-- (OleOS kullanan baska sirketin kisa adi ve anahtari); icerigi kopyalanmaz, her acilista gonderenden okunur. order_id: siparisten acilan sevkiyat (5b).
-- carrier_name: nakliye ya da kargo firmasi,
-- tracking_number: kargonun takip numarasi ya da baglantisi; varsa plaka ve sofor aranmaz.
-- is_pickup: zeytin toplama seferi (7); cikis ucu ve yuk satiri yok, duraklari pickup_stops. arrived_at: soforun fabrikamiza varisi; teslim alininca durum degisir. Stok bu tablodan degismez (5. ve 6. asama).

CREATE TABLE shipments (
    id bigint NOT NULL,
    number character varying(20) NOT NULL,
    from_factory_id bigint,
    from_partner_id bigint,
    from_site_id bigint,
    to_factory_id bigint,
    to_partner_id bigint,
    to_site_id bigint,
    order_id bigint,
    is_pickup boolean DEFAULT false NOT NULL,
    release_mode character varying(10),
    weighing_mode character varying(10),
    vehicle_id bigint,
    vehicle_plate character varying(20),
    driver_user_id bigint,
    driver_name character varying(255),
    driver_phone character varying(30),
    carrier_name character varying(255),
    tracking_number character varying(255),
    status character varying(20) DEFAULT 'preparing'::character varying NOT NULL,
    planned_at timestamp(0) without time zone,
    note text,
    loss_percent_limit numeric(5,2) NOT NULL,
    loss_piece_limit integer NOT NULL,
    departure_gross_kg numeric(12,2),
    departure_tare_kg numeric(12,2),
    departed_at timestamp(0) without time zone,
    departed_by bigint,
    arrived_at timestamp(0) without time zone,
    arrival_gross_kg numeric(12,2),
    arrival_tare_kg numeric(12,2),
    delivered_at timestamp(0) without time zone,
    delivered_by bigint,
    receiver_name character varying(255),
    origin_company character varying(63),
    origin_token character varying(40),
    is_discrepant boolean DEFAULT false NOT NULL,
    discrepancy_reason text,
    cancelled_at timestamp(0) without time zone,
    cancelled_by bigint,
    created_by bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT shipments_status_check CHECK (status IN ('preparing', 'in_transit', 'delivered', 'cancelled')),
    CONSTRAINT shipments_from_check CHECK (num_nonnulls(from_factory_id, from_partner_id)
        = CASE WHEN is_pickup THEN 0 ELSE 1 END),
    CONSTRAINT shipments_pickup_check CHECK ((is_pickup AND to_factory_id IS NOT NULL
            AND release_mode IN ('each', 'all') AND release_mode IS NOT NULL
            AND weighing_mode IN ('per_stop', 'total') AND weighing_mode IS NOT NULL)
        OR (NOT is_pickup AND num_nonnulls(release_mode, weighing_mode) = 0)),
    CONSTRAINT shipments_to_check CHECK (num_nonnulls(to_factory_id, to_partner_id) = 1),
    CONSTRAINT shipments_order_check CHECK (order_id IS NULL OR (from_factory_id IS NOT NULL AND to_partner_id IS NOT NULL)),
    CONSTRAINT shipments_own_end_check CHECK (from_factory_id IS NOT NULL OR to_factory_id IS NOT NULL),
    CONSTRAINT shipments_different_ends_check CHECK (from_factory_id <> to_factory_id),
    CONSTRAINT shipments_departure_weight_check CHECK (num_nonnulls(departure_gross_kg, departure_tare_kg) <> 1
        AND departure_tare_kg >= 0 AND departure_gross_kg > departure_tare_kg),
    CONSTRAINT shipments_arrival_weight_check CHECK (num_nonnulls(arrival_gross_kg, arrival_tare_kg) <> 1
        AND arrival_tare_kg >= 0 AND arrival_gross_kg > arrival_tare_kg),
    CONSTRAINT shipments_limits_check CHECK (loss_percent_limit BETWEEN 0 AND 100 AND loss_piece_limit >= 0),
    CONSTRAINT shipments_origin_check CHECK (num_nonnulls(origin_company, origin_token) <> 1
        AND (origin_token IS NULL OR from_partner_id IS NOT NULL)),
    CONSTRAINT shipments_tracking_check CHECK (tracking_number IS NULL OR carrier_name IS NOT NULL),
    CONSTRAINT shipments_number_unique UNIQUE (number)
);

CREATE SEQUENCE shipments_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE shipments_id_seq OWNED BY shipments.id;

ALTER TABLE ONLY shipments ALTER COLUMN id SET DEFAULT nextval('shipments_id_seq'::regclass);

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_pkey PRIMARY KEY (id);

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_order_id_fkey FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE RESTRICT;

CREATE INDEX shipments_order_id_index ON shipments USING btree (order_id);

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_from_factory_id_fkey FOREIGN KEY (from_factory_id) REFERENCES factories(id);

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_to_factory_id_fkey FOREIGN KEY (to_factory_id) REFERENCES factories(id);

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_from_partner_id_fkey FOREIGN KEY (from_partner_id) REFERENCES partners(id);

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_to_partner_id_fkey FOREIGN KEY (to_partner_id) REFERENCES partners(id);

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_from_site_id_fkey FOREIGN KEY (from_site_id) REFERENCES partner_sites(id);

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_to_site_id_fkey FOREIGN KEY (to_site_id) REFERENCES partner_sites(id);

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_vehicle_id_fkey FOREIGN KEY (vehicle_id) REFERENCES vehicles(id) ON DELETE SET NULL;

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_driver_user_id_fkey FOREIGN KEY (driver_user_id) REFERENCES users(id) ON DELETE SET NULL;

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_departed_by_fkey FOREIGN KEY (departed_by) REFERENCES users(id) ON DELETE SET NULL;

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_delivered_by_fkey FOREIGN KEY (delivered_by) REFERENCES users(id) ON DELETE SET NULL;

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_cancelled_by_fkey FOREIGN KEY (cancelled_by) REFERENCES users(id) ON DELETE SET NULL;

ALTER TABLE ONLY shipments
    ADD CONSTRAINT shipments_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(id) ON DELETE SET NULL;

CREATE INDEX shipments_driver_index ON shipments USING btree (driver_user_id, status);

CREATE INDEX shipments_from_factory_index ON shipments USING btree (from_factory_id, status);

CREATE INDEX shipments_to_factory_index ON shipments USING btree (to_factory_id, status);

ALTER TABLE shipments ENABLE ROW LEVEL SECURITY;

CREATE POLICY shipments_factory ON shipments
    USING (factory_visible(from_factory_id) OR factory_visible(to_factory_id))
    WITH CHECK (factory_visible(from_factory_id) OR factory_visible(to_factory_id));
