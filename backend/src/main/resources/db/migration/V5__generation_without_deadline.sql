-- Existing API clients require a timestamp even for jobs without a deadline.
ALTER TABLE generations ALTER COLUMN deadline_at SET DEFAULT TIMESTAMPTZ '9999-12-31 23:59:59+00';
DROP INDEX generations_deadlines;

UPDATE generations SET deadline_at = DEFAULT WHERE finished_at IS NULL;
