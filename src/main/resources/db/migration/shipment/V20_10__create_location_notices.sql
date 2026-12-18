-- location_notices: konum aydinlatma metnini goren ve konum paylasimini acan soforler (docs/FACTORY_NETWORK.md 6).
-- Satir yoksa konum yazilmaz; sofor kapatinca satir silinir. version: metin degisince yeniden sorulur.

CREATE TABLE location_notices (
    user_id bigint NOT NULL,
    version integer NOT NULL,
    accepted_at timestamp(0) without time zone NOT NULL,
    CONSTRAINT location_notices_pkey PRIMARY KEY (user_id),
    CONSTRAINT location_notices_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);
