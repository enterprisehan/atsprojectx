-- Add decline_reason column to offers table to store candidate feedback on offer rejection.
ALTER TABLE offers ADD COLUMN decline_reason VARCHAR(1000);
