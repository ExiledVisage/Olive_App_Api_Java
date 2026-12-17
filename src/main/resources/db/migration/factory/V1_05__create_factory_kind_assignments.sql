-- factory_kind_assignments: fabrikanin turleri (docs/FACTORY_NETWORK.md 1). Turler platformda
-- (platform.factory_kinds); anahtar uygulamada denetlenir. Turu olmayan fabrika butun menuleri gorur.

CREATE TABLE factory_kind_assignments (
    factory_id bigint NOT NULL,
    kind_key character varying(50) NOT NULL
);

ALTER TABLE ONLY factory_kind_assignments
    ADD CONSTRAINT factory_kind_assignments_pkey PRIMARY KEY (factory_id, kind_key);

ALTER TABLE ONLY factory_kind_assignments
    ADD CONSTRAINT factory_kind_assignments_factory_fkey FOREIGN KEY (factory_id)
        REFERENCES factories(id) ON DELETE CASCADE;
