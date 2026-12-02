-- platform semasi (docs/MULTI_TENANCY.md): sirketler, giris kullanicilari ve oturumlar. Her sirketin verisi kendi
-- semasinda (company_<kisa ad>); istek sirketin veritabani rolune (company_<kisa ad>_app) gecerek calisir ve
-- app.company_id'yi yazar (TenantScopedDataSource). Sirket rolleri platform tablolarinda yalniz kendi sirketinin
-- satirlarini gorur (RLS); tablolarin sahibi (migration, giris, demo veri) hepsini gorur.

-- Istegin sirketi; sirket kapsami disinda bos.
CREATE FUNCTION current_company_id() RETURNS bigint
    LANGUAGE sql STABLE
    AS $$ SELECT nullif(current_setting('app.company_id', true), '')::bigint $$;
