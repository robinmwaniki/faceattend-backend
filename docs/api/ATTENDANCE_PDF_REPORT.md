# Attendance PDF report

## Endpoint

`GET /api/v1/admin/reports/attendance.pdf`

Required query parameters:

- `fromDate`: inclusive work date in `YYYY-MM-DD`.
- `toDate`: inclusive work date in `YYYY-MM-DD`.

Optional query parameters:

- `employeeReference`: employee UUID.
- `status`: `OPEN` or `CLOSED`.

The endpoint requires an authenticated Super Admin or HR Manager. It returns an attachment with content type `application/pdf`.

## Report contents

The report includes work date, employee number, employee name, effective check-in and check-out timestamps, session status, late minutes, early-departure minutes and worked hours. Timestamps are displayed in `Africa/Nairobi`. The report identifies its generation time, date filters and timezone.

Corrected effective timestamps are displayed; original event values and correction history remain in the application's auditable records. No biometric data, recognition payloads, kiosk credentials or secrets are included.

## Safety limits

- Both dates are required, ordered and limited to 367 inclusive calendar dates.
- The export is capped at 5,000 attendance sessions. Larger exports return HTTP 413 and require narrower filters.
- The report reads from the backend attendance-session summary and uses a repeatable-read transaction while paging, so concurrent writes do not shift rows between pages.
- Empty result sets produce a valid PDF with an explicit no-records message.

The export endpoint is read-only. It does not change attendance records or their audit history.
