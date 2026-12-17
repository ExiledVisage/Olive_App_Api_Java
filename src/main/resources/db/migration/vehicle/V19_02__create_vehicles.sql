-- vehicles: araclar (docs/FACTORY_NETWORK.md 3). Aidiyet: factory (factory_id), company (sirketin ortak araci),
-- partner (nakliyeci firmanin, partner_id), rented (kiralik; kimden: partner_id ya da rented_from, bitis
-- rental_ends_on). Kabindeki QR'in kodu qr_token: rastgele, saklanir; yenilenince eskisi gecersiz olur.

CREATE TABLE vehicles (
    id bigint NOT NULL,
    plate character varying(20) NOT NULL,
    vehicle_type_id bigint NOT NULL,
    name character varying(100),
    capacity_kg numeric(12,2),
    capacity_liters numeric(12,2),
    owner_type character varying(20) NOT NULL,
    factory_id bigint,
    partner_id bigint,
    rented_from character varying(255),
    rental_ends_on date,
    inspection_until date,
    insurance_until date,
    note text,
    qr_token character varying(40) NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT vehicles_owner_type_check CHECK (owner_type IN ('factory', 'company', 'partner', 'rented')),
    CONSTRAINT vehicles_factory_owner_check CHECK ((owner_type = 'factory') = (factory_id IS NOT NULL)),
    CONSTRAINT vehicles_partner_owner_check CHECK (owner_type <> 'partner' OR partner_id IS NOT NULL),
    CONSTRAINT vehicles_capacity_check CHECK ((capacity_kg IS NULL OR capacity_kg > 0)
        AND (capacity_liters IS NULL OR capacity_liters > 0))
);

CREATE SEQUENCE vehicles_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE vehicles_id_seq OWNED BY vehicles.id;

ALTER TABLE ONLY vehicles ALTER COLUMN id SET DEFAULT nextval('vehicles_id_seq'::regclass);

ALTER TABLE ONLY vehicles
    ADD CONSTRAINT vehicles_pkey PRIMARY KEY (id);

ALTER TABLE ONLY vehicles
    ADD CONSTRAINT vehicles_plate_unique UNIQUE (plate);

ALTER TABLE ONLY vehicles
    ADD CONSTRAINT vehicles_qr_token_unique UNIQUE (qr_token);

ALTER TABLE ONLY vehicles
    ADD CONSTRAINT vehicles_type_fkey FOREIGN KEY (vehicle_type_id) REFERENCES vehicle_types(id);

ALTER TABLE ONLY vehicles
    ADD CONSTRAINT vehicles_factory_fkey FOREIGN KEY (factory_id) REFERENCES factories(id);

ALTER TABLE ONLY vehicles
    ADD CONSTRAINT vehicles_partner_fkey FOREIGN KEY (partner_id) REFERENCES partners(id);

CREATE INDEX vehicles_factory_index ON vehicles USING btree (factory_id);
