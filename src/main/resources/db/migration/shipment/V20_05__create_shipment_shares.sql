-- shipment_shares: firmaya giden sevkiyatin gelis yolu paylasimi (docs/FACTORY_NETWORK.md 5). Satir varsa QR acilir,
-- silinince acilmaz. Kolonlar sayfada neyin gorunecegi; fiyat, musteri ve calisan hicbir zaman gorunmez.

CREATE TABLE shipment_shares (
    shipment_id bigint NOT NULL,
    token character varying(40) NOT NULL,
    measurements boolean NOT NULL,
    harvest boolean NOT NULL,
    fields boolean NOT NULL,
    suppliers boolean NOT NULL,
    steps boolean NOT NULL,
    created_by bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT shipment_shares_pkey PRIMARY KEY (shipment_id),
    CONSTRAINT shipment_shares_token_unique UNIQUE (token),
    CONSTRAINT shipment_shares_shipment_id_fkey FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE CASCADE,
    CONSTRAINT shipment_shares_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(id) ON DELETE SET NULL
);

ALTER TABLE shipment_shares ENABLE ROW LEVEL SECURITY;

CREATE POLICY shipment_shares_factory ON shipment_shares
    USING (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id))
    WITH CHECK (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id));
