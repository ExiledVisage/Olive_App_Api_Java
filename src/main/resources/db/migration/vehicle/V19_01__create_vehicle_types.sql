-- vehicle_types: arac turleri (docs/FACTORY_NETWORK.md 3). Baslangic turleri burada; sirket yenisini ekler.

CREATE TABLE vehicle_types (
    id bigint NOT NULL,
    name character varying(100) NOT NULL,
    position integer DEFAULT 0 NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);

CREATE SEQUENCE vehicle_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE vehicle_types_id_seq OWNED BY vehicle_types.id;

ALTER TABLE ONLY vehicle_types ALTER COLUMN id SET DEFAULT nextval('vehicle_types_id_seq'::regclass);

ALTER TABLE ONLY vehicle_types
    ADD CONSTRAINT vehicle_types_pkey PRIMARY KEY (id);

ALTER TABLE ONLY vehicle_types
    ADD CONSTRAINT vehicle_types_name_unique UNIQUE (name);

insert into vehicle_types (name, position, created_at, updated_at) values
	('Tanker', 1, now(), now()),
	('Kamyon', 2, now(), now()),
	('Kamyonet', 3, now(), now()),
	('Traktör + römork', 4, now(), now()),
	('Binek', 5, now(), now());
