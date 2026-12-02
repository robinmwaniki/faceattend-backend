# Identity and access-control schema

F09 introduces the first identity persistence boundary using Liquibase. The migration stores credential verifiers only; it does not implement login, password reset, authorization enforcement or session issuance.

## Tables

- `user_account`: normalized username/email uniqueness, adaptive password hash, lifecycle status and UTC timestamps.
- `role`: seeded platform roles `SUPER_ADMIN`, `HR_MANAGER`, `DEPARTMENT_MANAGER` and `EMPLOYEE`.
- `user_role`: many-to-many role assignment with optional assigning account.
- `department`: minimal department reference required to enforce manager scope referential integrity; employee records are added in the workforce phase.
- `manager_scope`: department-scoped manager grants with revocation metadata.
- `account_recovery_token`: one-way token hash, expiry and single-use marker.
- `user_session`: one-way session/refresh-token hash, expiry and revocation metadata.

## Security requirements

1. Application code must use an adaptive password hashing algorithm (for example Argon2id or BCrypt) before writing `password_hash`. This migration does not choose or implement the encoder.
2. Recovery and session tokens must be cryptographically random opaque values. Only a keyed/one-way verifier hash is persisted; raw tokens are returned once and never logged.
3. Normalize username/email in application code consistently before populating normalized columns. Email is optional; multiple NULL values are allowed.
4. Enforce role and department scope checks in backend services and query predicates. A database row alone does not authorize access.
5. Audit role grants, revocations, account status changes, recovery issuance/consumption and session revocation.
6. Use short expiries, single-use recovery tokens, refresh-token rotation and replay detection in the authentication implementation phase.
7. No employee account, recovery token, session or real personal data is seeded. Only four non-personal system roles are seeded.
8. Migration rollback drops only F09-created tables. Never run destructive rollback against production without a separately approved recovery plan and verified backup.

## Compatibility notes

The employee foreign key is intentionally deferred until the workforce schema exists; a user account may exist without an employee profile (for example, an initial system administrator). The department table is introduced as a minimal reference entity so `manager_scope.department_id` has an enforced foreign key. Later workforce work extends department metadata and introduces employee records.
