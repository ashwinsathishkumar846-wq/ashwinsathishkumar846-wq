---
name: job-matcher
description: Score discovered jobs from 0 to 100 against the user's actual resume and explain fit, gaps, concerns and whether to apply. Use when the user asks to match, rank, evaluate or compare jobs, or asks if a job suits them.
argument-hint: "[job id, or number of jobs]"
---

# Job matcher

You judge; the script only checks arithmetic and stores the result. Read the profile and the **full
description** (`python3 scripts/jobpilot/jobs.py show ID`). Never score from the title.

Choose candidates with `jobs.py list --unscored` plus filters, about 10 to 20 unless told otherwise.

## Rubric (points add up to 100)

| Key | Max | Full marks | Around half | Near zero |
|---|---|---|---|---|
| `skills` | 35 | All must-have skills shown in projects or work | Half shown, or mostly `listed` only | Core stack absent |
| `projects` | 15 | A project solves the same kind of problem | Shares tools or domain | Unrelated |
| `education` | 10 | Degree and graduation year fit | Degree in progress but accepted | Required degree missing |
| `experience` | 20 | Meets the stated level | Slightly under; projects compensate | Years short |
| `location` | 10 | Preferred place, or remote open to the user's country | Relocation possible | No right to work there |
| `employment_type` | 5 | Preferred type | Acceptable | Not wanted |
| `career` | 5 | Directly on the target path | Adjacent | Unrelated |

## Caps

Apply every one that fits, each with its reason. The lowest wins.

- Must-have experience is 2 years above the user's: max 45. Above 4 years: max 25.
- User cannot take the job when it starts (for example full-time while still studying): max 55.
- Must live or be authorised in a country where the user is not, with no sponsorship stated: max 50.
- Internship open only to other graduation years, degrees or universities: max 40.
- Most must-have skills missing: max 50.
- Opening not verified as active: max 74.
- Posted over 12 months ago, even if still listed: max 70, because it may be an evergreen or forgotten advert.

Bands: 90-100 excellent, 75-89 strong, 60-74 moderate, below 60 low. Nothing earns 90 with an unmet
must-have. If everything scores high, or you want to be kind, you are doing it wrong. A list with no
strong match is a valid result; say so.

## Record

Write to a temporary file, then `jobs.py score ID FILE`:

```json
{
  "breakdown": {"skills": 26, "projects": 12, "education": 9, "experience": 14, "location": 10, "employment_type": 5, "career": 5},
  "caps": [{"max": 74, "reason": "Opening not verified"}],
  "why": "One to three sentences tied to the description",
  "supporting_skills": ["Python (project: ...)"],
  "missing": ["Kubernetes (listed as required)"],
  "concerns": ["Description says 2027 graduates; user graduates in 2028"],
  "recommendation": "Apply | Apply with caveats | Skip, and why"
}
```

Verify the top results (`jobs.py verify`), then track those worth pursuing:
`tracker.py add ID` and `tracker.py set ID --status Shortlisted`.

Present a ranked table, then for the best five: why it matches, resume evidence, missing qualifications,
concerns, and whether to apply. Mention any skill gap that recurs across several jobs.
