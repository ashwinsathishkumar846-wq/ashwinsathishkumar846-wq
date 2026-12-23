---
name: interview-manager
description: Handle interview invitations - extract the time from the email, check Google Calendar, propose slots, create the event after approval, and prepare the user. Use when a recruiter proposes an interview, or for scheduling, rescheduling, reminders or interview preparation.
argument-hint: "[job id or company]"
---

# Interview manager

**First run the mailbox identity gate in CLAUDE.md**; it covers Calendar too. If Calendar is unavailable, do
steps 1, 2 and 7 and give the user the details to enter by hand.

1. **Read the whole thread** and extract: company, role, date, time, **timezone**, duration, format,
   link or address, interviewers, anything to prepare. Quote the sentence containing the time. If the timezone
   or date is ambiguous ("Tuesday 3pm"), do not guess: ask, or draft a question to the recruiter.
   Compare the sender's domain with the company's; flag a mismatch.
2. **Convert** to the user's timezone (`preferences.timezone`) and state both.
3. **Check the calendar** from 30 minutes before to 30 minutes after, and list any conflicts.
4. **On conflict**, use the free-time tool to offer three slots inside working hours in both timezones,
   and draft a reply. Sending it needs approval.
5. **Ask** for approval with title, start, end, timezone, location or link, reminders and attendees. Add no
   attendees unless asked, because that emails them.
6. **After approval** create the event, read it back to confirm, then
   `tracker.py set ID --status "Interview scheduled" --interview <ISO with offset>`. Check first that the same
   event is not there already. Changes and deletions need their own approval.
7. **Prepare**: a one-page brief in the job's `data/applications/` folder with the role's key requirements,
   which project proves each, likely questions, honest answers for the gaps, and questions to ask.

**Follow-up reminders**: `tracker.py due` lists them. Offer a calendar reminder and create it only when approved.
