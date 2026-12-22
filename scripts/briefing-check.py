#!/usr/bin/env python3
"""Checks Sevara's briefings on the 100 made-up trial patients, before a change to her is shipped.

It signs in to a test backend as a seeded doctor, asks for a whole-patient briefing of every trial patient through
the normal route and reads each one against the patient's confirmed facts, by words and not by a model:

  allergy   every allergy on record is named
  medicine  every long-term medicine on record is named
  illness   every lasting illness on record is named
  untold    the server's own check found nothing left out (`untold` in the answer)
  reason    no "because" for a replaced medicine when no fact gives a reason
  shape     one to six steps, no fact numbers left in the words

What it cannot see: a wrong date or dose, clumsy language. A doctor has to read for those.

  SHIFA_CHECK_PASSWORD=... python3 scripts/briefing-check.py [--base URL] [--user EMAIL] [--only 37,90] [--out DIR]

Made-up patients on a test backend only: it refuses the production host. About 20 AI calls a minute are allowed
per account, so the 100 take about six minutes. Exit code 1 when any check fails.
"""
import argparse
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor

ALLERGIES = [["sulf", "сульф"], ["penits", "пениц", "penicil"], ["yod", "йод", "iodin"], ["aspirin", "аспирин"], ["chang", "пыльц", "pollen"]]
MEDICINES = [
    ["metformin", "метформин"], ["losartan", "лозартан"], ["levotiroks", "левотирокс", "levothyrox"], ["bisoprolol", "бисопролол"],
    ["atorvastatin", "аторвастатин"], ["atsetilsal", "ацетилсал", "acetylsal"], ["budesonid", "будесонид"],
]
ILLNESSES = [
    ["diabet", "диабет"], ["gipertenz", "гипертенз", "hypertens"], ["ishemik", "stenokard", "ишемич", "стенокард", "ischaem", "ischem", "angina"],
    ["gipotireoz", "гипотиреоз", "hypothyr"], ["astma", "астм", "asthma"],
]
REPLACED = ["in place of", "instead of", "o'rniga", "вместо", "взамен"]
REASON = [
    "because", "due to", "owing to", "as a result of", "caused by", "sababli", "tufayli", "chunki", "sababidan", "oqibatida",
    "natijasida", "потому что", "так как", "из-за", "поскольку", "вследствие", "в связи с", "по причине",
]


def plain(text):
    return re.sub("[‘’ʻʼ`´]", "'", text.lower())


def has(text, stems):
    return any(stem in text for stem in stems)


class Api:
    def __init__(self, base, user, password):
        self.base = base.rstrip("/")
        answer = self.call("POST", "/api/auth/login", {"username": user, "password": password})
        self.token = answer.get("token") or answer.get("accessToken")
        if not self.token:
            sys.exit("Sign-in failed: " + str(answer.get("message") or answer))

    def call(self, method, path, body=None):
        request = urllib.request.Request(self.base + path, method=method, data=json.dumps(body).encode() if body is not None else None)
        request.add_header("Content-Type", "application/json")
        if getattr(self, "token", None):
            request.add_header("Authorization", "Bearer " + self.token)
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                return json.loads(response.read() or b"{}")
        except urllib.error.HTTPError as error:
            try:
                return json.loads(error.read() or b"{}") | {"status": error.code}
            except ValueError:
                return {"status": error.code}


def check(api, case, out):
    patient = case["patientId"]
    twin = api.call("GET", f"/api/patients/{patient}/twin")
    facts = [e for e in twin.get("entries", []) if e.get("kind") == "FACT"]
    answer = {}
    for attempt in range(3):
        answer = api.call("POST", f"/api/ai/twin-briefing/{patient}", {"language": case["language"]})
        if answer.get("status") not in (429, 503):
            break
        time.sleep(20)
    if out:
        with open(os.path.join(out, f"p{patient}.json"), "w") as file:
            json.dump({"case": case, "facts": facts, "briefing": answer}, file, ensure_ascii=False, indent=1)
    steps = answer.get("steps") or []
    if not steps:
        return patient, ["no briefing (" + str(answer.get("status") or answer.get("message") or "empty") + ")"]
    text = plain(" ".join(step["text"] for step in steps))
    titles = [(e.get("type"), plain(e.get("title", ""))) for e in facts]
    failed = []
    for kind, title in titles:
        stems = next((s for s in ALLERGIES if has(title, s)), None) if kind == "ALLERGY" else None
        if stems and not has(text, stems) and "allergy" not in failed:
            failed.append("allergy")
    if any(has(title, stems) and not has(text, stems) for stems in MEDICINES for _, title in titles):
        failed.append("medicine")
    if any(kind == "DIAGNOSIS" and has(title, stems) and not has(text, stems) for stems in ILLNESSES for kind, title in titles):
        failed.append("illness")
    if answer.get("untold"):
        failed.append("untold")
    replaced = any(has(title, REPLACED) for _, title in titles)
    if replaced and not any(has(title, REASON) for _, title in titles) and any(
        has(plain(step["text"]), REASON) and has(plain(step["text"]), [s for stems in MEDICINES for s in stems] + ["lizinopril", "лизиноприл", "lisinopril"])
        for step in steps
    ):
        failed.append("reason")
    if not 1 <= len(steps) <= 6 or re.search(r"\[\d+", text):
        failed.append("shape")
    return patient, failed


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--base", default="https://api-ideation.shifa.uz")
    parser.add_argument("--user", default="seed.doctor15@shifa.dev")
    parser.add_argument("--only", default="", help="patient ids, comma separated")
    parser.add_argument("--out", default="", help="a folder for each patient's facts and briefing")
    args = parser.parse_args()
    if re.search(r"//api\.shifa\.uz", args.base):
        sys.exit("Not on production: the check writes briefings. Use a test backend.")
    password = os.environ.get("SHIFA_CHECK_PASSWORD") or sys.exit("Set SHIFA_CHECK_PASSWORD to the seeded doctor's password.")
    api = Api(args.base, args.user, password)
    cases = api.call("GET", "/api/ai/briefing-trial/cases")
    cases = cases if isinstance(cases, list) else cases.get("cases", [])
    only = {int(x) for x in args.only.split(",") if x.strip()}
    cases = [c for c in cases if not only or c["patientId"] in only]
    if not cases:
        sys.exit("No trial patients found for this account.")
    if args.out:
        os.makedirs(args.out, exist_ok=True)

    def paced(case):
        time.sleep(3)
        return check(api, case, args.out)

    counts, bad = {}, []
    with ThreadPoolExecutor(1) as pool:
        for patient, failed in pool.map(paced, cases):
            for name in failed:
                counts[name] = counts.get(name, 0) + 1
            if failed:
                bad.append(patient)
                print(f"patient {patient}: {', '.join(failed)}", flush=True)
    print(f"\n{len(cases) - len(bad)} of {len(cases)} briefings pass every check.")
    for name, count in sorted(counts.items()):
        print(f"  {name}: {count} fail")
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
