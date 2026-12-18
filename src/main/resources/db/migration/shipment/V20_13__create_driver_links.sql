-- driver_links: hesabi olmayan soforun girissiz baglantisi (docs/FACTORY_NETWORK.md 6). Anahtari bilen yalniz bu
-- sevkiyati gorur ve yurutur. driver_name: baglantinin verildigi sofor; sevkiyatin soforu degisirse baglanti gecersiz.
-- created_by baglantiyi veren: stok hareketlerine o yazilir. notice_version, accepted_at: konum aydinlatma onayi;
-- sofor paylasimi kapatinca bosalir.

CREATE TABLE driver_links (
    shipment_id bigint NOT NULL,
    token character varying(40) NOT NULL,
    driver_name character varying(255) NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone NOT NULL,
    opened_at timestamp(0) without time zone,
    notice_version integer,
    accepted_at timestamp(0) without time zone,
    CONSTRAINT driver_links_pkey PRIMARY KEY (shipment_id),
    CONSTRAINT driver_links_token_unique UNIQUE (token),
    CONSTRAINT driver_links_accepted_check CHECK (num_nonnulls(notice_version, accepted_at) <> 1),
    CONSTRAINT driver_links_shipment_id_fkey FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE CASCADE,
    CONSTRAINT driver_links_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(id) ON DELETE CASCADE
);

ALTER TABLE driver_links ENABLE ROW LEVEL SECURITY;

CREATE POLICY driver_links_factory ON driver_links
    USING (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id))
    WITH CHECK (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id));
