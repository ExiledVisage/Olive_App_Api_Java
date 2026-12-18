-- pickup_settings: fabrikanin toplama seferi varsayilanlari; seferde degistirilebilir. release_mode: partiler
-- tartildikca mi (each), toplama tamamlaninca mi (all) uretime acilir. weighing_mode: durak basina (per_stop) ya da
-- arac toplami bolunerek (total). Satiri olmayan fabrikada each ve per_stop.

CREATE TABLE pickup_settings (
    factory_id bigint DEFAULT current_factory_id() NOT NULL,
    release_mode character varying(10) NOT NULL,
    weighing_mode character varying(10) NOT NULL,
    updated_at timestamp(0) without time zone,
    CONSTRAINT pickup_settings_pkey PRIMARY KEY (factory_id),
    CONSTRAINT pickup_settings_factory_fkey FOREIGN KEY (factory_id) REFERENCES factories(id),
    CONSTRAINT pickup_settings_check CHECK (release_mode IN ('each', 'all') AND weighing_mode IN ('per_stop', 'total'))
);

ALTER TABLE pickup_settings ENABLE ROW LEVEL SECURITY;

CREATE POLICY pickup_settings_factory ON pickup_settings
    USING (factory_visible(factory_id)) WITH CHECK (factory_visible(factory_id));
