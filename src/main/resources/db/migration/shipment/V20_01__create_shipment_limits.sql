-- shipment_limits: fabrikanin fire siniri (docs/FACTORY_NETWORK.md 4). Satiri olmayan fabrikada varsayilan gecerli
-- (yuzde 0,5 ve 0 adet). Sevkiyat acilirken degerler sevkiyata kopyalanir.

CREATE TABLE shipment_limits (
    factory_id bigint DEFAULT current_factory_id() NOT NULL,
    loss_percent numeric(5,2) NOT NULL,
    loss_pieces integer NOT NULL,
    updated_at timestamp(0) without time zone,
    CONSTRAINT shipment_limits_pkey PRIMARY KEY (factory_id),
    CONSTRAINT shipment_limits_factory_fkey FOREIGN KEY (factory_id) REFERENCES factories(id),
    CONSTRAINT shipment_limits_check CHECK (loss_percent BETWEEN 0 AND 100 AND loss_pieces >= 0)
);

ALTER TABLE shipment_limits ENABLE ROW LEVEL SECURITY;

CREATE POLICY shipment_limits_factory ON shipment_limits
    USING (factory_visible(factory_id)) WITH CHECK (factory_visible(factory_id));
