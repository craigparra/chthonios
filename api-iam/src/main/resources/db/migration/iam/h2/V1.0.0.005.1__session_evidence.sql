alter table browser_sessions add column evidence_id varchar(255);
alter table browser_sessions add column evidence_exp bigint;
alter table browser_sessions add constraint browser_session_evidence_pair check (
    (evidence_id is null and evidence_exp is null) or (evidence_id is not null and evidence_exp is not null)
);
