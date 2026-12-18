-- order_items: siparis kalemleri; unit_price KDV dahil, indirim sonrasi birim fiyat (bos: urunun liste fiyati
-- faturada kullanilir), vat_rate kalem yazilirken urunden alinir (docs/INVOICES.md).
-- Kalem hazir urun, dokme (urun tipi) ya da ambalajdir (docs/FACTORY_NETWORK.md 5b); bedelsiz sipariste fiyat bos.
-- shipped_quantity: yola cikan sevkiyatlarin toplami.

CREATE TABLE order_items (
    id bigint NOT NULL,
    factory_id bigint DEFAULT current_factory_id() NOT NULL,
    order_id bigint NOT NULL,
    kind character varying(20) DEFAULT 'product'::character varying NOT NULL,
    finished_product_id bigint,
    production_product_type_id bigint,
    packaging_item_id bigint,
    quantity numeric(14,3) NOT NULL,
    unit character varying(20) DEFAULT 'ADET'::character varying NOT NULL,
    shipped_quantity numeric(14,3) DEFAULT 0 NOT NULL,
    unit_price numeric(12,2),
    vat_rate integer NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT order_items_kind_check CHECK (num_nonnulls(finished_product_id, production_product_type_id, packaging_item_id) = 1 AND CASE kind
        WHEN 'product' THEN finished_product_id IS NOT NULL
        WHEN 'bulk' THEN production_product_type_id IS NOT NULL
        WHEN 'packaging' THEN packaging_item_id IS NOT NULL ELSE false END),
    CONSTRAINT order_items_shipped_check CHECK (shipped_quantity BETWEEN 0 AND quantity),
    CONSTRAINT order_items_unit_price_check CHECK (unit_price >= 0),
    CONSTRAINT order_items_vat_rate_check CHECK (vat_rate IN (0, 1, 10, 20))
);

CREATE SEQUENCE order_items_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE order_items_id_seq OWNED BY order_items.id;

ALTER TABLE ONLY order_items ALTER COLUMN id SET DEFAULT nextval('order_items_id_seq'::regclass);

ALTER TABLE ONLY order_items
    ADD CONSTRAINT order_item_unique UNIQUE (order_id, finished_product_id);

ALTER TABLE ONLY order_items
    ADD CONSTRAINT order_items_type_unique UNIQUE (order_id, production_product_type_id);

ALTER TABLE ONLY order_items
    ADD CONSTRAINT order_items_packaging_unique UNIQUE (order_id, packaging_item_id);

ALTER TABLE ONLY order_items
    ADD CONSTRAINT order_items_production_product_type_id_fkey FOREIGN KEY (production_product_type_id)
        REFERENCES production_product_types(id) ON DELETE RESTRICT;

ALTER TABLE ONLY order_items
    ADD CONSTRAINT order_items_packaging_item_id_fkey FOREIGN KEY (packaging_item_id)
        REFERENCES packaging_items(id) ON DELETE RESTRICT;

ALTER TABLE ONLY order_items
    ADD CONSTRAINT order_items_pkey PRIMARY KEY (id);

ALTER TABLE ONLY order_items
    ADD CONSTRAINT order_items_finished_product_id_foreign FOREIGN KEY (finished_product_id)
        REFERENCES finished_products(id) ON DELETE RESTRICT;

ALTER TABLE ONLY order_items
    ADD CONSTRAINT order_items_order_id_foreign FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE CASCADE;

ALTER TABLE ONLY order_items
    ADD CONSTRAINT order_items_factory_fk FOREIGN KEY (factory_id) REFERENCES factories(id);

CREATE INDEX order_items_factory_index ON order_items USING btree (factory_id);

ALTER TABLE order_items ENABLE ROW LEVEL SECURITY;

CREATE POLICY order_items_factory ON order_items
    USING (factory_visible(factory_id)) WITH CHECK (factory_visible(factory_id));
