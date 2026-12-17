-- partners: baska sirketler (firmalar; docs/FACTORY_NETWORK.md 2). Roller: alici (bizden alir), gonderici (bize
-- gonderir), nakliyeci (tasir); bir firma birden fazla rolde olabilir. Alici firmanin musteri kaydi kendiliginden
-- acilir ve customer_id ile baglanir (siparis ve fatura musteriyle calisir); firma degisince musteri de guncellenir.
-- tax_number VKN (10 hane) ya da TCKN (11 hane).

CREATE TABLE partners (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    code character varying(50) NOT NULL,
    tax_number character varying(11),
    tax_office character varying(100),
    phone character varying(50),
    email character varying(255),
    city character varying(100),
    district character varying(100),
    address text,
    note text,
    is_buyer boolean DEFAULT false NOT NULL,
    is_sender boolean DEFAULT false NOT NULL,
    is_carrier boolean DEFAULT false NOT NULL,
    customer_id bigint,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);

CREATE SEQUENCE partners_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE partners_id_seq OWNED BY partners.id;

ALTER TABLE ONLY partners ALTER COLUMN id SET DEFAULT nextval('partners_id_seq'::regclass);

ALTER TABLE ONLY partners
    ADD CONSTRAINT partners_pkey PRIMARY KEY (id);

ALTER TABLE ONLY partners
    ADD CONSTRAINT partners_code_unique UNIQUE (code);

ALTER TABLE ONLY partners
    ADD CONSTRAINT partners_customer_unique UNIQUE (customer_id);

ALTER TABLE ONLY partners
    ADD CONSTRAINT partners_customer_fkey FOREIGN KEY (customer_id) REFERENCES customers(id) ON DELETE SET NULL;

CREATE INDEX partners_is_active_index ON partners USING btree (is_active);
