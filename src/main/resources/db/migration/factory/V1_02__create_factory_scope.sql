-- Sirketin semasi (docs/MULTI_TENANCY.md): bu migration'lar her sirketin kendi semasinda (company_<kisa ad>) calisir.
-- Istekler sirketin veritabani rolune (${company_role}) gecerek calisir; rol yalniz bu semaya ve platform'daki kendi
-- satirlarina erisir. Tablolarin sahibi (migration, demo veri) her seyi gorur.
--
-- Fabrika ayrimi: fabrikanin tablolari satir guvenligiyle (RLS) yalniz secili fabrikanin satirlarini gosterir
-- (app.factory_id). Sirket duzeyindeki isler (entegrasyon: butun fabrikalarin stogu) app.all_factories = 'on' ile
-- sirketin butun fabrikalarini gorur. Fabrikanin tablolarina yeni satir varsayilan olarak secili fabrikaya yazilir.

GRANT USAGE ON SCHEMA ${company_schema} TO ${company_role};

-- Bundan once acilan tablolar (V1_01) ve sonrakiler
GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA ${company_schema} TO ${company_role};

GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA ${company_schema} TO ${company_role};

ALTER DEFAULT PRIVILEGES IN SCHEMA ${company_schema}
    GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON TABLES TO ${company_role};

ALTER DEFAULT PRIVILEGES IN SCHEMA ${company_schema} GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO ${company_role};

-- Secili fabrika; secilmemisse bos (fabrikanin tablolari hic satir gostermez, yazma NOT NULL'a takilir).
CREATE FUNCTION current_factory_id() RETURNS bigint
    LANGUAGE sql STABLE
    AS $$ SELECT nullif(current_setting('app.factory_id', true), '')::bigint $$;

-- Satir secili fabrikanin mi (ya da sirket duzeyinde butun fabrikalar mi isteniyor).
CREATE FUNCTION factory_visible(row_factory_id bigint) RETURNS boolean
    LANGUAGE sql STABLE
    AS $$ SELECT current_setting('app.all_factories', true) = 'on' OR row_factory_id = current_factory_id() $$;
