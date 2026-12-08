-- leave_allowances: kisinin yillik izin hakki (gun), yil yil. Satiri olmayan yilda hak
-- olive.attendance.annual-leave-days (varsayilan 14).

CREATE TABLE leave_allowances (
    user_id bigint NOT NULL,
    year integer NOT NULL,
    days integer NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT leave_allowances_days_check CHECK (days >= 0)
);

ALTER TABLE ONLY leave_allowances
    ADD CONSTRAINT leave_allowances_pkey PRIMARY KEY (user_id, year);

ALTER TABLE ONLY leave_allowances
    ADD CONSTRAINT leave_allowances_user_fk FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
