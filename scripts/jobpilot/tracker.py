#!/usr/bin/env python3
"""Persistent application tracker (data/tracker/applications.json).

  tracker.py add JOB_ID                          track a job from the job store
  tracker.py set JOB_ID [--status S] [--evidence E] [--contact C] [--email-status E]
                        [--interview ISO] [--followup YYYY-MM-DD] [--note N] [--applied-on YYYY-MM-DD]
  tracker.py list [--status S]
  tracker.py due                                 follow-ups and interviews that need attention
  tracker.py report [--save]                     progress report in Markdown

"Applied" is refused without --evidence (for example a Gmail message id, or the
user's own statement that they submitted the form).
"""
import argparse
import sys
from collections import Counter
from datetime import date, datetime

from store import DATA, JOBS, TRACKER, load, now, save

STATUSES = ["Discovered", "Shortlisted", "Application prepared", "Awaiting approval", "Applied",
            "Recruiter responded", "Interview scheduled", "Rejected", "Offer received", "Closed"]
CONTACTED = {"Applied", "Recruiter responded", "Interview scheduled", "Offer received"}
EMAIL = ["none", "drafted", "awaiting approval", "sent", "replied", "bounced"]


def need(db, i):
    if i not in db:
        sys.exit(f"error: {i!r} is not tracked; run: tracker.py add {i}")
    return db[i]


def cmd_add(a):
    db, jobs = load(TRACKER, {}), load(JOBS, {})
    if a.id in db:
        print(f"already tracked: {a.id} ({db[a.id]['status']})")
        return
    if a.id not in jobs:
        sys.exit(f"error: {a.id!r} is not in the job store")
    j = jobs[a.id]
    db[a.id] = {"company": j["company"], "title": j["title"], "url": j["application_url"],
                "match_score": (j.get("match") or {}).get("score"), "status": "Discovered",
                "date_discovered": (j.get("discovered_at") or now())[:10], "date_applied": None,
                "recruiter_contact": None, "email_status": "none", "interview_date": None,
                "followup_date": None, "notes": [], "history": [{"at": now(), "status": "Discovered"}]}
    save(TRACKER, db)
    print("tracked", a.id)


def cmd_set(a):
    db = load(TRACKER, {})
    r = need(db, a.id)
    try:
        for v in (a.followup, a.applied_on):
            v and date.fromisoformat(v)
        a.interview and datetime.fromisoformat(a.interview)
    except ValueError as e:
        sys.exit(f"error: {e}")
    if a.status == "Applied" and not a.evidence:
        sys.exit("error: 'Applied' needs --evidence proving the submission")
    if a.email_status == "sent" and not a.evidence:
        sys.exit("error: email status 'sent' needs --evidence (the Gmail message id)")
    if a.status == "Interview scheduled" and not (a.interview or r["interview_date"]):
        sys.exit("error: 'Interview scheduled' needs --interview")
    event = {"at": now()}
    if a.status:
        r["status"] = event["status"] = a.status
        if a.status == "Applied":
            r["date_applied"] = a.applied_on or r["date_applied"] or date.today().isoformat()
    for arg, key in (("contact", "recruiter_contact"), ("email_status", "email_status"),
                     ("interview", "interview_date"), ("followup", "followup_date")):
        if getattr(a, arg):
            r[key] = event[key] = getattr(a, arg)
    if a.evidence:
        event["evidence"] = a.evidence
    if a.note:
        r["notes"].append(f"{date.today()}: {a.note}")
    j = load(JOBS, {}).get(a.id) or {}
    if j.get("match"):
        r["match_score"] = j["match"]["score"]
    r["history"].append(event)
    save(TRACKER, db)
    print(f"{a.id}: {r['status']} | email {r['email_status']}")


def ranked(db):
    return sorted(db.items(), key=lambda x: -(x[1]["match_score"] or 0))


def cmd_list(a):
    rows = [(i, r) for i, r in ranked(load(TRACKER, {})) if not a.status or r["status"] == a.status]
    print(f"{len(rows)} tracked")
    for i, r in rows:
        print(f"{str(r['match_score'] if r['match_score'] is not None else '--'):>3} | {r['status']} | {i} | "
              f"{r['title']} | {r['company']} | follow-up {r['followup_date'] or '-'}")


def due_rows(db):
    today = date.today().isoformat()
    for i, r in ranked(db):
        if r["status"] in ("Rejected", "Closed"):
            continue
        if r["followup_date"] and r["followup_date"] <= today:
            yield f"Follow up: {r['title']} at {r['company']} (due {r['followup_date']}) [{i}]"
        if r["interview_date"] and r["interview_date"][:10] >= today:
            yield f"Interview: {r['title']} at {r['company']} on {r['interview_date']} [{i}]"
        if r["status"] == "Awaiting approval":
            yield f"Waiting for your approval: {r['title']} at {r['company']} [{i}]"


def cmd_due(_):
    print("\n".join(due_rows(load(TRACKER, {}))) or "nothing due")


def cmd_report(a):
    db, jobs = load(TRACKER, {}), load(JOBS, {})
    c = Counter(r["status"] for r in db.values())
    ever = [{h.get("status") for h in r["history"]} for r in db.values()]
    applied = sum(bool(s & CONTACTED) for s in ever)
    replied = sum(bool(s & {"Recruiter responded", "Interview scheduled", "Offer received"}) for s in ever)
    interviews = sum("Interview scheduled" in s for s in ever)
    out = [f"# Job search report, {date.today()}", "",
           f"- Jobs in store: {len(jobs)} ({sum(j['listing_status'] == 'active' for j in jobs.values())} active, "
           f"{sum('match' in j for j in jobs.values())} scored)",
           f"- Tracked: {len(db)}", f"- Applied: {applied}",
           f"- Responses: {replied}" + (f" ({100 * replied // applied}% of applied)" if applied else ""),
           f"- Interviews: {interviews}", "", "## Pipeline", "", "| Status | Count |", "|---|---|"]
    out += [f"| {s} | {c[s]} |" for s in STATUSES if c[s]]
    out += ["", "## Needs attention", ""] + ([f"- {x}" for x in due_rows(db)] or ["- Nothing due"])
    out += ["", "## Applications", "", "| Score | Role | Company | Status | Applied | Link |", "|---|---|---|---|---|---|"]
    out += [f"| {r['match_score'] if r['match_score'] is not None else '-'} | {r['title'].replace('|', '/')} | "
            f"{r['company']} | {r['status']} | {r['date_applied'] or '-'} | [open]({r['url']}) |" for _, r in ranked(db)]
    md = "\n".join(out) + "\n"
    print(md)
    if a.save:
        f = DATA / "tracker" / f"report-{date.today()}.md"
        f.write_text(md, encoding="utf-8")
        print("saved", f)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    s = p.add_subparsers(dest="cmd", required=True)
    c = s.add_parser("add"); c.add_argument("id"); c.set_defaults(f=cmd_add)
    c = s.add_parser("set"); c.add_argument("id"); c.set_defaults(f=cmd_set)
    c.add_argument("--status", choices=STATUSES); c.add_argument("--email-status", choices=EMAIL)
    for o in ("evidence", "contact", "interview", "followup", "note", "applied-on"):
        c.add_argument("--" + o)
    c = s.add_parser("list"); c.add_argument("--status", choices=STATUSES); c.set_defaults(f=cmd_list)
    c = s.add_parser("due"); c.set_defaults(f=cmd_due)
    c = s.add_parser("report"); c.add_argument("--save", action="store_true"); c.set_defaults(f=cmd_report)
    a = p.parse_args()
    a.f(a)


if __name__ == "__main__":
    main()
