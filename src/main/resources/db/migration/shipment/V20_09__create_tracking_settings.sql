-- tracking_settings: sirketin konum ayari, tek satir; satir yoksa 365 gun (docs/FACTORY_NETWORK.md 6).

CREATE TABLE tracking_settings (
    id boolean DEFAULT true NOT NULL,
    retention_days integer NOT NULL,
    updated_at timestamp(0) without time zone,
    CONSTRAINT tracking_settings_pkey PRIMARY KEY (id),
    CONSTRAINT tracking_settings_single_check CHECK (id),
    CONSTRAINT tracking_settings_days_check CHECK (retention_days BETWEEN 30 AND 3650)
);
