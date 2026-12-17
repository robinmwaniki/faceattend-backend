# Branch protection and CI policy

FaceAttend uses `main` for promoted releases and `develop` for integration. Feature branches must target `develop`; release promotions target `main`.

## Required repository settings

Apply these rulesets to both `main` and `develop` in each of the three repositories:

- Require pull requests before merging.
- Require the applicable CI jobs to pass before merging.
- Require branches to be up to date before merging, once CI is stable.
- Block force pushes and branch deletion.
- Do not allow administrators or maintainers to bypass required checks for routine changes.
- Do not enable auto-merge as a substitute for reviewing failed checks.
- Keep GitHub Actions permissions read-only unless a workflow has a documented need for write access.

## CI jobs

Each repository runs build/test and dependency-vulnerability checks. The backend uses a separate OSV scan job and publishes a CycloneDX JSON SBOM artifact from Maven verification; the frontend and recognition workflows run OSV after resolving dependencies in their verification job:

| Repository | Verification job |
|---|---|
| `faceattend-backend` | Java 21 / Maven verify / PostgreSQL integration tests |
| `faceattend-frontend` | Node.js 22 / lint / typecheck / tests / production build |
| `faceattend-recognition` | Python 3.12 / Ruff / pytest / dependency audit |

Use the exact check names displayed by GitHub after the first workflow runs when configuring required status checks. Require all successful verification and dependency-scan checks shown by GitHub after their first successful runs.

## Operational safeguards

- Workflows use read-only repository permissions and do not receive deployment credentials.
- Do not expose secrets to pull-request code.
- Keep production deployment separate from CI.
- A failed test, lint, build, migration or dependency-review step must fail the corresponding job.
- Revisit action versions and dependency audit findings during routine maintenance.

## Current limitations to close

- The frontend repository does not yet contain a committed npm lockfile. Its CI currently installs from the declared semver ranges; commit a reviewed `package-lock.json` and switch to `npm ci` for reproducible installs.
- The recognition repository does not yet contain a committed `uv.lock`. CI resolves the declared compatible ranges during setup; commit a reviewed lockfile and use locked sync for reproducible installs.
- The backend Liquibase/Testcontainers integration tests have not been run locally; the first successful backend CI run is the validation gate.
- OSV scanning is used instead of GitHub Dependency Review because Dependency Review is not supported by the current private-repository security configuration.
- Do not mark any job as a required check until GitHub has reported its actual check context and a successful run.
