-- Before roles, the only way to get a user was the first-user setup on startup,
-- so any existing user is the admin. New users always get their role set explicitly.
ALTER TABLE users ADD COLUMN role VARCHAR(10) NOT NULL DEFAULT 'ADMIN';
ALTER TABLE users ALTER COLUMN role DROP DEFAULT;
ALTER TABLE users ADD CONSTRAINT chk_users_role CHECK (role IN ('ADMIN', 'VIEWER'));
