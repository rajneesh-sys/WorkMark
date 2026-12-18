ALTER TABLE attendance DROP CONSTRAINT attendance_status_check;
ALTER TABLE attendance ADD CONSTRAINT attendance_status_check
    CHECK (status IN ('IN_PROGRESS', 'PRESENT', 'ABSENT', 'HALF_DAY', 'LATE', 'ON_LEAVE'));

ALTER TABLE attendance_corrections DROP CONSTRAINT attendance_corrections_original_status_check;
ALTER TABLE attendance_corrections ADD CONSTRAINT attendance_corrections_original_status_check
    CHECK (original_status IN ('IN_PROGRESS', 'PRESENT', 'ABSENT', 'HALF_DAY', 'LATE', 'ON_LEAVE'));
ALTER TABLE attendance_corrections DROP CONSTRAINT attendance_corrections_corrected_status_check;
ALTER TABLE attendance_corrections ADD CONSTRAINT attendance_corrections_corrected_status_check
    CHECK (corrected_status IN ('IN_PROGRESS', 'PRESENT', 'ABSENT', 'HALF_DAY', 'LATE', 'ON_LEAVE'));
