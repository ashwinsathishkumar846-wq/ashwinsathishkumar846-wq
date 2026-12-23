# Setup

JobPilot is a Claude Code configuration, not an app. There is no server to start.

## Requirements

- Claude Code (built and tested with 2.1.357), signed in with a claude.ai account for the Google connectors
- Node.js 20 or later (browser server) and Python 3.9 or later (standard library only)
- Google Chrome, on your own computer

## Install

1. Clone the repository and start `claude` in its top folder. Claude Code reads `CLAUDE.md`, the skills and the
   commands from there.
2. Trust the folder, then approve the `playwright` server when asked.
3. Connect Gmail and Calendar: see [MCP_SETUP.md](MCP_SETUP.md).
4. Put your resume in `data/profile/` and run `/jobpilot-start`.

## Keep your data private and persistent

This repository is public, so `data/` is git-ignored and is never pushed.

- **On your own computer** it stays between sessions. This is the simplest choice.
- **In a cloud session** it is lost when the container is recycled. For lasting cloud use, copy JobPilot into a
  **private** repository and delete the `/data/**` lines from its `.gitignore`, so your records can be committed.

## Cloud network access

The environment must allow these hosts:
`boards-api.greenhouse.io`, `api.lever.co`, `api.ashbyhq.com`, `remotive.com`, `www.arbeitnow.com`.
Opening a company's own career page in the browser needs that company's host too.

## Problems

| Symptom | Cause and fix |
|---|---|
| Commands do not appear | Claude Code was started in another folder. Start it in the repository root. |
| `every source failed` with 403 | Network rules block the job boards. See above. |
| One source `FAILED ... 404` | The company changed job boards. Fix or remove its slug in `config/sources.json`. |
| Browser does not start | Run `node scripts/jobpilot/browser-mcp.mjs` and read the error. Install Chrome if it is missing. |
