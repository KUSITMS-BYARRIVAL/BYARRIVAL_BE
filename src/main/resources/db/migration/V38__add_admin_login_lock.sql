-- ---------- 어드민 로그인 실패 잠금 (ADM-01) ----------
-- 비밀번호를 연속으로 틀린 횟수와 잠금이 풀리는 시각. 로그인에 성공하면 둘 다 초기화한다.
-- 잠금 시간이 지난 뒤의 첫 시도에서 실패 횟수를 0부터 다시 센다.
ALTER TABLE admin_account
    ADD COLUMN failed_login_count INTEGER   NOT NULL DEFAULT 0,
    ADD COLUMN locked_until       TIMESTAMP;

ALTER TABLE admin_account
    ADD CONSTRAINT ck_admin_account_failed_login_count CHECK (failed_login_count >= 0);
