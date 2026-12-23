---
name: job-discovery
description: Find real, currently open jobs from Greenhouse, Lever, Ashby, Remotive, Arbeitnow, company career pages and web search; verify and deduplicate them. Use when the user asks to find, search for, refresh or verify job openings.
argument-hint: "[role, location or company]"
---

# Job discovery

1. **Read** the target roles, locations and employment types in `data/profile/profile.json`.
   Narrow by `$ARGUMENTS` if given.
2. **Fetch**: `python3 scripts/jobpilot/jobs.py discover`. It normalises, skips duplicates and marks jobs
   that left a company's board as expired. Remotive asks for only a few calls a day, so if the store was
   refreshed in the last 6 hours, reuse it unless asked.
   - `FAILED ... 404`: that company's slug is wrong or gone. Find the right one or remove it from
     `config/sources.json`.
   - Every source failing with a proxy or 403 error is a network block. Say which hosts are blocked.
3. **Shortlist**: `jobs.py list --region india --early`, then `--region remote --early`, then without
   `--early`. Adapt `--region` to the profile. If a role in the profile finds nothing, check
   `title_include_regex` in `config/sources.json`.
4. **Widen beyond the APIs**, especially to startups and research organisations. Use web search such as
   `"machine learning intern" Bengaluru (site:jobs.lever.co OR site:jobs.ashbyhq.com OR site:job-boards.greenhouse.io)`.
   - Company on Greenhouse, Lever or Ashby: add its slug to `config/sources.json` and rerun `discover`.
   - Otherwise open the page with the browser, confirm the role is open and an apply control exists, write
     the fields to a temporary JSON file and run `jobs.py add FILE`. Required: `title`, `company`,
     `application_url`, `description`, `source`. Optional: `location`, `employment_type`, `salary`,
     `posted_at` (only if the page shows it), `remote`, `tags`.
   - Skip pages behind a login or CAPTCHA. LinkedIn results are leads only: find the same job on the
     company's own site.
5. **Verify** what you will present: `jobs.py verify ID...`. `unconfirmed` or `unknown` means open the page
   in the browser; if you cannot confirm it, label it unverified.
6. **Report** counts per source, failures, and a table of the best leads: title, company, location, type,
   posted date, link, verification time. Write "not stated" for missing data. Offer matching next.

Required skills and experience are in the free-text description; read them there with `jobs.py show ID`.
