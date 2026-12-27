# Attendance Excel report

## Endpoint

`GET /api/v1/admin/reports/attendance.xlsx`

Required query parameters:

- `fromDate`: inclusive work date in `YYYY-MM-DD`.
- `toDate`: inclusive work date in `YYYY-MM-DD`.

Optional query parameters:

- `employeeReference`: employee UUID.
- `status`: `OPEN` or `CLOSED`.

The endpoint requires an authenticated Super Admin or HR Manager and returns an
`.xlsx` attachment.

## Workbook contents

The workbook contains:

- **Summary:** report generation time, inclusive date range, timezone, filters, session
  count, open/closed counts, total late minutes, total early-departure minutes and total
  worked hours.
- **Attendance:** work date, employee number, employee name, effective check-in/out,
  session status, late minutes, early-departure minutes and worked hours.

Work dates are written as ISO date strings. Timestamps are rendered in
`Africa/Nairobi` as ISO-like local date-time strings to avoid spreadsheet timezone
reinterpretation. Numeric durations and minute totals remain numeric cells.

Employee-controlled text is written explicitly as string cells, never as formulas. The
export does not create formulas from names, employee numbers or other record values.
No biometric data, recognition payloads, kiosk credentials or secrets are included.

## Safety limits and retry behavior

- Both dates are required, ordered and limited to 367 inclusive calendar dates.
- The export is capped at 5,000 attendance sessions. Larger exports return HTTP 413 and
  require narrower filters.
- Data is read through the authorized attendance-session query under repeatable-read
  isolation while paging.
- Empty result sets produce a valid workbook with headers and a zero-session summary.
- HTTP 400 requires corrected filters; HTTP 401/403 requires valid authorized access;
  HTTP 413 requires narrower filters.
- Transient network or server failures may be retried with the same filters. The endpoint
  is read-only and safe to repeat.

The workbook is read-only output and does not alter attendance records or audit history.
