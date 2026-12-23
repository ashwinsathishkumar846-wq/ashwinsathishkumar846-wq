---
description: Live demonstration with a fictional resume - live jobs, ranking, application, Gmail draft to yourself
---
Run the demonstration, announcing each step in one line and showing its real output. Use
`demo/sample-resume.pdf` (a fictional person) and run every script with `JOBPILOT_DATA=data/demo`, so real records
are never touched.

1. Read the sample resume with the Read tool, extract the profile to `data/demo/profile/profile.json`, and show it in
   a few lines. Say that the applicant is fictional and the jobs are real.
2. Run `jobs.py discover`, then show at least 10 relevant openings with links. If there are fewer, say so.
3. Read the full descriptions and score at least 10 with the job-matcher skill. Reuse scores from earlier today only
   for jobs whose description is unchanged, and say that you did.
4. Show the best five: score, why, evidence, gaps, concerns, whether to apply.
5. Verify the best one is still open, write its application documents under `data/demo/applications/`, and track it.
   `email.md` starts with a `Subject:` line beginning `[DEMO]`, then a line saying the applicant is fictional.
6. Gmail: find the connected address (`in:sent`, page size 1, metadata only) and ask the user to confirm it is theirs
   unless they already did in this session. Create a draft **to that same address only**, with the sample resume
   attached. Never put a company's address on a demo message.
   If Gmail is unavailable, show `email.md` and say that no draft exists.
7. `tracker.py set ID --status "Awaiting approval" --email-status drafted`, then
   `python3 scripts/jobpilot/run_page.py --sample` and send the user `data/demo/run.html`.
8. Show recipient, subject, body and attachment, and ask whether to send this demo email to the user's own inbox.
   Send only after a yes, confirm it in Sent, and record `--email-status sent --evidence "Gmail message <id>"`.
   Leave the status as it is: the job itself was not applied for.

End with what ran for real and what is waiting for approval. Simulate nothing.
