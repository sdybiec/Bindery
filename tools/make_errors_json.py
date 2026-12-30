import json, re, sys

src, out = sys.argv[1], sys.argv[2]
ENGINES = {
    "Vellum": ["vellum"],
    "EMFStore": ["emfstore"],
    "Vellum, EMFStore": ["vellum", "emfstore"],
    "Vellum, CDO": ["vellum", "cdo"],
    "All": ["xmi", "vellum", "emfstore", "cdo"],
    "Shared": ["vellum", "emfstore", "cdo"],
    "Offline": ["vellum", "emfstore", "cdo"],
    "FS": ["xmi"],
    "CDO": ["cdo"],
}
entries, category, retryable = [], None, set()
for line in open(src, encoding="utf-8"):
    h = re.match(r"^## (.+) \((\d)xx\)\s*$", line)
    if h:
        category = h.group(1)
        continue
    # The rule that names the codes after which trying again can succeed (EDocumentError.isRetryable).
    t = re.match(r"^- \*\*Trying again\.\*\* .*?can succeed after ([^:]+):", line)
    if t:
        retryable = set(re.findall(r"EDOC-\d{3}", t.group(1)))
        continue
    m = re.match(r"^\| (EDOC-\d{3}) \| (.+?) \| (Error|Warning|Info) \| ([\w, ]+?) \| (.+?) \| (.+?) \|\s*$", line)
    if not m:
        continue
    code, name, sev, eng, msg, rec = m.groups()
    const = re.sub(r"[^A-Za-z0-9]+", "_", name).strip("_").upper()
    entries.append({
        "code": code,
        "constant": const,
        "name": name,
        "category": category,
        "severity": sev.lower(),
        "engines": ENGINES[eng],
        "message": msg,
        # Message and recovery are both filled from the same values (SPI-07), so both name placeholders.
        "placeholders": sorted(set(re.findall(r"\{(\w+)(?::[^}]*)?\}", msg + " " + rec))),
        "recovery": rec,
    })

assert retryable, "no Trying again rule"
assert retryable <= {e["code"] for e in entries}, "Trying again names an unknown code"
for e in entries:
    e["retryable"] = e["code"] in retryable

doc = {
    "$comment": "Generated from docs/spec/03-errors.md. Keep both in step; 03-errors.md is the reviewed text.",
    "version": "0.1",
    "errors": entries,
}
codes = [e["code"] for e in entries]
consts = [e["constant"] for e in entries]
assert len(codes) == len(set(codes)) == len(set(consts)), "duplicate code or constant"
with open(out, "w", encoding="utf-8") as fh:
    json.dump(doc, fh, indent=2, ensure_ascii=False)
    fh.write("\n")
print(len(entries), "errors")
