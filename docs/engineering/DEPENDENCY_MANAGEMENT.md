# Dependency management and vulnerability response

## Automated inventory

The backend Maven verification generates a CycloneDX 1.6 JSON software bill of materials (SBOM) containing compile- and runtime-scope dependencies. CI publishes it as the `faceattend-backend-sbom` artifact for 30 days. Test-scope dependencies and license text are excluded from the published inventory.

## Vulnerability detection

- The backend CI runs OSV-Scanner recursively against the repository on pull requests and pushes.
- Dependabot checks Maven dependencies, Docker base images and GitHub Actions weekly and opens reviewable pull requests.
- Dependency updates are not auto-merged. Review the complete diff, changelog, compatibility, licence and CI results before merging.
- A missing, skipped or failing vulnerability scan is not a passing result.

## Triage and ownership

Repository maintainers own dependency-alert triage and review of automated update pull requests. For each critical or high-severity finding:

1. Identify the affected direct or transitive dependency and whether the vulnerable code path is reachable.
2. Prefer a patched compatible version; update the dependency and run the full Maven/Testcontainers and Docker verification.
3. If no safe upgrade exists, document the affected component, exposure, compensating controls, owner and review date in a tracked issue. Do not silently suppress the finding.
4. Do not merge a change with an unresolved critical/high finding unless an explicit, time-bounded exception is reviewed and recorded by the repository maintainers.

## Security and privacy

The SBOM contains dependency metadata, not runtime configuration or employee records. Never add credentials, tokens, database dumps, biometric data or production environment files to CI artifacts. The SBOM artifact is retained for 30 days; archive it separately only if an approved release evidence process requires longer retention.

## Scope limitations

OSV and Dependabot provide automated detection and update proposals; they do not replace manual security review, penetration testing, licence review or production risk acceptance. This workflow does not deploy the application.
