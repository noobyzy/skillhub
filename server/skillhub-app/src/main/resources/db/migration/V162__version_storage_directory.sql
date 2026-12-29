-- Existing rows continue to use their original ID-only paths until copied and verified.
ALTER TABLE skill_version ADD COLUMN storage_directory VARCHAR(384);
ALTER TABLE skill_file ALTER COLUMN storage_key TYPE VARCHAR(1024);
