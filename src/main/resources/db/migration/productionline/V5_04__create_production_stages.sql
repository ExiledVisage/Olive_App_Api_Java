-- production_stages: hattin asamalari (sirali)

CREATE TABLE production_stages (
    id bigint NOT NULL,
    factory_id bigint DEFAULT current_factory_id() NOT NULL,
    production_line_id bigint NOT NULL,
    process_type_id bigint,
    name character varying(255),
    stage_order integer NOT NULL,
    is_required boolean DEFAULT true NOT NULL,
    requires_approval boolean DEFAULT false NOT NULL,
    uses_machine boolean DEFAULT false NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);

CREATE SEQUENCE production_stages_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE production_stages_id_seq OWNED BY production_stages.id;

ALTER TABLE ONLY production_stages ALTER COLUMN id SET DEFAULT nextval('production_stages_id_seq'::regclass);

ALTER TABLE ONLY production_stages
    ADD CONSTRAINT production_stages_pkey PRIMARY KEY (id);

ALTER TABLE ONLY production_stages
    ADD CONSTRAINT production_stages_production_line_id_stage_order_unique UNIQUE (production_line_id, stage_order);

ALTER TABLE ONLY production_stages
    ADD CONSTRAINT production_stages_process_type_id_foreign FOREIGN KEY (process_type_id)
        REFERENCES process_types(id) ON DELETE RESTRICT;

ALTER TABLE ONLY production_stages
    ADD CONSTRAINT production_stages_production_line_id_foreign FOREIGN KEY (production_line_id)
        REFERENCES production_lines(id) ON DELETE CASCADE;

ALTER TABLE ONLY production_stages
    ADD CONSTRAINT production_stages_factory_fk FOREIGN KEY (factory_id) REFERENCES factories(id);

CREATE INDEX production_stages_factory_index ON production_stages USING btree (factory_id);

ALTER TABLE production_stages ENABLE ROW LEVEL SECURITY;

CREATE POLICY production_stages_factory ON production_stages
    USING (factory_id = current_factory_id()) WITH CHECK (factory_id = current_factory_id());
