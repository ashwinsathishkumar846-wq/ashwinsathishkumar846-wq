# User guide

## First run

1. Put your resume (PDF, DOCX, TXT or MD) in `data/profile/`, or attach it in the chat.
2. Run `/jobpilot-start`, then `/resume-analyzer`, and answer the preference questions.
3. Run `/jobpilot-full-run`.

You can edit `data/profile/profile.json` by hand at any time. Applications use only what is in it.

## Commands

| Command | What it does |
|---|---|
| `/jobpilot-start` | Check profile, integrations and pending work |
| `/find-jobs [focus]` | Search live sources and verify openings |
| `/match-jobs [id or number]` | Score jobs against your resume |
| `/prepare-applications [ids]` | Write email, cover letter, resume suggestions, highlights, outreach message |
| `/recruiter-outreach [id]` | Find a published contact and create a Gmail draft |
| `/check-emails [company]` | Read recruiter replies and update the tracker |
| `/schedule-interviews [company]` | Check your calendar and propose events |
| `/job-report` | Progress report |
| `/jobpilot-full-run [focus]` | Everything up to the approval point |
| `/jobpilot-demo` | Live demonstration with a fictional resume; its email goes only to your own inbox |
| `/jobpilot-morning-demo` | Shows the unattended morning run; three demo emails go only to your own inbox |

The skills can be called directly too: `/resume-analyzer`, `/job-discovery`, `/job-matcher`,
`/application-writer`, `/application-tracker`, `/interview-manager`. Plain language also works: "I applied to Postman
yesterday", "any replies?", "is this job worth it? <link>".

## What needs your approval

Sending email, sharing your resume, submitting applications, and any calendar change. You see the exact
content first, and each approval covers one action. LinkedIn applications are always yours to submit.

## Reading a score

90-100 excellent, 75-89 strong, 60-74 moderate, below 60 low. Scores are Claude's judgement against a fixed
rubric, with hard caps such as "requires three years of experience" or "open to other graduation years only". They
measure fit, not your chance of being hired.

## Add a company

Find its job board address and add the last part to `config/sources.json`:
`job-boards.greenhouse.io/postman` becomes `"postman": "Postman"` under `greenhouse`. The same works for
`jobs.lever.co/...` and `jobs.ashbyhq.com/...`.

## Demonstration and run page

`/jobpilot-demo` uses `demo/sample-resume.pdf`, a fictional person, against live job listings, and keeps its records
in `data/demo/`. It ends with `data/demo/run.html`, a page you can open in any browser. For your own data, run
`python3 scripts/jobpilot/run_page.py`; the page is written to `data/run.html`.

## More than one applicant

Set `JOBPILOT_DATA` to a separate folder, such as `data/applicants/<name>`, so profiles and trackers never mix.
