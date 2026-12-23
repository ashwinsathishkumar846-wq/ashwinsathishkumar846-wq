---
name: resume-analyzer
description: Onboard the user or update their profile. Reads a PDF, DOCX or text resume, extracts a structured profile, asks for job preferences, and reports strengths and gaps. Use when a resume is provided, when data/profile/profile.json is missing or outdated, or when the user asks for resume feedback.
argument-hint: "[path to resume]"
---

# Resume analyzer

1. **Find the resume**: the path in `$ARGUMENTS`, an attachment, or the newest PDF/DOCX/TXT/MD in
   `data/profile/`. If there is none, ask for it. Copy a resume from elsewhere into `data/profile/`.
   If the name on it is not the user's, stop and ask.
2. **Read it**: PDF with the Read tool (it also handles scans); DOCX, TXT or MD with
   `python3 scripts/jobpilot/resume_text.py FILE`.
3. **Extract** into `data/profile/profile.json`, using the structure of
   `data/profile/profile.template.json`: education, projects, languages, technical skills, certifications,
   internships, work experience, achievements, publications, keywords.
   - Copy facts; do not embellish. Leave unknown fields `null` or `[]`.
   - Give each skill its `evidence`: `project`, `work`, `certification`, or `listed` (named only).
     Matching depends on this distinction.
   - When updating, keep the user's own edits; ask about contradictions.
4. **Ask for preferences** still missing, in one go (use the question tool if available): job titles,
   industries, locations, remote/hybrid/on-site, internship/graduate/full-time, earliest start date,
   salary expectation (optional), experience level, work authorisation, and the Google address they
   apply from (`contact.google_account`).
   If they want to skip, record sensible defaults and list those fields in `assumed`.
5. **Validate**: `python3 -m json.tool data/profile/profile.json > /dev/null`.
6. **Report**: a short profile summary; strengths with evidence; gaps against the target roles (check
   against real descriptions in the job store if it has any); resume fixes such as missing metrics or
   links; and any assumed fields to confirm.
