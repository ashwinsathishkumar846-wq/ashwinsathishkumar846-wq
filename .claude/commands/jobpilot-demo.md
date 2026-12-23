---
description: Live demonstration - resume to ranked jobs to application draft
---
Run the demonstration, announcing each step in one line and showing its real output:

1. Load the resume or `data/profile/profile.json` and show the profile in a few lines.
2. `python3 scripts/jobpilot/jobs.py discover`, then show at least 10 relevant openings with links. If the sources
   give fewer, say how many. Never pad the list.
3. Score at least 10 of them with the job-matcher skill.
4. Show the best five: score, why it matches, evidence, gaps, concerns, whether to apply.
5. Verify the best opportunity is still open and write its application documents (application-writer).
6. Run the mailbox identity gate. If it passes, create an unsent Gmail draft and show recipient, subject and body.
   If no recipient address is published, leave the draft's To field empty and say so. If the gate fails or Gmail
   is disconnected, show the local `email.md` and state clearly that no Gmail draft exists.
7. Record it in the tracker and show `tracker.py list`.

End with what ran for real, which integrations are disconnected, and what needs approval. Simulate nothing. Send nothing.
