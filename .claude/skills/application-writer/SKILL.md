---
name: application-writer
description: Write tailored application material for a specific job - email, cover letter, resume suggestions, project highlights and recruiter message - based on the real job description and the user's real profile. Use when the user asks to prepare, draft or improve an application.
argument-hint: "[job id]"
---

# Application writer

1. **Pick jobs**: `$ARGUMENTS`, else tracked jobs with status Shortlisted, best score first, at most three
   per run. Run `jobs.py verify ID`; if it has expired, set the tracker to Closed and move on.
2. **Read** `jobs.py show ID` and the profile. List the job's 3 to 5 real needs and the user's strongest
   honest evidence for each. If the evidence is thin, say so before writing.
3. **Write** to `data/applications/<company>/<job-title>/`:
   - `email.md`: `To:` (a verified address, or `not found`), `Subject:`, then 120 to 180 words. Say which
     role, the most relevant evidence, why this company in one specific sentence, and a clear ask.
   - `cover-letter.md`: 250 to 350 words. Open with the problem the team works on, prove fit with two
     projects, close plainly.
   - `resume-suggestions.md`: reorder, reword or cut, as `current → suggested`, each tied to a phrase in the
     description. Separately list real gaps that must **not** be added.
   - `project-highlights.md`: two or three projects as problem, what was built, tools, result.
   - `outreach.md`: recruiter message under 80 words.
4. **Check** every sentence:
   - Each claim about the user is in the profile. No invented metric, link, tool or seniority.
   - A skill whose evidence is `listed` is "familiar with", never "experienced in".
   - Each claim about the company comes from the description or a page you opened.
   - Graduation date and availability are stated honestly.
   - No filler ("I am writing to express my keen interest"), no placeholders left behind.
5. **Track**: `tracker.py set ID --status "Application prepared" --note "Documents in data/applications/..."`.
6. **Show** the email in full, name the other files, and give the application URL. Most of these jobs take
   applications through that form: the user submits it, or approves you doing so step by step. Mark it
   Applied only with evidence: `tracker.py set ID --status Applied --evidence "..."`.
