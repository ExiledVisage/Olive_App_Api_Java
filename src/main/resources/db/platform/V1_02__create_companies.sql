-- companies: sirketler (docs/MULTI_TENANCY.md). slug kisa ad: sema (company_<slug>), veritabani rolu
-- (company_<slug>_app) ve herkese acik QR baglantisi (/api/public/<slug>/...) bundan; acildiktan sonra degismez.
-- Pasif sirketin kullanicilari giris yapamaz, acik oturumlari duser; veri silinmez.

CREATE TABLE companies (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    slug character varying(40) NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT companies_slug_check CHECK (slug ~ '^[a-z][a-z0-9]{1,39}$')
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

ALTER TABLE ONLY companies
    ADD CONSTRAINT companies_slug_unique UNIQUE (slug);

-- Sirket rolu yalniz kendi sirketinin satirini okur (adi, kisa adi).
ALTER TABLE companies ENABLE ROW LEVEL SECURITY;

CREATE POLICY companies_own ON companies
    USING (id = current_company_id());
