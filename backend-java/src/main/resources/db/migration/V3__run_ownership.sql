-- Record who started each run.
--
-- Needed once more than one person can sign in: without it there is no way to
-- show a user their own runs, or to audit who spent quota and who authorised a
-- push. Nullable because runs created before sign-in existed have no owner, and
-- because local single-user development never signs in at all.

ALTER TABLE agent_runs ADD COLUMN IF NOT EXISTS user_id VARCHAR(64);

CREATE INDEX IF NOT EXISTS idx_agent_runs_user_id ON agent_runs (user_id);
