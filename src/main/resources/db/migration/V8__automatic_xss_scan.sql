CREATE TABLE testing_scan (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES projects(id),
    started_at VARCHAR(50) NOT NULL,
    status VARCHAR(30) NOT NULL,
    scan_json CLOB NOT NULL
);

CREATE INDEX testing_scan_project ON testing_scan(project_id, started_at);
