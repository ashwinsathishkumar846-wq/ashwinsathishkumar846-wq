#!/usr/bin/env python3
"""Job store: fetch public job APIs, normalise, deduplicate, verify, record scores.

  jobs.py discover [--source NAME ...]     fetch every source in config/sources.json
  jobs.py list [--region india|remote|any] [--early] [--unscored|--scored] [--limit N]
  jobs.py show ID                          full record including the description
  jobs.py verify ID [ID ...]               re-check that openings are still live
  jobs.py add FILE.json                    add a job found by browser or web search
  jobs.py score ID FILE.json               store Claude's evaluation (see job-matcher skill)

Standard library only. No scraping: every source is a documented public endpoint.
"""
import argparse
import hashlib
import html
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone

from store import JOBS, ROOT, load, now, save

CONFIG = ROOT / "config" / "sources.json"
WEIGHTS = {"skills": 35, "projects": 15, "education": 10, "experience": 20,
           "location": 10, "employment_type": 5, "career": 5}
ATS = ("greenhouse", "lever", "ashby")


def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "JobPilot/1.0", "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=45) as r:
        return json.load(r)


def text(raw):
    """HTML (possibly entity-escaped, as Greenhouse sends it) to plain text."""
    s = html.unescape(raw or "")
    s = re.sub(r"(?is)<(script|style).*?</\1>", " ", s)
    s = re.sub(r"(?i)<li[^>]*>", "\n- ", s)
    s = re.sub(r"(?i)<(br|/p|/div|/h\d|/ul|/ol)[^>]*>", "\n", s)
    s = html.unescape(re.sub(r"<[^>]+>", " ", s)).replace("\xa0", " ")
    s = re.sub(r"[ \t]+", " ", s)
    return re.sub(r"\s*\n\s*(\n\s*)*", "\n", s).strip()


def epoch(v, ms=False):
    return datetime.fromtimestamp(v / (1000 if ms else 1), timezone.utc).strftime("%Y-%m-%d") if v else None


def job(source, sid, title, company, location, url, desc, **kw):
    return {"id": f"{source}-{sid}", "title": (title or "").strip(), "company": company,
            "location": (location or "").strip() or None, "employment_type": kw.get("employment_type"),
            "remote": kw.get("remote"), "salary": kw.get("salary"), "description": desc,
            "tags": kw.get("tags") or [], "application_url": url, "source": source,
            "source_ref": kw.get("ref"), "posted_at": kw.get("posted_at"),
            "updated_at": kw.get("updated_at"), "listing_status": "active", "verified_at": now()}


# ------------------------------------------------------------------ sources
def greenhouse(slug, name):
    d = get(f"https://boards-api.greenhouse.io/v1/boards/{slug}/jobs?content=true")
    return [job("greenhouse", f"{slug}-{j['id']}", j["title"], name, (j.get("location") or {}).get("name"),
                j["absolute_url"], text(j.get("content")), ref=slug,
                posted_at=(j.get("first_published") or "")[:10] or None,
                updated_at=(j.get("updated_at") or "")[:10] or None) for j in d["jobs"]]


def lever(slug, name):
    out = []
    for j in get(f"https://api.lever.co/v0/postings/{slug}?mode=json"):
        c = j.get("categories") or {}
        desc = "\n".join([j.get("descriptionPlain") or text(j.get("description"))]
                         + [f"{x.get('text')}\n{text(x.get('content'))}" for x in j.get("lists") or []]
                         + [j.get("additionalPlain") or ""]).strip()
        s = j.get("salaryRange")
        out.append(job("lever", f"{slug}-{j['id']}", j["text"], name,
                       "; ".join(c.get("allLocations") or [c.get("location") or ""]), j["hostedUrl"], desc, ref=slug,
                       employment_type=c.get("commitment"), posted_at=epoch(j.get("createdAt"), ms=True),
                       remote=True if j.get("workplaceType") == "remote" else None,
                       salary=f"{s.get('min')}-{s.get('max')} {s.get('currency')} {s.get('interval')}" if s else None))
    return out


def ashby(slug, name):
    d = get(f"https://api.ashbyhq.com/posting-api/job-board/{slug}?includeCompensation=true")
    out = []
    for j in d["jobs"]:
        if j.get("isListed") is False:
            continue
        locs = [j.get("location")] + [x.get("location") for x in j.get("secondaryLocations") or []]
        out.append(job("ashby", f"{slug}-{j['id']}", j["title"], name, "; ".join(x for x in locs if x), j["jobUrl"],
                       j.get("descriptionPlain") or text(j.get("descriptionHtml")), ref=slug,
                       employment_type=j.get("employmentType"), remote=j.get("isRemote"),
                       posted_at=(j.get("publishedAt") or "")[:10] or None,
                       salary=(j.get("compensation") or {}).get("compensationTierSummary")))
    return out


def remotive(_, __):
    # Remotive asks for few calls per day and for a link back to the Remotive URL.
    return [job("remotive", j["id"], j["title"], j["company_name"], j.get("candidate_required_location"), j["url"],
                text(j.get("description")), employment_type=j.get("job_type"), remote=True, tags=j.get("tags"),
                salary=j.get("salary") or None, posted_at=(j.get("publication_date") or "")[:10] or None)
            for j in get("https://remotive.com/api/remote-jobs")["jobs"]]


def arbeitnow(_, __):
    out = []
    for page in (1, 2, 3):
        rows = get(f"https://www.arbeitnow.com/api/job-board-api?page={page}").get("data") or []
        out += [job("arbeitnow", j["slug"], j["title"], j["company_name"], j.get("location"), j["url"],
                    text(j.get("description")), employment_type=", ".join(j.get("job_types") or []) or None,
                    remote=j.get("remote"), tags=j.get("tags"), posted_at=epoch(j.get("created_at"))) for j in rows]
        if not rows:
            break
    return out


FETCH = {"greenhouse": greenhouse, "lever": lever, "ashby": ashby, "remotive": remotive, "arbeitnow": arbeitnow}


# ------------------------------------------------------------------ helpers
def norm(s):
    return re.sub(r"[^a-z0-9]+", " ", (s or "").lower()).strip()


def dedupe_key(j):
    return "|".join(norm(j[k]) for k in ("company", "title", "location"))


def region(j):
    loc = (j.get("location") or "").lower()
    india = re.search(r"\b(india|bengaluru|bangalore|hyderabad|chennai|pune|mumbai|gurgaon|gurugram|noida|"
                      r"delhi|coimbatore|kochi|kolkata|ahmedabad)\b", loc)
    # Company-wide "remote" is often country-restricted: only a hint, Claude reads the description.
    remote = j.get("remote") or "remote" in loc or "worldwide" in loc or "anywhere" in loc
    return {"india": bool(india), "remote": bool(remote)}


def label(score):
    return ("Excellent match" if score >= 90 else "Strong match" if score >= 75
            else "Moderate match" if score >= 60 else "Low match")


def find(store, jid):
    if jid not in store:
        sys.exit(f"error: unknown job id {jid!r}")
    return store[jid]


def early(j, cfg):
    return bool(re.search(cfg["early_career_regex"], j["title"], re.I))


# ------------------------------------------------------------------ commands
def cmd_discover(a):
    cfg, store = load(CONFIG, None), load(JOBS, {})
    want = re.compile(cfg["title_include_regex"], re.I)
    skip = re.compile(cfg["title_exclude_regex"], re.I)
    targets = [(s, slug, name) for s in ATS for slug, name in cfg[s].items()]
    targets += [("remotive", None, None), ("arbeitnow", None, None)]
    if a.source:
        targets = [t for t in targets if t[0] in a.source]

    def run(t):
        try:
            return t, FETCH[t[0]](t[1], t[2]), None
        except Exception as e:                                       # noqa: BLE001 - reported per source
            return t, [], f"{type(e).__name__}: {e}"

    with ThreadPoolExecutor(6) as ex:
        results = list(ex.map(run, targets))
    by_key = {dedupe_key(j): i for i, j in store.items()}
    new = dup = expired = seen = 0
    failed = []
    for (src, slug, _), rows, err in results:
        if err:
            failed.append(f"{src}{'/' + slug if slug else ''}: {err}")
            continue
        seen += len(rows)
        if src in ATS:                                    # full board listing: a missing job is closed
            live = {j["id"] for j in rows}
            for i, j in store.items():
                if j["source"] == src and j["source_ref"] == slug and i not in live and j["listing_status"] != "expired":
                    j.update(listing_status="expired", verified_at=now())
                    expired += 1
        for j in rows:
            if not want.search(j["title"]) or skip.search(j["title"]):
                continue
            key = dedupe_key(j)
            other = by_key.get(key)
            if other and other != j["id"] and store[other]["listing_status"] == "active":
                dup += 1
                continue
            old = store.get(j["id"])
            if old:
                j = {**old, **j}
            else:
                j["discovered_at"] = now()
                new += 1
            store[j["id"]] = j
            by_key[key] = j["id"]
    save(JOBS, store)
    active = sum(j["listing_status"] == "active" for j in store.values())
    print(f"sources ok {len(results) - len(failed)}/{len(results)} | listings read {seen} | new {new} | "
          f"duplicates skipped {dup} | newly expired {expired} | active in store {active}")
    for f in failed:
        print("  FAILED", f)
    if len(failed) == len(results):
        sys.exit("error: every source failed; nothing was discovered")


def cmd_list(a):
    cfg, store = load(CONFIG, None), load(JOBS, {})
    rows = []
    for j in store.values():
        r = region(j)
        if j["listing_status"] != "active" and not a.all:
            continue
        if a.region != "any" and not r[a.region]:
            continue
        if a.early and not early(j, cfg):
            continue
        if (a.scored and "match" not in j) or (a.unscored and "match" in j):
            continue
        rows.append(j)
    rows.sort(key=lambda j: j.get("posted_at") or "", reverse=True)
    rows.sort(key=lambda j: -(j.get("match") or {}).get("score", -1))
    print(f"{len(rows)} jobs" + (f" (showing {a.limit})" if len(rows) > a.limit else ""))
    for j in rows[:a.limit]:
        m = j.get("match")
        print(f"{str(m['score']) if m else '--':>3} | {j['id']} | {j['title']} | {j['company']} | "
              f"{j['location'] or 'not stated'} | {j['employment_type'] or 'type n/a'} | "
              f"posted {j['posted_at'] or 'n/a'} | {j['listing_status']}")


def cmd_show(a):
    print(json.dumps(find(load(JOBS, {}), a.id), indent=2, ensure_ascii=False))


def cmd_verify(a):
    store, boards, bad = load(JOBS, {}), {}, 0
    for i in a.ids:
        j = find(store, i)
        try:
            if j["source"] in ATS:
                k = (j["source"], j["source_ref"])
                if k not in boards:
                    boards[k] = {x["id"] for x in FETCH[k[0]](k[1], j["company"])}
                status = "active" if i in boards[k] else "expired"
            else:                                         # aggregators: reachable page is not proof of an opening
                req = urllib.request.Request(j["application_url"], headers={"User-Agent": "JobPilot/1.0"})
                with urllib.request.urlopen(req, timeout=30) as r:
                    status = "unconfirmed" if r.status == 200 else "unknown"
        except urllib.error.HTTPError as e:
            status = "expired" if e.code in (404, 410) else "unknown"
        except Exception as e:                                       # noqa: BLE001
            print(f"  {i}: check failed ({e})")
            status = "unknown"
        if status in ("active", "expired"):
            j.update(listing_status=status, verified_at=now())
        bad += status != "active"
        print(f"{status:>11} | {i} | {j['title']} | {j['application_url']}")
    save(JOBS, store)
    if bad:
        print(f"{bad} not confirmed active: open those pages in the browser before preparing an application")


def cmd_add(a):
    with open(a.file, encoding="utf-8") as f:
        d = json.load(f)
    missing = [k for k in ("title", "company", "application_url", "description", "source") if not d.get(k)]
    if missing:
        sys.exit("error: missing " + ", ".join(missing))
    if urllib.parse.urlparse(d["application_url"]).scheme not in ("http", "https"):
        sys.exit("error: application_url must be http(s)")
    store = load(JOBS, {})
    j = job("web", hashlib.sha1(d["application_url"].encode()).hexdigest()[:10], d["title"], d["company"],
            d.get("location"), d["application_url"], d["description"],
            **{k: d.get(k) for k in ("employment_type", "remote", "salary", "posted_at", "tags")})
    j.update(source=d["source"], discovered_at=now())
    for i, o in store.items():
        if i == j["id"] or dedupe_key(o) == dedupe_key(j):
            sys.exit(f"duplicate of {i}; not added")
    store[j["id"]] = j
    save(JOBS, store)
    print("added", j["id"])


def cmd_score(a):
    store = load(JOBS, {})
    j = find(store, a.id)
    with open(a.file, encoding="utf-8") as f:
        d = json.load(f)
    b = d.get("breakdown") or {}
    if set(b) != set(WEIGHTS):
        sys.exit("error: breakdown needs exactly " + ", ".join(WEIGHTS))
    for k, v in b.items():
        if isinstance(v, bool) or not isinstance(v, (int, float)) or not 0 <= v <= WEIGHTS[k]:
            sys.exit(f"error: {k} must be 0..{WEIGHTS[k]}")
    for k in ("why", "supporting_skills", "missing", "concerns", "recommendation"):
        if k not in d:
            sys.exit(f"error: missing {k}")
    caps = d.get("caps") or []
    if any(not isinstance(c.get("max"), (int, float)) or not c.get("reason") for c in caps):
        sys.exit("error: each cap needs a numeric max and a reason")
    raw = round(sum(b.values()))
    score = int(min([raw] + [c["max"] for c in caps]))
    j["match"] = {"score": score, "label": label(score), "raw_score": raw, "breakdown": b, "caps": caps,
                  **{k: d[k] for k in ("why", "supporting_skills", "missing", "concerns", "recommendation")},
                  "scored_at": now()}
    save(JOBS, store)
    print(f"{score}/100 {label(score)}" + (f" (raw {raw}, capped)" if score < raw else "") + f" | {j['title']} | {j['company']}")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    s = p.add_subparsers(dest="cmd", required=True)
    c = s.add_parser("discover"); c.add_argument("--source", nargs="+", choices=FETCH); c.set_defaults(f=cmd_discover)
    c = s.add_parser("list"); c.set_defaults(f=cmd_list)
    c.add_argument("--region", choices=["india", "remote", "any"], default="any")
    c.add_argument("--limit", type=int, default=40)
    for o in ("early", "scored", "unscored", "all"):
        c.add_argument("--" + o, action="store_true")
    c = s.add_parser("show"); c.add_argument("id"); c.set_defaults(f=cmd_show)
    c = s.add_parser("verify"); c.add_argument("ids", nargs="+"); c.set_defaults(f=cmd_verify)
    c = s.add_parser("add"); c.add_argument("file"); c.set_defaults(f=cmd_add)
    c = s.add_parser("score"); c.add_argument("id"); c.add_argument("file"); c.set_defaults(f=cmd_score)
    a = p.parse_args()
    try:
        a.f(a)
        sys.stdout.flush()
    except BrokenPipeError:                               # output piped into head
        os.dup2(os.open(os.devnull, os.O_WRONLY), 1)


if __name__ == "__main__":
    main()
