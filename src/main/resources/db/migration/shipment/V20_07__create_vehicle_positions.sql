-- vehicle_positions: yoldaki sevkiyatin konumlari, soforun telefonundan (docs/FACTORY_NETWORK.md 6). Arac ve sofor
-- sevkiyatta yazili. recorded_at telefonun GPS saati (UTC); ayni nokta yeniden gonderilirse bir kez yazilir. Hiz
-- m/s, dogruluk metre. Saklama suresi (tracking_settings) dolunca silinir, rota shipment_routes'a ozetlenir.

CREATE TABLE vehicle_positions (
    shipment_id bigint NOT NULL,
    recorded_at timestamp(0) without time zone NOT NULL,
    lat double precision NOT NULL,
    lon double precision NOT NULL,
    speed_mps real,
    accuracy_m real,
    CONSTRAINT vehicle_positions_pkey PRIMARY KEY (shipment_id, recorded_at),
    CONSTRAINT vehicle_positions_place_check CHECK (lat BETWEEN -90 AND 90 AND lon BETWEEN -180 AND 180),
    CONSTRAINT vehicle_positions_shipment_id_fkey FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE CASCADE
);

ALTER TABLE vehicle_positions ENABLE ROW LEVEL SECURITY;

CREATE POLICY vehicle_positions_factory ON vehicle_positions
    USING (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id))
    WITH CHECK (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id));
