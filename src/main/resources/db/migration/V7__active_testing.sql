CREATE TABLE testing_plan (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES projects(id),
    created_at VARCHAR(50) NOT NULL,
    plan_json CLOB NOT NULL,
    memory_fingerprint CHAR(64) NOT NULL
);
CREATE INDEX testing_plan_project ON testing_plan(project_id, created_at);
CREATE TABLE testing_run (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES projects(id),
    plan_id UUID NOT NULL REFERENCES testing_plan(id),
    started_at VARCHAR(50) NOT NULL,
    status VARCHAR(30) NOT NULL,
    memory_pending BOOLEAN DEFAULT FALSE NOT NULL,
    memory_attempts INT DEFAULT 0 NOT NULL,
    run_json CLOB NOT NULL
);
CREATE INDEX testing_run_project ON testing_run(project_id, started_at);
