#!/usr/bin/env python3
"""Moves the UI text of Kotlin files into res/values/strings.xml, for translation.

  python3 tools/i18n_extract.py <prefix> <file.kt> [<file.kt> ...]      # rewrite the files, add the strings
  python3 tools/i18n_extract.py --check                                  # list text still written in the code

What it touches: string literals inside calls that put text on screen — Text(...), and the text arguments of
GuideCard / GridTile / MenuTile / Badge / FilterChip-style labels (see CALLS). Every literal inside such a call's
parentheses is a candidate, except code-like ones: compared with == / !=, used as a `when` branch ("x" ->), file
extensions (".nup"), and text without any word in it (" · ", "▾").

Templates become format arguments:  "Saved ${e.saved.humanBytes()} of $total"  →
  stringResource(R.string.lib_saved_of, e.saved.humanBytes(), total)   with   "Saved %1$s of %2$s".

Keys are <prefix>_<first words>; the same text in one prefix shares its key. Strings go into strings.xml under a
comment per prefix. Composable context is assumed (Text and friends always are).
"""
import os
import re
import sys
import xml.sax.saxutils as su

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app/src/main/res/values/strings.xml")
SRC = os.path.join(ROOT, "app/src/main/java")

CALLS = ["Text(", "GuideCard(", "GridTile(", "MenuTile(", "Badge(", "SetupCard(", "InsideRow(", "Section("]


# ---------------------------------------------------------------- a small Kotlin lexer: string literals and their templates
def scan_string(s, i):
    """s[i] == '"' (not a raw string). Returns (end index after the closing quote, parts) where parts are
    ('t', text) and ('e', expression) pieces."""
    assert s[i] == '"'
    if s.startswith('"""', i):
        raise ValueError("raw string")
    j = i + 1
    parts, buf = [], []
    while True:
        c = s[j]
        if c == '\\':
            buf.append(s[j:j + 2]); j += 2; continue
        if c == '"':
            if buf: parts.append(('t', ''.join(buf)))
            return j + 1, parts
        if c == '$' and j + 1 < len(s) and s[j + 1] == '{':
            if buf: parts.append(('t', ''.join(buf))); buf = []
            k = skip_braces(s, j + 1)
            parts.append(('e', s[j + 2:k - 1])); j = k; continue
        if c == '$' and j + 1 < len(s) and (s[j + 1].isalpha() or s[j + 1] == '_'):
            if buf: parts.append(('t', ''.join(buf))); buf = []
            k = j + 1
            while k < len(s) and (s[k].isalnum() or s[k] == '_'): k += 1
            parts.append(('e', s[j + 1:k])); j = k; continue
        buf.append(c); j += 1


def skip_braces(s, i):
    """s[i] == '{'; returns the index after its matching '}', skipping strings inside."""
    depth, j = 0, i
    while True:
        c = s[j]
        if c == '"':
            j, _ = scan_string(s, j); continue
        if c == "'":
            j = skip_char(s, j); continue
        if c == '{': depth += 1
        elif c == '}':
            depth -= 1
            if depth == 0: return j + 1
        j += 1


def skip_char(s, j):
    # 'x' or '\n'
    if s[j + 1] == '\\': return j + 4 if s[j + 3] == "'" else s.index("'", j + 2) + 1
    return j + 3


def match_paren(s, i):
    """s[i] == '('; index after the matching ')'."""
    depth, j = 0, i
    while j < len(s):
        c = s[j]
        if c == '"':
            if s.startswith('"""', j):
                j = s.index('"""', j + 3) + 3; continue
            j, _ = scan_string(s, j); continue
        if c == "'":
            j = skip_char(s, j); continue
        if c == '/' and s.startswith('//', j):
            j = s.index('\n', j); continue
        if c == '(' or c == '[' or c == '{': depth += 1
        elif c == ')' or c == ']' or c == '}':
            depth -= 1
            if depth == 0: return j + 1
        j += 1
    raise ValueError("unbalanced")


# ---------------------------------------------------------------- which literals are words for people
def is_ui_text(parts, before, after):
    text = ''.join(p[1] for p in parts if p[0] == 't')
    words = re.findall(r"[A-Za-z]{2,}", text)
    if not words: return False
    if re.fullmatch(r"\.?[a-z0-9]{1,5}", text.strip()): return False          # "nup", ".nsz", "eden"
    if re.fullmatch(r"[a-z0-9_:.\-/]+", text.strip()): return False          # "tmp:", "dlc_names_online": identifiers
    if re.search(r"(==|!=)\s*$", before) or re.match(r"\s*(==|!=|->)", after): return False
    if re.search(r"(startsWith|endsWith|contains|equals|setOf|listOf\(\s*\"[a-z]+\"\s*to)\(\s*$", before): return False
    if re.match(r"\s*to\s", after) and re.fullmatch(r"[a-z_]+", text): return False   # "name" to "Name": the key
    return True


def unescape_kt(t):
    return t.replace('\\"', '"').replace("\\$", "$").replace("\\\\", "\\")


def xml_text(t):
    t = su.escape(t)
    t = t.replace("'", "\\'").replace('"', '\\"')
    if t.startswith('@') or t.startswith('?'): t = '\\' + t
    return t


def key_for(prefix, text):
    w = re.findall(r"[a-z0-9]+", text.lower())
    k = prefix + "_" + "_".join(w[:6])
    return re.sub(r"_+", "_", k).strip("_")[:60] or prefix + "_text"


# ---------------------------------------------------------------- the rewrite
def convert(path, prefix, table, calls=None, tr=False):
    """tr: Tr.s(...) instead of stringResource(...), for text built outside composables (toasts, view models)."""
    s = open(path, encoding="utf-8").read()
    out, i, n = [], 0, 0
    spans = []
    for call in (calls or CALLS):
        for m in re.finditer(r"(?<![A-Za-z0-9_])" + re.escape(call), s):   # qualified calls too (a.b.SetupCard(…))
            st = m.end() - 1
            try: en = match_paren(s, st)
            except Exception: continue
            spans.append((st, en))
    spans.sort()
    # outermost spans only
    merged = []
    for a, b in spans:
        if merged and a < merged[-1][1]: continue
        merged.append((a, b))
    repl = []
    for a, b in merged:
        j = a
        while j < b:
            c = s[j]
            if c == '"' and not s.startswith('"""', j):
                k, parts = scan_string(s, j)
                if is_ui_text(parts, s[max(a, j - 40):j], s[k:k + 12]):
                    repl.append((j, k, parts))
                j = k; continue
            if c == '/' and s.startswith('//', j):
                j = s.index('\n', j); continue
            if c == "'":
                j = skip_char(s, j); continue
            j += 1
    if not repl: return 0
    res = []
    last = 0
    for (j, k, parts) in repl:
        fmt, args = [], []
        has_args = any(p[0] == 'e' for p in parts)
        for p in parts:
            if p[0] == 't':
                t = unescape_kt(p[1])
                fmt.append(t.replace('%', '%%') if has_args else t)
            else:
                args.append(p[1].strip()); fmt.append(f"%{len(args)}$s")
        text = ''.join(fmt)
        key = table.get((prefix, text))
        if key is None:
            key = base = key_for(prefix, text); x = 2
            used = {v for v in table.values()}
            while key in used: key = f"{base}_{x}"; x += 1
            table[(prefix, text)] = key
        call = ("com.nszconverter.util.Tr.s" if tr else "stringResource") + f"(R.string.{key}" + "".join(f", {a}" for a in args) + ")"
        res.append(s[last:j]); res.append(call); last = k
        n += 1
    res.append(s[last:])
    s2 = ''.join(res)
    for imp in (["import com.nszconverter.R"] if tr else ["import androidx.compose.ui.res.stringResource", "import com.nszconverter.R"]):
        if imp + "\n" not in s2 and not (imp.endswith(".R") and "package com.nszconverter\n" in s2):
            pos = s2.index("\nimport ") + 1
            s2 = s2[:pos] + imp + "\n" + s2[pos:]
    open(path, "w", encoding="utf-8").write(s2)
    return n


# ---------------------------------------------------------------- working code (view models): Tr.s(...) instead of stringResource
VM_FIELDS = r"(?<![A-Za-z0-9_.])(status|notice|reason|note|warning|message)\s*=\s*(?=\")"


def convert_vm(path, prefix, table, log_mode):
    """log("…") → log("…", Tr.s(…)) (log_mode "both": the job log keeps English) or log(Tr.s(…)) ("screen");
    status/notice/reason/note/warning = "…" → Tr.s(…); error("…") → fail("…", Tr.s(…))."""
    s = open(path, encoding="utf-8").read()
    edits = []   # (start, end, kind, parts)
    def literal_at(j):
        k, parts = scan_string(s, j)
        return k, parts
    for m in re.finditer(r"(?<![A-Za-z0-9_.])(log|error)\(\s*\"", s):
        j = m.end() - 1
        if s.startswith('"""', j): continue
        k, parts = literal_at(j)
        rest = s[k:k + 3].lstrip()
        if not rest.startswith(")"): continue          # log("a" + x): leave
        if not is_ui_text(parts, "", ""): continue
        edits.append((j, k, m.group(1), parts))
    for m in re.finditer(VM_FIELDS, s):
        j = m.end()
        k, parts = literal_at(j)
        if not is_ui_text(parts, "", s[k:k + 12]): continue
        edits.append((j, k, "field", parts))
    for m in re.finditer(r"(?<![A-Za-z0-9_.])Candidate\(", s):
        st = m.end() - 1
        en = match_paren(s, st); j = st
        while j < en:
            if s[j] == '"' and not s.startswith('"""', j):
                k, parts = literal_at(j)
                if is_ui_text(parts, s[max(st, j - 40):j], s[k:k + 12]) and not any(a <= j < b for a, b, _, _ in edits):
                    edits.append((j, k, "field", parts))
                j = k; continue
            j += 1
    if not edits: return 0
    edits.sort()
    out, last = [], 0
    for (j, k, kind, parts) in edits:
        fmt, args = [], []
        has_args = any(p[0] == 'e' for p in parts)
        for p in parts:
            if p[0] == 't':
                t = unescape_kt(p[1]); fmt.append(t.replace('%', '%%') if has_args else t)
            else:
                args.append(p[1].strip()); fmt.append(f"%{len(args)}$s")
        text = ''.join(fmt)
        key = table.get((prefix, text))
        if key is None:
            key = base = key_for(prefix, text); x = 2
            used = set(table.values())
            while key in used: key = f"{base}_{x}"; x += 1
            table[(prefix, text)] = key
        tr = f"Tr.s(R.string.{key}" + "".join(f", {a}" for a in args) + ")"
        lit = s[j:k]
        if kind == "log":
            new = f"{lit}, {tr}" if log_mode == "both" else tr
        elif kind == "error":
            # error("…") → fail("…", …): the word before the literal is rewritten too
            new = None
        else:
            new = tr
        if kind == "error":
            pos = s.rindex("error(", 0, j)
            out.append(s[last:pos]); out.append(f"fail({lit}, {tr}"); last = k
            continue
        out.append(s[last:j]); out.append(new); last = k
    out.append(s[last:])
    s2 = ''.join(out)
    for imp in ["import com.nszconverter.util.Tr", "import com.nszconverter.util.fail", "import com.nszconverter.R"]:
        if imp + "\n" not in s2:
            pos = s2.index("\nimport ") + 1
            s2 = s2[:pos] + imp + "\n" + s2[pos:]
    open(path, "w", encoding="utf-8").write(s2)
    return len(edits)


def write_strings(table, prefix):
    x = open(RES, encoding="utf-8").read()
    have = set(re.findall(r'<string name="([^"]+)"', x))
    new = [(k, t) for (p, t), k in table.items() if p == prefix and k not in have]
    if not new: return 0
    # a "%" in text without arguments isn't a format: say so, or aapt reads "15 % … 50 %" as broken placeholders
    def attrs(t): return ' formatted="false"' if "%" in t and not re.search(r"%\d\$s", t) else ""
    block = f"\n    <!-- {prefix} -->\n" + "".join(f'    <string name="{k}"{attrs(t)}>{xml_text(t)}</string>\n' for k, t in new)
    x = x.replace("</resources>", block + "</resources>")
    open(RES, "w", encoding="utf-8").write(x)
    return len(new)


def existing_table():
    x = open(RES, encoding="utf-8").read()
    t = {}
    for k, v in re.findall(r'<string name="([^"]+)">(.*?)</string>', x, re.S):
        p = k.split("_")[0]
        v = v.replace("\\'", "'").replace('\\"', '"').replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        t[(p, v)] = k
    return t


def check():
    left = 0
    for dp, _, fs in os.walk(SRC):
        for f in fs:
            if not f.endswith(".kt"): continue
            p = os.path.join(dp, f)
            s = open(p, encoding="utf-8").read()
            for m in re.finditer(r'(?<![A-Za-z0-9_.])Text\(\s*"([^"\n]*[A-Za-z]{2,}[^"\n]*)"', s):
                line = s.count("\n", 0, m.start()) + 1
                print(f"{os.path.relpath(p, ROOT)}:{line}: {m.group(1)[:70]}")
                left += 1
    print(f"{left} Text(\"…\") still in code")


if __name__ == "__main__":
    if sys.argv[1:] == ["--check"]:
        check(); sys.exit(0)
    if sys.argv[1] in ("--vm-both", "--vm-screen"):
        mode = "both" if sys.argv[1] == "--vm-both" else "screen"
        prefix, files = sys.argv[2], sys.argv[3:]
        table = existing_table(); total = 0
        for f in files:
            n = convert_vm(f, prefix, table, mode); print(f"{f}: {n} texts"); total += n
        print(f"{write_strings(table, prefix)} new strings under <!-- {prefix} -->, {total} uses")
        sys.exit(0)
    calls, tr = None, False
    while sys.argv[1].startswith("--"):
        if sys.argv[1] == "--calls": calls = sys.argv[2].split(","); del sys.argv[1:3]
        elif sys.argv[1] == "--tr": tr = True; del sys.argv[1]
    prefix, files = sys.argv[1], sys.argv[2:]
    table = existing_table()
    total = 0
    for f in files:
        n = convert(f, prefix, table, calls, tr)
        print(f"{f}: {n} texts"); total += n
    print(f"{write_strings(table, prefix)} new strings under <!-- {prefix} -->, {total} uses")
