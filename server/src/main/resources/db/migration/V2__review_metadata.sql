-- Phase 5: data the dashboard shows for each review without calling GitHub.
ALTER TABLE pr_review
    ADD COLUMN pr_title          VARCHAR(500),
    ADD COLUMN github_review_url VARCHAR(500);

CREATE INDEX idx_pr_review_created ON pr_review (created_at DESC);
