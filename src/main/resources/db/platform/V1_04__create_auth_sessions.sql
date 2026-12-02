-- auth_sessions: oturumlar (cihaz basina giris)

CREATE TABLE auth_sessions (
    id uuid NOT NULL,
    user_id bigint NOT NULL,
    created_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone
);

ALTER TABLE ONLY auth_sessions
    ADD CONSTRAINT auth_sessions_pkey PRIMARY KEY (id);

CREATE INDEX auth_sessions_user_id_index ON auth_sessions USING btree (user_id);

ALTER TABLE ONLY auth_sessions
    ADD CONSTRAINT auth_sessions_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;

-- Sirket rolu yalniz kendi sirketinin kullanicilarinin oturumlarini gorur (users da suzulu).
ALTER TABLE auth_sessions ENABLE ROW LEVEL SECURITY;

CREATE POLICY auth_sessions_company ON auth_sessions
    USING (user_id IN (SELECT id FROM users)) WITH CHECK (user_id IN (SELECT id FROM users));
