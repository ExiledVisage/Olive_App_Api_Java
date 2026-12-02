-- user_factories: kullanicinin girebildigi fabrikalar (docs/MULTI_TENANCY.md). factory.all izni (ya da admin rolu)
-- olan kullanici burada olmasa da sirketin butun fabrikalarina girer.

CREATE TABLE user_factories (
    user_id bigint NOT NULL,
    factory_id bigint NOT NULL
);

ALTER TABLE ONLY user_factories
    ADD CONSTRAINT user_factories_pkey PRIMARY KEY (user_id, factory_id);

CREATE INDEX user_factories_factory_index ON user_factories USING btree (factory_id);

ALTER TABLE ONLY user_factories
    ADD CONSTRAINT user_factories_user_fk FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;

ALTER TABLE ONLY user_factories
    ADD CONSTRAINT user_factories_factory_fk FOREIGN KEY (factory_id) REFERENCES factories(id) ON DELETE CASCADE;
