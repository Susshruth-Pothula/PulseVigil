-- Results saved before regions existed all came from the single local backend.
ALTER TABLE check_results ADD COLUMN region VARCHAR(32) NOT NULL DEFAULT 'local';
ALTER TABLE check_results ALTER COLUMN region DROP DEFAULT;
