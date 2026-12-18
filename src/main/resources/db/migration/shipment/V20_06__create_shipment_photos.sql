-- shipment_photos: soforun teslimde cektigi fotograf (docs/FACTORY_NETWORK.md 6). Telefonda kucultulup gonderilir;
-- sevkiyat basina bir tane.

CREATE TABLE shipment_photos (
    shipment_id bigint NOT NULL,
    content_type character varying(20) NOT NULL,
    content bytea NOT NULL,
    created_at timestamp(0) without time zone NOT NULL,
    CONSTRAINT shipment_photos_pkey PRIMARY KEY (shipment_id),
    CONSTRAINT shipment_photos_type_check CHECK (content_type IN ('image/jpeg', 'image/png')),
    CONSTRAINT shipment_photos_shipment_id_fkey FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE CASCADE
);

ALTER TABLE shipment_photos ENABLE ROW LEVEL SECURITY;

CREATE POLICY shipment_photos_factory ON shipment_photos
    USING (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id))
    WITH CHECK (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id));
