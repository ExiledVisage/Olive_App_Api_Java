-- partner_sites: firmanin tesisleri (fabrika, depo, sube; docs/FACTORY_NETWORK.md 2). Sevkiyatin firma ucu bir
-- tesistir. Konum istege bagli (haritada gosterim, varis).

CREATE TABLE partner_sites (
    id bigint NOT NULL,
    partner_id bigint NOT NULL,
    name character varying(255) NOT NULL,
    city character varying(100),
    district character varying(100),
    address text,
    latitude numeric(10,7),
    longitude numeric(10,7),
    note text,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);

CREATE SEQUENCE partner_sites_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE partner_sites_id_seq OWNED BY partner_sites.id;

ALTER TABLE ONLY partner_sites ALTER COLUMN id SET DEFAULT nextval('partner_sites_id_seq'::regclass);

ALTER TABLE ONLY partner_sites
    ADD CONSTRAINT partner_sites_pkey PRIMARY KEY (id);

ALTER TABLE ONLY partner_sites
    ADD CONSTRAINT partner_sites_partner_fkey FOREIGN KEY (partner_id) REFERENCES partners(id) ON DELETE CASCADE;

CREATE INDEX partner_sites_partner_index ON partner_sites USING btree (partner_id);
