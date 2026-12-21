-- factories: sirketin fabrikalari (sema sirketin; docs/MULTI_TENANCY.md). Fabrikanin verisi (hatlar, partiler,
-- tanklar, makineler, dolum, stok, mesai, siparisler) factory_id ile ayrilir (V1_02). code kisa ad (ust cubukta,
-- listelerde), sirket icinde tekil. latitude/longitude: haritadaki yeri (sirket geneli, docs/COMPANY_OVERVIEW.md);
-- bos olabilir. Ilk fabrika burada acilir; sirket acilirken adi ve kodu degistirilebilir.

CREATE TABLE factories (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    code character varying(20) NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    latitude numeric(10,7),
    longitude numeric(10,7),
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);

CREATE SEQUENCE factories_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE factories_id_seq OWNED BY factories.id;

ALTER TABLE ONLY factories ALTER COLUMN id SET DEFAULT nextval('factories_id_seq'::regclass);

ALTER TABLE ONLY factories
    ADD CONSTRAINT factories_pkey PRIMARY KEY (id);

ALTER TABLE ONLY factories
    ADD CONSTRAINT factories_code_unique UNIQUE (code);

INSERT INTO factories (name, code, created_at, updated_at) VALUES ('Merkez', 'MRK', now(), now());
