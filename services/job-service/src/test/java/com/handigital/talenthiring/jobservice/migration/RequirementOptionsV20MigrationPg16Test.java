package com.handigital.talenthiring.jobservice.migration;

/**
 * Every V19 → V20 migration test again, on PostgreSQL 16: the version the local
 * deployment runs (postgres:16-alpine). Its own disposable container; never a
 * configured database.
 */
class RequirementOptionsV20MigrationPg16Test extends RequirementOptionsV20MigrationTest {

    @Override
    protected String image() {
        return "postgres:16-alpine";
    }
}
