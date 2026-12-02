-- work_plans: kisinin bu fabrikadaki calisma duzeni (docs/ATTENDANCE.md). Satiri olmayan kisi sabit saatlidir
-- (work_schedules: kendi satirlari ya da fabrika geneli). Esnek: giris saati yok, haftalik hedef sure; gec kalma ve
-- gunluk eksik yok, hedefi asan fazla mesai. Ziyaret (danisman): ayda beklenen ziyaret sayisi; gec, eksik, devamsiz
-- ve fazla mesai hesaplanmaz. Iki fabrikada calisan kisinin her fabrikada ayri duzeni olabilir.

CREATE TABLE work_plans (
    id bigint NOT NULL,
    factory_id bigint DEFAULT current_factory_id() NOT NULL,
    user_id bigint NOT NULL,
    kind character varying(10) NOT NULL,
    weekly_target_minutes integer,
    monthly_visits integer,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT work_plans_kind_check CHECK (kind IN ('flexible', 'visit')),
    CONSTRAINT work_plans_flexible_check CHECK (kind <> 'flexible' OR weekly_target_minutes > 0),
    CONSTRAINT work_plans_visit_check CHECK (kind <> 'visit' OR monthly_visits > 0)
);

CREATE SEQUENCE work_plans_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE work_plans_id_seq OWNED BY work_plans.id;

ALTER TABLE ONLY work_plans ALTER COLUMN id SET DEFAULT nextval('work_plans_id_seq'::regclass);

ALTER TABLE ONLY work_plans
    ADD CONSTRAINT work_plans_pkey PRIMARY KEY (id);

ALTER TABLE ONLY work_plans
    ADD CONSTRAINT work_plans_factory_user_unique UNIQUE (factory_id, user_id);

ALTER TABLE ONLY work_plans
    ADD CONSTRAINT work_plans_user_fk FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;

ALTER TABLE ONLY work_plans
    ADD CONSTRAINT work_plans_factory_fk FOREIGN KEY (factory_id) REFERENCES factories(id);

ALTER TABLE work_plans ENABLE ROW LEVEL SECURITY;

CREATE POLICY work_plans_factory ON work_plans
    USING (factory_visible(factory_id)) WITH CHECK (factory_visible(factory_id));
