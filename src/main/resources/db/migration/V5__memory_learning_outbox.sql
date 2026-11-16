CREATE TABLE memory_learning_outbox (
    result_id UUID PRIMARY KEY REFERENCES playbook_result(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    delivered_at TIMESTAMP WITH TIME ZONE,
    attempts INT NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    last_attempt_at TIMESTAMP WITH TIME ZONE,
    last_error VARCHAR(80)
);

CREATE INDEX memory_learning_pending ON memory_learning_outbox(delivered_at, attempts, created_at);

-- Historical tester observations become candidates, never automatically approved knowledge.
INSERT INTO memory_learning_outbox (result_id, created_at)
SELECT r.id, r.recorded_at
FROM playbook_result r
WHERE r.outcome <> 'IN_REVIEW'
    AND TRIM(r.tester_note) <> ''
    AND NOT EXISTS (SELECT 1 FROM memory_learning_outbox o WHERE o.result_id = r.id);
