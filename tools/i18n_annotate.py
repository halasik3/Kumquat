#!/usr/bin/env python3
"""Writes a context comment above each text in res/values/strings.xml, for translators:

    <!-- where: Library · button, keep it short · %1$s = a number -->
    <string name="library_all_1_s">All %1$s</string>

where = the screen (from the file that uses it), what kind of text it is (from the code around the use: a button, a tab,
a title, a message in a tool's log…), and what each placeholder holds (from the expression passed for it).
Run after adding strings; comments it wrote before ("<!-- where: …") are replaced, hand-written ones are kept.

  python3 tools/i18n_annotate.py
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app/src/main/res/values/strings.xml")
SRC = os.path.join(ROOT, "app/src/main/java/com/nszconverter")
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from i18n_extract import match_paren  # noqa

SCREENS = [
    ("ui/home/", "Queue tab"), ("tasks/TaskCards", "Queue → a job's card"), ("tasks/TaskQueue", "Queue: job cards and notifications"),
    ("tasks/Progress", "Queue → a running job's step line"), ("tasks/RepackOps", "a Repack job's messages"),
    ("ui/history/", "Queue → Repacks / Clean up (finished jobs)"), ("ui/components/Setup", "setup (first start, and Settings)"),
    ("ui/onboarding/", "first start"), ("ui/settings/LanguageScreen", "Settings → Language list"), ("ui/settings/", "Settings"), ("ui/components/SearchFolders", "Settings → Other folders to search"),
    ("ui/components/UpdateKeepChooser", "the Keep update files choice (setup, Settings, a popup after updating)"),
    ("ui/components/StorageChips", "top bar"), ("update/", "app updates (popup, Settings → Updates)"),
    ("ui/library/", "Library"), ("nup/UpdateFinder", "Library offers"), ("ui/components/PortBadge", "Library: the 🥜 / 🍌 badge"),
    ("ui/repack/", "Repack tab"), ("ui/nup/", "Repack tools: Game files, Edit, Dump folder, Convert files, Compress"),
    ("ui/eden/", "Repack → Eden installs"), ("ui/cleanup/", "Clean up tab"), ("ui/components/UnlistedDialog", "popup: which games build as .nup"),
    ("ui/components/", "shared parts"), ("MainActivity", "app-wide (tab bar, popups)"),
]

KINDS = [  # (pattern in the code just before the use, what it is)
    (r"\bTab\($|\btext = \{\s*$", "tab, keep it very short"),
    (r"FilterChip\([^\n]*$", "filter chip, keep it short"),
    (r"(TextButton|Button|OutlinedButton|FilledTonalButton)\([^\n]*\{\s*(Text\()?$", "button, keep it short"),
    (r"placeholder\s*=\s*\{\s*Text\($", "hint inside a search box"),
    (r"title\s*=\s*(\{\s*Text\()?$", "title"),
    (r"Badge\($", "small label, keep it short"),
    (r"\blog\([^\n]*$", "a message in the tool's log on screen (the saved job log keeps English)"),
    (r"\bfail\([^\n]*$", "an error message"),
    (r"status\s*=\s*$", "a status line"),
    (r"Candidate\([^\n]*$", "why Clean up suggests deleting it"),
    (r"(tips|steps)\s*=\s*listOf\([^\n]*$", "a tip"),
]


def hint(expr):
    e = expr.strip()
    if re.search(r"human|Bytes\(|freed|\bsaved\b", e): return "a size, e.g. 3.1 GB"
    if re.search(r"version|\bver\b|display|\bupd\b", e, re.I): return "a version, e.g. 1.2.0"
    if re.search(r"\.size\b|count|\b(n|ok|bad|left|waiting|failed|files|done|total|items)\b", e, re.I): return "a number"
    if re.search(r"name|title|label|file|path|folder|dir\b|game", e, re.I): return "a name (game, file or folder)"
    if re.search(r"err|message|reason|why", e, re.I): return "a reason or error, already translated"
    return f"from the code: {e[:40]}"


def uses():
    out = {}
    for dp, _, fs in os.walk(SRC):
        for f in fs:
            if not f.endswith(".kt"): continue
            p = os.path.join(dp, f); rel = os.path.relpath(p, SRC)
            s = open(p, encoding="utf-8").read()
            for m in re.finditer(r"R\.(string|plurals)\.([a-z0-9_]+)", s):
                out.setdefault(m.group(2), []).append((rel, s, m.start()))
    return out


def args_of(s, pos):
    """The arguments after the R.string.x in its call: stringResource(R.string.x, a, b) / Tr.s(R.string.x, a, b)."""
    start = s.rfind("(", 0, pos)
    try: end = match_paren(s, start)
    except Exception: return []
    inner = s[start + 1:end - 1]
    parts, depth, buf, i = [], 0, [], 0
    while i < len(inner):
        c = inner[i]
        if c == '"':
            j = i + 1
            while j < len(inner) and inner[j] != '"':
                j += 2 if inner[j] == '\\' else 1
            buf.append(inner[i:j + 1]); i = j + 1; continue
        if c in "([{": depth += 1
        if c in ")]}": depth -= 1
        if c == ',' and depth == 0: parts.append(''.join(buf)); buf = []
        else: buf.append(c)
        i += 1
    parts.append(''.join(buf))
    return [p.strip() for p in parts[1:] if p.strip()]


def describe(key, found, text):
    rel, s, pos = found[0]
    screen = next((n for k, n in SCREENS if k in rel), rel)
    before = s[max(0, s.rfind("\n", 0, pos - 1) + 1):pos]
    before = re.sub(r"(stringResource|Tr\.s|Tr\.p|plural|com\.nszconverter\.ui\.components\.plural)\($", "", before.rstrip())
    kind = next((k for pat, k in KINDS if re.search(pat, before)), None)
    bits = [screen] + ([kind] if kind else [])
    phs = sorted(set(re.findall(r"%(\d)\$([sd])", text)))
    if phs:
        a = args_of(s, pos)
        for n, t in phs:
            i = int(n) - 1
            if i < len(a): bits.append(f"%{n}${t} = {hint(a[i])}")
            elif "plurals" in s[pos - 12:pos] and n == "1": bits.append(f"%{n}${t} = a number")
    return " · ".join(bits)


def main():
    x = open(RES, encoding="utf-8").read()
    x = re.sub(r"\n[ \t]*<!-- where: [^\n]*-->", "", x)        # our earlier comments
    u = uses()
    lines = x.split("\n"); out = []; done = 0
    for i, line in enumerate(lines):
        m = re.match(r'\s*<(string|plurals) name="([^"]+)"', line)
        if m and m.group(2) in u:
            prev = out[-1].strip() if out else ""
            # a hand-written comment right above (not a one-word group heading) already gives the context
            if not (prev.startswith("<!--") and " " in prev.strip("<!- >")):
                if m.group(1) == "string":
                    text = re.sub(r"<[^>]+>", "", line)
                else:
                    j = i; text = ""
                    while j < len(lines) and "</plurals>" not in lines[j]: text += lines[j]; j += 1
                indent = re.match(r"\s*", line).group(0)
                out.append(f"{indent}<!-- where: {describe(m.group(2), u[m.group(2)], text)} -->"); done += 1
        out.append(line)
    text = "\n".join(out)
    res_dir = os.path.dirname(os.path.dirname(RES))
    in_xml = set()
    for dp, _, fs in os.walk(os.path.dirname(res_dir)):
        for f in fs:
            if f.endswith(".xml") and os.path.join(dp, f) != RES:
                in_xml |= set(re.findall(r"@string/([a-z0-9_]+)", open(os.path.join(dp, f), encoding="utf-8").read()))
    unused = [k for k in re.findall(r'<(?:string|plurals) name="([^"]+)"', text) if k not in u and k not in in_xml and k != "app_name"]
    for k in unused:
        text = re.sub(r'\n[ \t]*<string name="%s"[^>]*>.*?</string>' % k, "", text, flags=re.S)
        text = re.sub(r'\n[ \t]*<plurals name="%s">.*?</plurals>' % k, "", text, flags=re.S)
    text = re.sub(r"\n[ \t]*<!-- [a-z]+ -->\n(?=\s*(<!-- [a-z]+ -->|</resources>))", "\n", text)   # headings left empty
    open(RES, "w", encoding="utf-8").write(text)
    print(f"{done} comments written; {len(unused)} unused strings removed: {', '.join(unused[:12])}{'…' if len(unused) > 12 else ''}")


if __name__ == "__main__":
    main()
