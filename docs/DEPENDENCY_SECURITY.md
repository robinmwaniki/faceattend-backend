# Dependency security and vulnerability response

## Automated controls

- Maven dependency inventory is generated as a CycloneDX 1.6 JSON SBOM during `mvn verify`.
- The CI workflow uploads `target/faceattend-backend-sbom.json`; this path matches the Maven CycloneDX plugin's configured output name and default build output directory.
- CI runs OSV Scanner against the checked-out source and Maven dependency manifests. A scanner finding or scanner execution failure must remain visible as a failed check; do not suppress findings or mark the scan as optional.
- Dependabot checks Maven, Docker and GitHub Actions dependencies weekly. Security-labelled updates are reviewed through pull requests, not auto-merged.
- CI and SBOM artifacts must never include runtime secrets, database records, employee information, face images, embeddings or biometric templates.

## Ownership and access

Repository maintainers own dependency triage and remediation. Keep GitHub Actions permissions least-privilege; the CI workflow requires read-only repository contents and artifact upload permissions provided by the workflow token. Do not add credentials to workflow files, build arguments, dependency manifests or artifacts.

## Triage procedure

For each OSV or Dependabot finding:

1. Record the affected package, installed version, advisory identifier, severity, affected dependency path and fixed version (if available).
2. Determine whether the vulnerable code is reachable in the deployed application and whether the affected dependency is runtime or test-only.
3. Prefer a supported patched version. Update the dependency in an isolated pull request and run the complete Maven verification and security scan.
4. If no fix is available, document the exposure, compensating controls, owner and review date. A temporary exception requires explicit maintainer/security-owner approval; it must not be silent.
5. Do not release with an unresolved critical/high finding unless a documented risk decision has been approved by the responsible owner. A scanner outage is not a vulnerability exception.

Suggested response targets: triage critical findings within one business day and high findings within three business days; prioritize remediation according to exploitability, exposure and available fixes. These are operational targets, not claims that findings have already been assessed.

## Failure and recovery

- A failed dependency scan blocks the normal CI gate until the scan is restored or the finding is assessed and resolved through the documented process.
- A missing or malformed SBOM artifact is a build failure. Confirm the CycloneDX plugin output and workflow upload path agree before changing either.
- If GitHub Actions cannot assign a runner, record the run URL and runner/job metadata, preserve the failed check, and retry only after runner availability is restored. Do not bypass branch protection.
- Retain the uploaded SBOM artifact for 30 days as configured in CI. Keep copies of approved release SBOMs with the corresponding release evidence where organizational retention requires it.

## Verification

- Run `mvn --batch-mode --no-transfer-progress --color=never clean verify` and confirm `target/faceattend-backend-sbom.json` exists.
- Confirm CI uploads the generated SBOM and the OSV scan completes.
- Review Dependabot alerts and PRs weekly; document triage decisions for critical/high findings.
- Do not use real employee or biometric data in dependency scanning or test fixtures.
