-- Fabrika ayrimi (docs/MULTI_TENANCY.md): fabrikanin tablolari satir guvenligiyle (RLS) yalniz secili fabrikanin
-- satirlarini gosterir. Uygulama, fabrikasi secilmis istekte baglantiyi olive_app rolune gecirir ve
-- app.factory_id'yi yazar (FactoryScopedDataSource); olive_app tablolarin sahibi olmadigindan RLS ona uygulanir.
-- Sistem isleri (migration, demo veri, zamanlanmis senkron) baglantinin kendi kullanicisiyla calisir, hepsini gorur.
-- Fabrikanin tablolarina yeni satir yazilirken factory_id varsayilan olarak secili fabrikadir.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'olive_app') THEN
        CREATE ROLE olive_app NOLOGIN;
    END IF;
END
$$;

GRANT olive_app TO CURRENT_USER;

GRANT USAGE ON SCHEMA public TO olive_app;

-- Bundan once acilan tablolar (V1_01) ve sonrakiler
GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA public TO olive_app;

GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO olive_app;

ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON TABLES TO olive_app;

ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO olive_app;

-- Secili fabrika; secilmemisse bos (fabrikanin tablolari hic satir gostermez, yazma NOT NULL'a takilir).
CREATE FUNCTION current_factory_id() RETURNS bigint
    LANGUAGE sql STABLE
    AS $$ SELECT nullif(current_setting('app.factory_id', true), '')::bigint $$;
