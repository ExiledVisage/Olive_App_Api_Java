-- production_line_output_production_products: hattin cikti urunleri

CREATE TABLE production_line_output_production_products (
    id bigint NOT NULL,
    factory_id bigint DEFAULT current_factory_id() NOT NULL,
    production_line_id bigint NOT NULL,
    production_product_id bigint NOT NULL,
    sort_order integer DEFAULT 1 NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    production_product_type_id bigint
);

CREATE SEQUENCE production_line_output_production_products_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE production_line_output_production_products_id_seq OWNED BY production_line_output_production_products.id;

ALTER TABLE ONLY production_line_output_production_products ALTER COLUMN id SET DEFAULT nextval('production_line_output_production_products_id_seq'::regclass);

ALTER TABLE ONLY production_line_output_production_products
    ADD CONSTRAINT production_line_output_product_type_unique UNIQUE (production_line_id, production_product_id);

ALTER TABLE ONLY production_line_output_production_products
    ADD CONSTRAINT production_line_output_production_products_pkey PRIMARY KEY (id);

ALTER TABLE ONLY production_line_output_production_products
    ADD CONSTRAINT prod_line_output_product_type_fk FOREIGN KEY (production_product_type_id)
        REFERENCES production_product_types(id) ON DELETE RESTRICT;

ALTER TABLE ONLY production_line_output_production_products
    ADD CONSTRAINT production_line_output_production_products_production_line_id_f FOREIGN KEY (production_line_id)
        REFERENCES production_lines(id) ON DELETE CASCADE;

ALTER TABLE ONLY production_line_output_production_products
    ADD CONSTRAINT production_line_output_production_products_production_product_i FOREIGN KEY (production_product_id)
        REFERENCES production_products(id) ON DELETE RESTRICT;

ALTER TABLE ONLY production_line_output_production_products
    ADD CONSTRAINT production_line_output_production_products_factory_fk FOREIGN KEY (factory_id)
        REFERENCES factories(id);

CREATE INDEX production_line_output_production_products_factory_index
    ON production_line_output_production_products USING btree (factory_id);

ALTER TABLE production_line_output_production_products ENABLE ROW LEVEL SECURITY;

CREATE POLICY production_line_output_production_products_factory ON production_line_output_production_products
    USING (factory_id = current_factory_id()) WITH CHECK (factory_id = current_factory_id());
