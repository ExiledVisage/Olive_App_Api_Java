-- vehicle_boardings: soforun araca binisi (docs/FACTORY_NETWORK.md 3). QR okutunca acilir; bir arac ayni anda tek
-- soforde, bir sofor ayni anda tek aracta (acik binis left_at bos). end_reason: left (sofor birakti), taken_over
-- (baska sofor aldi), switched (sofor baska araca bindi), released (yonetici birakti), deactivated (arac pasif).

CREATE TABLE vehicle_boardings (
    id bigint NOT NULL,
    vehicle_id bigint NOT NULL,
    user_id bigint NOT NULL,
    boarded_at timestamp(0) without time zone NOT NULL,
    left_at timestamp(0) without time zone,
    end_reason character varying(20),
    ended_by bigint,
    CONSTRAINT vehicle_boardings_end_check CHECK ((left_at IS NULL) = (end_reason IS NULL)),
    CONSTRAINT vehicle_boardings_reason_check CHECK (end_reason IN ('left', 'taken_over', 'switched', 'released',
        'deactivated'))
);

CREATE SEQUENCE vehicle_boardings_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE vehicle_boardings_id_seq OWNED BY vehicle_boardings.id;

ALTER TABLE ONLY vehicle_boardings ALTER COLUMN id SET DEFAULT nextval('vehicle_boardings_id_seq'::regclass);

ALTER TABLE ONLY vehicle_boardings
    ADD CONSTRAINT vehicle_boardings_pkey PRIMARY KEY (id);

ALTER TABLE ONLY vehicle_boardings
    ADD CONSTRAINT vehicle_boardings_vehicle_fkey FOREIGN KEY (vehicle_id) REFERENCES vehicles(id) ON DELETE CASCADE;

ALTER TABLE ONLY vehicle_boardings
    ADD CONSTRAINT vehicle_boardings_user_fkey FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;

CREATE UNIQUE INDEX vehicle_boardings_open_vehicle ON vehicle_boardings USING btree (vehicle_id) WHERE left_at IS NULL;

CREATE UNIQUE INDEX vehicle_boardings_open_user ON vehicle_boardings USING btree (user_id) WHERE left_at IS NULL;

CREATE INDEX vehicle_boardings_vehicle_index ON vehicle_boardings USING btree (vehicle_id, boarded_at);
