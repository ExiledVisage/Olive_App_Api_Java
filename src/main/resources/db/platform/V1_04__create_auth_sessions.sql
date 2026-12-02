-- auth_sessions: oturumlar (cihaz basina giris). acting_company_id: super admin bu oturumda sirkete admin olarak
-- girdi (docs/MULTI_TENANCY.md); istekler o sirketin semasinda ve rolunde calisir, cikinca bosalir.

CREATE TABLE auth_sessions (
    id uuid NOT NULL,
    user_id bigint NOT NULL,
    created_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    acting_company_id bigint
);

ALTER TABLE ONLY auth_sessions
    ADD CONSTRAINT auth_sessions_pkey PRIMARY KEY (id);

CREATE INDEX auth_sessions_user_id_index ON auth_sessions USING btree (user_id);

ALTER TABLE ONLY auth_sessions
    ADD CONSTRAINT auth_sessions_acting_company_fk FOREIGN KEY (acting_company_id) REFERENCES companies(id);

ALTER TABLE ONLY auth_sessions
    ADD CONSTRAINT auth_sessions_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;

-- Sirket rolu yalniz kendi sirketinin kullanicilarinin oturumlarini gorur (users da suzulu).
ALTER TABLE auth_sessions ENABLE ROW LEVEL SECURITY;

CREATE POLICY auth_sessions_company ON auth_sessions
    USING (user_id IN (SELECT id FROM users)) WITH CHECK (user_id IN (SELECT id FROM users));
