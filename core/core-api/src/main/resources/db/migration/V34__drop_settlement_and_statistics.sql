-- V34__drop_settlement_and_statistics.sql
-- 정산·통계 기능 삭제(다시 만들 예정, 운영 데이터는 백업하지 않고 그때 다시 적재)
-- settlement의 member 외래 키는 테이블과 함께 삭제
-- 이 버전 이후에는 정산·통계 엔티티가 있는 이전 바이너리가 ddl-auto validate로 시작 실패, roll-forward만 가능
DROP TABLE settlement_history;
DROP TABLE settlement;
DROP TABLE daily_revenue_stats;
