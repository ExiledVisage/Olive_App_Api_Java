-- users: giris kullanicilari (docs/MULTI_TENANCY.md). Kullanici tek sirkete aittir (company_id); e-posta butun
-- sistemde tekil (giris sirket bilinmeden yapilir). Sirketin rolu yazdigi satira kendi sirketini koyar (varsayilan).
-- Super admin hicbir sirkete ait degildir. Roller, izinler ve fabrikalar sirketin semasinda (user_roles vb.).

CREATE TABLE users (
    id bigint NOT NULL,
    company_id bigint DEFAULT current_company_id(),
    is_super_admin boolean DEFAULT false NOT NULL,
    name character varying(255) NOT NULL,
    email character varying(255) NOT NULL,
    email_verified_at timestamp(0) without time zone,
    password character varying(255) NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);

CREATE SEQUENCE users_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE users_id_seq OWNED BY users.id;

ALTER TABLE ONLY users ALTER COLUMN id SET DEFAULT nextval('users_id_seq'::regclass);

ALTER TABLE ONLY users
    ADD CONSTRAINT users_email_unique UNIQUE (email);

ALTER TABLE ONLY users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);

ALTER TABLE ONLY users
    ADD CONSTRAINT users_company_fk FOREIGN KEY (company_id) REFERENCES companies(id);

CREATE INDEX users_company_index ON users USING btree (company_id);

-- Sirket rolu yalniz kendi sirketinin kullanicilarini gorur ve yazar.
ALTER TABLE users ENABLE ROW LEVEL SECURITY;

CREATE POLICY users_company ON users
    USING (company_id = current_company_id()) WITH CHECK (company_id = current_company_id());
