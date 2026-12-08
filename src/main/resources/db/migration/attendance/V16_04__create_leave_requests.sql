-- leave_requests: izin talepleri (docs/ATTENDANCE.md). Isci ister, leave.manage yetkilisi onaylar ya da reddeder;
-- isci bekleyen ya da henuz baslamamis onayli talebini geri ceker. days: araliktaki is gunleri (kisinin plani,
-- plani yoksa Pazartesi-Cuma), talep aninda hesaplanir. Onayli izin gunu mesai raporunda devamsiz sayilmaz.
-- Sirket geneli: kisi hangi fabrikada calisirsa calissin izin kisinindir.

CREATE TABLE leave_requests (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    kind character varying(10) NOT NULL,
    start_date date NOT NULL,
    end_date date NOT NULL,
    days integer NOT NULL,
    note text,
    status character varying(10) DEFAULT 'pending' NOT NULL,
    decided_by_user_id bigint,
    decided_at timestamp(0) without time zone,
    decision_note text,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT leave_requests_kind_check CHECK (kind IN ('annual', 'sick', 'excuse', 'unpaid')),
    CONSTRAINT leave_requests_status_check CHECK (status IN ('pending', 'approved', 'rejected', 'cancelled')),
    CONSTRAINT leave_requests_dates_check CHECK (end_date >= start_date),
    CONSTRAINT leave_requests_days_check CHECK (days > 0)
);

CREATE SEQUENCE leave_requests_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE leave_requests_id_seq OWNED BY leave_requests.id;

ALTER TABLE ONLY leave_requests ALTER COLUMN id SET DEFAULT nextval('leave_requests_id_seq'::regclass);

ALTER TABLE ONLY leave_requests
    ADD CONSTRAINT leave_requests_pkey PRIMARY KEY (id);

ALTER TABLE ONLY leave_requests
    ADD CONSTRAINT leave_requests_user_fk FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;

ALTER TABLE ONLY leave_requests
    ADD CONSTRAINT leave_requests_decided_by_fk FOREIGN KEY (decided_by_user_id)
        REFERENCES users(id) ON DELETE SET NULL;

CREATE INDEX leave_requests_user_dates_index ON leave_requests USING btree (user_id, start_date);
