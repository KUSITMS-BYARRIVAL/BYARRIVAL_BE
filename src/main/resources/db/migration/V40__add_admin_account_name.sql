-- ---------- 어드민 이름 (ADM-01) ----------
-- 어드민 화면에 로그인한 운영자를 보여 줄 이름.
--  - 이미 있는 계정은 등록 순서(id)대로 admin1, admin2, admin3 ...으로 채운다.
--  - 계정은 SQL로 등록한다. 이름을 넣지 않으면 다음 번호(admin4, admin5 ...)가 자동으로 붙는다.
--    시퀀스라서 등록이 실패하면(예: 이메일 중복) 그 번호는 건너뛸 수 있다.
ALTER TABLE admin_account
    ADD COLUMN name VARCHAR(30);

UPDATE admin_account a
SET name = 'admin' || numbered.seq
FROM (SELECT id, row_number() OVER (ORDER BY id) AS seq FROM admin_account) numbered
WHERE a.id = numbered.id;

CREATE SEQUENCE admin_account_name_seq OWNED BY admin_account.name;
SELECT setval('admin_account_name_seq', (SELECT count(*) FROM admin_account) + 1, false);

ALTER TABLE admin_account
    ALTER COLUMN name SET DEFAULT 'admin' || nextval('admin_account_name_seq'),
    ALTER COLUMN name SET NOT NULL,
    ADD CONSTRAINT ck_admin_account_name_not_blank CHECK (btrim(name) <> '');
