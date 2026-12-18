-- shipment_counters: gunun son sevkiyat sirasi (SVK-yyyyMMdd-NNN). Numara sirketin butun fabrikalarinda tekil;
-- sevkiyatlar fabrikaya suzuldugu icin sira ayri, fabrikasiz tabloda tutulur.

CREATE TABLE shipment_counters (
    day date NOT NULL,
    last_number integer NOT NULL,
    CONSTRAINT shipment_counters_pkey PRIMARY KEY (day)
);
