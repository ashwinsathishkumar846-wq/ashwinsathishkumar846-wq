---
description: Initialise JobPilot - check profile, integrations and pending work
---
Initialise JobPilot. Actually test each item; do not assume.

1. **Profile**: does `data/profile/profile.json` exist, and which fields are empty or in `assumed`? If it is
   missing, look for a resume in `data/profile/` and run the resume-analyzer skill; ask for one if there is none.
2. **Job sources**: `python3 scripts/jobpilot/jobs.py discover --source greenhouse` (skip if refreshed today).
3. **Browser**: open a public page with the Playwright MCP tools and read its title.
4. **Gmail and Calendar**: list the tools available, then run the mailbox identity gate from CLAUDE.md.
5. **Pending work**: `python3 scripts/jobpilot/tracker.py due` and `list`.

Finish with a table (item, working / blocked, exact fix) and the single most useful next command.
