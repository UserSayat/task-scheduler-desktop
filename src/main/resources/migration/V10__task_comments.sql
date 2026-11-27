CREATE TABLE task_comments (
    id UUID NOT NULL,
    viewer_id UUID NOT NULL,
    task_id UUID NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    author_id UUID NOT NULL,
    author_name VARCHAR(255),
    comment_text VARCHAR(4000) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    state VARCHAR(10) NOT NULL CHECK (state IN ('PENDING', 'PUBLISHED', 'REJECTED')),
    PRIMARY KEY (viewer_id, id)
);

CREATE INDEX idx_task_comments_discussion ON task_comments(viewer_id, task_id, created_at);
CREATE INDEX idx_task_comments_queue ON task_comments(viewer_id, state, created_at);
