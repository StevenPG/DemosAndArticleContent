-- Skipped when the server has no pgmq (for example the stock postgres:19 image).
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_available_extensions WHERE name = 'pgmq') THEN
        CREATE EXTENSION IF NOT EXISTS pgmq;
        PERFORM pgmq.create('jobs');
    END IF;
END $$;
