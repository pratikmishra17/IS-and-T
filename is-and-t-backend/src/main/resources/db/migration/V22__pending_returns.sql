-- Things still to come back after a task was done: the student finished the deployment but the old
-- laptop, the old PC (or anything else) hasn't been returned yet. One row per thing; returned_at is
-- set when an admin marks it back. Tasks keep them when they're finished, so they're only removed
-- with the task itself.
CREATE TABLE task_pending_returns (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    task_id     BIGINT       NOT NULL REFERENCES tasks (id) ON DELETE CASCADE,
    item        VARCHAR(100) NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL,
    returned_at TIMESTAMPTZ,
    returned_by VARCHAR(200)
);

CREATE INDEX idx_task_pending_returns_open ON task_pending_returns (returned_at, task_id);
