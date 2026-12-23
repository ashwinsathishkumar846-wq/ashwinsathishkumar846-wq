---
name: application-tracker
description: Maintain the persistent job application tracker and produce progress reports. Use when the user reports a submission, reply, rejection, interview or offer, asks about the status of applications or due follow-ups, or wants a job-search report.
argument-hint: "[report | due | what changed]"
---

# Application tracker

All changes go through `python3 scripts/jobpilot/tracker.py`; it keeps history and rejects invalid states.

| Need | Command |
|---|---|
| Track a job | `add JOB_ID` |
| Change something | `set JOB_ID --status "..." --email-status ... --contact ... --followup YYYY-MM-DD --interview ISO --note "..."` |
| See everything | `list` or `list --status "Applied"` |
| What needs attention | `due` |
| Report | `report --save` |

Statuses: Discovered, Shortlisted, Application prepared, Awaiting approval, Applied, Recruiter responded,
Interview scheduled, Rejected, Offer received, Closed.

- **Applied needs proof** in `--evidence`: a Gmail message id, a confirmation page you saw, or the user's
  statement ("user confirmed submission on 5 Jan"). An unsent draft or opened form is not Applied.
- When the user says "I applied to X", find X in `list`. If several match, ask which. Record the date they
  give with `--applied-on`, and suggest a follow-up 7 to 10 days later.
- For a job that is not in the store, add it with `jobs.py add` first (see job-discovery).
- Interview dates are ISO with an offset, such as `2027-01-12T15:00:00+05:30`.

For a report, run `report --save`, show the numbers, then add your own reading: what is working, what has
stalled, which skill gaps recur in low scores, and the next three actions. With few applications, do not
draw conclusions from percentages.
