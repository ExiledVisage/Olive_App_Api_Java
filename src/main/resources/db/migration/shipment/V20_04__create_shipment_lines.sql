-- shipment_lines: yuk satirlari. bulk: tanktaki ya da partideki materyal; product: raftaki bitmis urun; packaging:
-- ambalaj lotu; other: stokta izlenmeyen. Kaynagi alan fabrika goremez (RLS): ad, kaynak etiketi ve yaklasik kg
-- satira kopyalanir. Firmadan gelen sevkiyatta kaynak yoktur, aciklama yazilir.

CREATE TABLE shipment_lines (
    id bigint NOT NULL,
    shipment_id bigint NOT NULL,
    position integer NOT NULL,
    kind character varying(20) NOT NULL,
    material_id bigint,
    finished_product_id bigint,
    slot_id bigint,
    packaging_lot_id bigint,
    description character varying(255) NOT NULL,
    source_label character varying(255),
    quantity numeric(14,4) NOT NULL,
    unit character varying(20) NOT NULL,
    weight_kg numeric(14,4),
    received_quantity numeric(14,4),
    CONSTRAINT shipment_lines_kind_check CHECK (kind IN ('bulk', 'product', 'packaging', 'other')),
    CONSTRAINT shipment_lines_quantity_check CHECK (quantity > 0 AND received_quantity >= 0)
);

CREATE SEQUENCE shipment_lines_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE shipment_lines_id_seq OWNED BY shipment_lines.id;

ALTER TABLE ONLY shipment_lines ALTER COLUMN id SET DEFAULT nextval('shipment_lines_id_seq'::regclass);

ALTER TABLE ONLY shipment_lines
    ADD CONSTRAINT shipment_lines_pkey PRIMARY KEY (id);

ALTER TABLE ONLY shipment_lines
    ADD CONSTRAINT shipment_lines_shipment_id_fkey FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE CASCADE;

ALTER TABLE ONLY shipment_lines
    ADD CONSTRAINT shipment_lines_material_id_fkey FOREIGN KEY (material_id) REFERENCES materials(id) ON DELETE SET NULL;

ALTER TABLE ONLY shipment_lines
    ADD CONSTRAINT shipment_lines_finished_product_id_fkey FOREIGN KEY (finished_product_id) REFERENCES finished_products(id) ON DELETE SET NULL;

ALTER TABLE ONLY shipment_lines
    ADD CONSTRAINT shipment_lines_slot_id_fkey FOREIGN KEY (slot_id) REFERENCES finished_product_storage_slots(id) ON DELETE SET NULL;

ALTER TABLE ONLY shipment_lines
    ADD CONSTRAINT shipment_lines_packaging_lot_id_fkey FOREIGN KEY (packaging_lot_id) REFERENCES packaging_lots(id) ON DELETE SET NULL;

CREATE INDEX shipment_lines_shipment_index ON shipment_lines USING btree (shipment_id, position);

ALTER TABLE shipment_lines ENABLE ROW LEVEL SECURITY;

CREATE POLICY shipment_lines_factory ON shipment_lines
    USING (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id))
    WITH CHECK (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id));
