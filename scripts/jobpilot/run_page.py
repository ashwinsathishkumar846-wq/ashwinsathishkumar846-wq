#!/usr/bin/env python3
"""Write run.html: one page showing what the last run found, scored, wrote and tracked.

  run_page.py [--sample]      --sample labels the applicant as fictional

Reads only the stored records in JOBPILOT_DATA, so it cannot show something that did not happen.
"""
import json
import re
import sys
from html import escape as e

from store import DATA, JOBS, TRACKER, load

jobs, tracked = load(JOBS, {}), load(TRACKER, {})
prof = load(DATA / "profile" / "profile.json", {})
scored = sorted((j for j in jobs.values() if "match" in j), key=lambda j: -j["match"]["score"])
safe = lambda u: u if re.match(r"https?://", u or "") else "#"
items = lambda xs: "".join(f"<li>{e(str(x))}</li>" for x in xs) or "<li>None</li>"
LABEL = {"skills": "Skills", "projects": "Projects", "education": "Education", "experience": "Experience",
         "location": "Location", "employment_type": "Job type", "career": "Career path"}
MAX = {"skills": 35, "projects": 15, "education": 10, "experience": 20, "location": 10, "employment_type": 5, "career": 5}


def card(n, j):
    m = j["match"]
    bars = "".join(f'<div class="b"><span>{LABEL[k]}</span><i><u style="width:{100 * v / MAX[k]:.0f}%"></u></i>'
                   f'<span>{v}/{MAX[k]}</span></div>' for k, v in m["breakdown"].items())
    caps = "".join(f'<p class="cap">Limited to {c["max"]}: {e(c["reason"])}</p>' for c in m["caps"])
    return f"""<article><div class="top"><div class="s">{m['score']}</div><div><h3><a href="{e(safe(j['application_url']))}">{e(j['title'])}</a></h3>
<p class="m">{e(j['company'])}, {e(j['location'] or 'location not stated')}. Posted {e(j['posted_at'] or 'date not stated')}. {e(m['label'])}.</p></div></div>
<p>{e(m['why'])}</p>{caps}<details{' open' if n == 0 else ''}><summary>Evidence and gaps</summary><div class="g"><div>{bars}</div>
<div><h4>Resume evidence</h4><ul>{items(m['supporting_skills'])}</ul><h4>Missing</h4><ul>{items(m['missing'])}</ul></div></div>
<h4>Recommendation</h4><p>{e(m['recommendation'])}</p></details></article>"""


mail = sorted((DATA / "applications").glob("*/*/email.md"), key=lambda p: p.stat().st_mtime)
rows = "".join(f"<tr><td>{r['match_score'] if r['match_score'] is not None else '-'}</td><td>{e(r['title'])}</td><td>{e(r['company'])}</td><td>{e(r['status'])}</td>"
               f"<td>{e(r['email_status'])}</td></tr>" for r in sorted(tracked.values(), key=lambda r: -(r["match_score"] or 0)))
active = sum(j["listing_status"] == "active" for j in jobs.values())
seen = max((j["verified_at"] for j in jobs.values()), default="never")
name = (prof.get("contact") or {}).get("name") or "Applicant"
note = '<p class="note">The applicant is fictional and the resume is a sample. The job listings are real.</p>' if "--sample" in sys.argv else ""
page = f"""<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>JobPilot run</title><style>
:root{{color-scheme:light dark;--bg:#f6f7f5;--card:#fff;--t:#1c2321;--m:#5a6561;--l:#dbe0dc;--a:#0b6b50;--w:#8a5a00}}
@media(prefers-color-scheme:dark){{:root{{--bg:#141817;--card:#1d2321;--t:#e8ecea;--m:#a3aeaa;--l:#343d3a;--a:#5fd0a9;--w:#e5b454}}}}
*{{box-sizing:border-box}}body{{margin:0;background:var(--bg);color:var(--t);font:16px/1.55 system-ui,sans-serif}}main{{max-width:860px;margin:auto;padding:32px 18px 64px}}
h1{{font-size:1.9rem;margin:0}}h2{{font-size:1.25rem;margin:40px 0 12px}}h3{{font-size:1.05rem;margin:0}}h4{{font-size:.9rem;margin:12px 0 2px}}p{{margin:6px 0}}ul{{margin:4px 0;padding-left:20px}}
a{{color:var(--a)}}.m{{color:var(--m);font-size:.92rem}}.note{{border:1px solid var(--w);color:var(--w);padding:8px 12px;border-radius:6px}}
article,.mail{{background:var(--card);border:1px solid var(--l);border-radius:8px;padding:16px;margin:12px 0}}.top{{display:flex;gap:14px;align-items:center}}.s{{font-size:1.9rem;font-weight:700;color:var(--a);min-width:48px}}
.cap{{color:var(--w);font-size:.92rem}}summary{{cursor:pointer;color:var(--a);margin-top:8px}}.g{{display:grid;grid-template-columns:1fr 1fr;gap:22px;margin-top:10px}}
.b{{display:grid;grid-template-columns:92px 1fr 44px;gap:8px;align-items:center;font-size:.85rem;margin:5px 0}}.b i{{height:8px;background:var(--l);border-radius:4px;overflow:hidden}}.b u{{display:block;height:100%;background:var(--a)}}
.mail{{white-space:pre-wrap;overflow-wrap:anywhere}}.sc{{overflow-x:auto}}table{{border-collapse:collapse;width:100%}}td,th{{text-align:left;padding:8px 10px;border-bottom:1px solid var(--l)}}
@media(max-width:620px){{.g{{grid-template-columns:1fr}}}}</style><main>
<h1>JobPilot run for {e(name)}</h1><p class="m">Listings last checked {e(seen)}</p>{note}
<p>{active} active openings matched the search, from {len({(j['source'], j['source_ref']) for j in jobs.values()})} boards. {len(scored)} were read in full and scored. {len(tracked)} are tracked.</p>
<h2>Best five matches</h2>{''.join(card(n, j) for n, j in enumerate(scored[:5])) or '<p>Nothing scored yet.</p>'}
<h2>Also scored</h2><ul>{''.join(f"<li>{j['match']['score']}: {e(j['title'])}, {e(j['company'])}. {e(j['match']['caps'][0]['reason'] if j['match']['caps'] else j['match']['why'])}</li>" for j in scored[5:]) or '<li>None</li>'}</ul>
<h2>Application email</h2><div class="mail">{e(mail[-1].read_text(encoding='utf-8').strip()) if mail else 'None written yet.'}</div>
<h2>Tracker</h2><div class="sc"><table><tr><th>Score</th><th>Role</th><th>Company</th><th>Status</th><th>Email</th></tr>{rows}</table></div>
</main></html>"""
out = DATA / "run.html"
out.write_text(page, encoding="utf-8")
print("wrote", out)
