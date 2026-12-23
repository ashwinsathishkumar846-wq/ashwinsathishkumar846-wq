---
description: Demonstrate the unattended morning run - live search, three applications, all emailed to your own inbox
---
Show what the scheduled morning job does, without contacting any company. The applicant is the fictional person in
`demo/sample-resume.pdf`. Run every script with `JOBPILOT_DATA=data/demo`. Announce each step in one short line, and
work through to the end without asking questions.

Starting this command is the user's approval to send up to three demo emails **to the connected address itself**,
and to nobody else.

1. **Mailbox**: find the connected address (`in:sent`, page size 1, metadata only). It must be one the user has
   confirmed as theirs in this session or in the prompt that started the run. If not, send nothing and say so.
2. **Search**: `jobs.py discover`. Report sources, listings read and new jobs.
3. **Score**: score new relevant jobs with the job-matcher skill. Reuse a score only if the description is unchanged,
   and say so.
4. **Choose** the best three scoring 70 or more, and confirm each with `jobs.py verify`. Name one job that was
   rejected and why.
5. **Write** `email.md` for each under `data/demo/applications/<company>/<job>/`, 90 to 150 words, different for each
   job, using only facts in the sample resume. The subject is `[DEMO] <role>, <company>`. The first line is
   `DEMO: sent only to my own inbox. The applicant is fictional.`
6. **Send** each one to the connected address only, with `demo/sample-resume.pdf` attached. No cc or bcc. Never use a
   company's address, even if the advert gives one. Find each message in Sent.
7. **Track** each job: `--status "Application prepared" --email-status sent --evidence "Demo message <id>, own inbox"`.
   Never use the status Applied: no company received anything.
8. **Show**: run `python3 scripts/jobpilot/run_page.py --sample` and send the user `data/demo/run.html`.

If a send is refused or waits for permission, say so and finish the other steps. End with a table (company, role, score,
sent at) and this sentence: "In real use, these go to the address each company published, using your own resume."
