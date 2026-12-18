-- shipment_routes: ham konumlari silinen seferin kalici ozeti (docs/FACTORY_NETWORK.md 6). points sadelestirilmis
-- rota: [{"lat", "lon", "at"}]. Ham konum dururken rota ondan hesaplanir, burada satir olmaz.

CREATE TABLE shipment_routes (
    shipment_id bigint NOT NULL,
    started_at timestamp(0) without time zone NOT NULL,
    ended_at timestamp(0) without time zone NOT NULL,
    distance_km numeric(9,2) NOT NULL,
    point_count integer NOT NULL,
    points jsonb NOT NULL,
    CONSTRAINT shipment_routes_pkey PRIMARY KEY (shipment_id),
    CONSTRAINT shipment_routes_shipment_id_fkey FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE CASCADE
);

ALTER TABLE shipment_routes ENABLE ROW LEVEL SECURITY;

CREATE POLICY shipment_routes_factory ON shipment_routes
    USING (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id))
    WITH CHECK (EXISTS (SELECT 1 FROM shipments s WHERE s.id = shipment_id));
