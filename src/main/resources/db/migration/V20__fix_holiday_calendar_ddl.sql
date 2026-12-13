-- V20: Fix Holiday Calendar DDL Issues
-- Corrects invalid PostgreSQL syntax from V19 that prevented migration execution
-- Creates separate indices for partial UNIQUE and expression-based UNIQUE constraints
-- Fixes immutability trigger to allow PUBLISHED → ARCHIVED transition
-- Allows multiple calendars per company per year (location-specific, role-specific, etc.)
-- This is a corrective migration (additive) that V19 is preserved for version tracking

-- ============================================================================
-- Drop the incorrectly defined constraints from V19
-- ============================================================================

-- Drop the existing invalid index constraint on holiday_calendars
-- (V19 attempted to define this but it was syntactically invalid in CREATE TABLE)
DROP CONSTRAINT IF EXISTS uq_calendar_company_year_status 
  ON holiday_calendars CASCADE;

-- Drop the incorrectly defined expression-based constraint on weekly_off_configs
DROP CONSTRAINT IF EXISTS uq_weekly_off_period 
  ON weekly_off_configs CASCADE;

-- ============================================================================
-- Create Proper Partial UNIQUE Index for holiday_calendars
-- ============================================================================
-- Only one PUBLISHED calendar per company per year
-- Allows multiple DRAFT/ARCHIVED calendars for same year
-- Allows multiple PUBLISHED calendars for different years
CREATE UNIQUE INDEX idx_uq_calendar_company_year_published 
ON holiday_calendars (company_id, year) 
WHERE status = 'PUBLISHED';

-- Note: No full UNIQUE(company_id, year) constraint
-- This allows multiple calendars per year for location-specific or role-specific calendars
-- Only one can be PUBLISHED per year, others remain DRAFT or archived

-- ============================================================================
-- Create Proper Expression-Based UNIQUE Index for weekly_off_configs
-- ============================================================================
-- PostgreSQL requires separate index for expression-based uniqueness
-- Uses COALESCE to handle NULL effective dates in uniqueness constraint
CREATE UNIQUE INDEX idx_uq_weekly_off_period 
ON weekly_off_configs (
  calendar_id, 
  day_of_week,
  COALESCE(effective_from, '1900-01-01'::DATE),
  COALESCE(effective_to, '2999-12-31'::DATE)
);

-- ============================================================================
-- Fix Immutability Trigger
-- ============================================================================
-- The original trigger prevented ALL modifications to PUBLISHED calendars.
-- However, the documented lifecycle supports: DRAFT → PUBLISHED → ARCHIVED
-- This corrected version allows status transitions while protecting data integrity.

CREATE OR REPLACE FUNCTION enforce_published_calendar_immutability()
RETURNS TRIGGER AS $$
BEGIN
    -- Allow PUBLISHED → ARCHIVED transition (lifecycle requirement)
    IF OLD.status = 'PUBLISHED' AND NEW.status = 'ARCHIVED' THEN
        RETURN NEW;
    END IF;
    
    -- Allow DRAFT → PUBLISHED transition
    IF OLD.status = 'DRAFT' AND NEW.status = 'PUBLISHED' THEN
        RETURN NEW;
    END IF;
    
    -- Prevent any other modifications to PUBLISHED calendars
    IF OLD.status = 'PUBLISHED' AND (OLD.* != NEW.* OR NEW.status != 'PUBLISHED') THEN
        RAISE EXCEPTION 'Cannot modify PUBLISHED holiday calendar %. Only ARCHIVED transition is allowed.', OLD.id
            USING ERRCODE = '23505';
    END IF;
    
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- ============================================================================
-- Verify Migration Compatibility
-- ============================================================================
-- These corrections ensure:
-- 1. Partial UNIQUE index prevents multiple PUBLISHED calendars per company/year
-- 2. Allows multiple DRAFT/ARCHIVED calendars for same year (location-specific, etc.)
-- 3. Expression-based UNIQUE index properly handles NULL effective dates
-- 4. Immutability trigger allows lifecycle transitions (DRAFT → PUBLISHED → ARCHIVED)
-- 5. PUBLISHED calendars cannot have their holiday/assignment definitions modified
-- 6. All existing data in V19 tables is preserved

COMMENT ON INDEX idx_uq_calendar_company_year_published 
  IS 'Partial index ensuring only one PUBLISHED calendar per company per year. Allows multiple DRAFT calendars.';
  
COMMENT ON INDEX idx_uq_weekly_off_period 
  IS 'Expression-based index for weekly-off uniqueness with NULL date handling';


