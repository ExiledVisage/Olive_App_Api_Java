-- production_batch_output_production_product_types: partinin cikti urun tipleri

CREATE TABLE production_batch_output_production_product_types (
    id bigint NOT NULL,
    factory_id bigint DEFAULT current_factory_id() NOT NULL,
    production_batch_id bigint NOT NULL,
    production_product_type_id bigint NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);

CREATE SEQUENCE production_batch_output_production_product_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE production_batch_output_production_product_types_id_seq OWNED BY production_batch_output_production_product_types.id;

ALTER TABLE ONLY production_batch_output_production_product_types ALTER COLUMN id SET DEFAULT nextval('production_batch_output_production_product_types_id_seq'::regclass);

ALTER TABLE ONLY production_batch_output_production_product_types
    ADD CONSTRAINT production_batch_output_production_product_types_pkey PRIMARY KEY (id);

CREATE INDEX prod_batch_output_batch_idx ON production_batch_output_production_product_types
    USING btree (production_batch_id);

CREATE INDEX prod_batch_output_type_idx ON production_batch_output_production_product_types
    USING btree (production_product_type_id);

ALTER TABLE ONLY production_batch_output_production_product_types
    ADD CONSTRAINT prod_batch_output_batch_fk FOREIGN KEY (production_batch_id)
        REFERENCES production_batches(id) ON DELETE CASCADE;

ALTER TABLE ONLY production_batch_output_production_product_types
    ADD CONSTRAINT prod_batch_output_type_fk FOREIGN KEY (production_product_type_id)
        REFERENCES production_product_types(id) ON DELETE RESTRICT;

ALTER TABLE ONLY production_batch_output_production_product_types
    ADD CONSTRAINT production_batch_output_production_product_type_factory_fk FOREIGN KEY (factory_id)
        REFERENCES factories(id);

CREATE INDEX production_batch_output_production_product_type_factory_index
    ON production_batch_output_production_product_types USING btree (factory_id);

ALTER TABLE production_batch_output_production_product_types ENABLE ROW LEVEL SECURITY;

CREATE POLICY production_batch_output_production_product_type_factory
    ON production_batch_output_production_product_types
    USING (factory_id = current_factory_id()) WITH CHECK (factory_id = current_factory_id());
