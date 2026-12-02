-- audit_log: super adminin denetim kaydi (docs/MULTI_TENANCY.md). Sirket acma, durum degisikligi, admin ekleme,
-- sirkete girip cikma ve sirketin icindeyken yaptigi her degisiklik (yontem, yol, sonuc). Yalniz platform'un sahibi
-- yazar ve okur; sirket rollerine acik degil.

CREATE TABLE audit_log (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    company_id bigint,
    action character varying(60) NOT NULL,
    detail character varying(1000),
    created_at timestamp(0) without time zone NOT NULL
);

CREATE SEQUENCE audit_log_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE audit_log_id_seq OWNED BY audit_log.id;

ALTER TABLE ONLY audit_log ALTER COLUMN id SET DEFAULT nextval('audit_log_id_seq'::regclass);

ALTER TABLE ONLY audit_log
    ADD CONSTRAINT audit_log_pkey PRIMARY KEY (id);

ALTER TABLE ONLY audit_log
    ADD CONSTRAINT audit_log_user_fk FOREIGN KEY (user_id) REFERENCES users(id);

ALTER TABLE ONLY audit_log
    ADD CONSTRAINT audit_log_company_fk FOREIGN KEY (company_id) REFERENCES companies(id);

CREATE INDEX audit_log_company_index ON audit_log USING btree (company_id, created_at);
