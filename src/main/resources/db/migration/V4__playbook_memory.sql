CREATE TABLE playbook_card (
    id UUID PRIMARY KEY,
    family_id UUID NOT NULL,
    project_id UUID NOT NULL REFERENCES projects(id),
    module_id VARCHAR(50) NOT NULL,
    revision_no INT NOT NULL CHECK (revision_no > 0),
    title VARCHAR(180) NOT NULL,
    applicability VARCHAR(40) NOT NULL,
    guidance VARCHAR(2000) NOT NULL,
    expected_observation VARCHAR(1000) NOT NULL,
    execution_mode VARCHAR(20) NOT NULL CHECK (execution_mode = 'MANUAL_ONLY'),
    state VARCHAR(20) NOT NULL,
    origin VARCHAR(20) NOT NULL,
    source_key CHAR(64),
    source_section_id UUID REFERENCES note_section(id),
    source_result_id UUID,
    supersedes_id UUID REFERENCES playbook_card(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    reviewed_at TIMESTAMP WITH TIME ZONE,
    UNIQUE (family_id, revision_no),
    UNIQUE (project_id, source_section_id, module_id)
);

CREATE INDEX playbook_card_project ON playbook_card(project_id, state, module_id, created_at);
CREATE INDEX playbook_card_source_key ON playbook_card(project_id, module_id, source_key, revision_no);

CREATE TABLE playbook_result (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES projects(id),
    endpoint_id UUID NOT NULL REFERENCES evidence_endpoints(id),
    card_id UUID NOT NULL REFERENCES playbook_card(id),
    outcome VARCHAR(30) NOT NULL,
    tester_note VARCHAR(1000) NOT NULL,
    recorded_at TIMESTAMP WITH TIME ZONE NOT NULL
);

ALTER TABLE playbook_card
    ADD CONSTRAINT playbook_card_source_result
    FOREIGN KEY (source_result_id) REFERENCES playbook_result(id);

CREATE INDEX playbook_result_project ON playbook_result(project_id, recorded_at);

CREATE TABLE playbook_result_evidence (
    result_id UUID NOT NULL REFERENCES playbook_result(id) ON DELETE CASCADE,
    evidence_id UUID NOT NULL REFERENCES evidence_observations(id),
    PRIMARY KEY (result_id, evidence_id)
);

CREATE TABLE playbook_event (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES projects(id),
    card_id UUID REFERENCES playbook_card(id),
    result_id UUID REFERENCES playbook_result(id),
    event_type VARCHAR(30) NOT NULL,
    detail VARCHAR(400) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX playbook_event_project ON playbook_event(project_id, created_at);
