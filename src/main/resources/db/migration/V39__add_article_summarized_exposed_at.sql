-- ---------- 기사 처리 단계별 시각 (ARTICLE-07 처리 이력) ----------
--  - summarized_at: 검증을 통과한 AI 요약을 저장한 시각. 재생성하면 새 시각으로 바뀐다
--  - exposed_at   : 추천 후보(노출 대상)가 된 시각. 처음 추천 후보가 될 때 한 번만 기록한다
-- 이 컬럼을 추가하기 전에 처리된 기사는 시각을 알 수 없어 비워 둔다.
ALTER TABLE article
    ADD COLUMN summarized_at TIMESTAMP,
    ADD COLUMN exposed_at    TIMESTAMP;
