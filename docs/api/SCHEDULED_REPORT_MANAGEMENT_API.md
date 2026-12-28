# Scheduled attendance report management API

The first management slice exposes:
- `GET /api/v1/admin/report-schedules` to list schedules.
- `POST /api/v1/admin/report-schedules` to create a schedule.
- `POST /api/v1/admin/report-schedules/{id}/deactivate` to deactivate one.

All operations are restricted through the existing attendance-review policy (HR Manager or Super Admin). Schedule times are interpreted in `Africa/Nairobi`; the computed next execution instant is stored as a PostgreSQL `timestamptz`. Weekly days use ISO numbering (Monday=1 through Sunday=7); monthly days are limited to 1–28 to avoid month-end ambiguity. Recipients are bounded to 1–20, validated as email addresses at the request boundary, and each must match an active HR Manager or Super Admin account email; arbitrary external addresses are rejected. Optional employee references are checked against the employee table.

This API does not execute schedules, generate attachments, enqueue report emails, or enable SMTP. Those remain separate worker/delivery work. The scheduler and delivery worker must remain disabled until explicitly enabled in deployment.
