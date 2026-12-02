-- companies: sirket; fabrikalar, kullanicilar, katalog ve entegrasyonlar sirketin (docs/MULTI_TENANCY.md).
-- Simdilik tek sirket; ilk satir burada acilir, adi uygulamadan degistirilir.

CREATE TABLE companies (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);

CREATE SEQUENCE companies_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE companies_id_seq OWNED BY companies.id;

ALTER TABLE ONLY companies ALTER COLUMN id SET DEFAULT nextval('companies_id_seq'::regclass);

ALTER TABLE ONLY companies
    ADD CONSTRAINT companies_pkey PRIMARY KEY (id);

INSERT INTO companies (name, created_at, updated_at) VALUES ('Olivamore', now(), now());
