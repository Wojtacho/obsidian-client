#!/usr/bin/env python3
"""Every text the menus show must have a Polish translation with the same number of %s."""
import glob
import json
import os
import re
import sys

root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "mod", "src", "main")
java = os.path.join(root, "java", "io", "github", "wojtacho", "obsidian")
LIT = r'"((?:[^"\\]|\\.)*)"'
texts, plurals = set(), set()


def add(raw):
    t = raw.replace('\\"', '"')
    if re.search("[A-Za-z]{2}", t):
        texts.add(t)


for f in glob.glob(java + "/**/*.java", recursive=True):
    src = open(f, encoding="utf-8").read()
    for m in re.finditer(r"Tr\.s\((?:new String\[\] \{([^}]*)\}|[^\"()]*\?\s*)?" + LIT + r"(?:\s*:\s*" + LIT + ")?|Tr\\.s\\(new String\\[\\] \\{([^}]*)\\}", src):
        for g in m.groups():
            if g is not None and '", "' in g:
                for x in re.findall(LIT, g):
                    add(x)
            elif g is not None:
                add(g)
    for m in re.finditer(r"Tr\.n\([^\"]*" + LIT + r",\s*" + LIT, src):
        add(m[1])
        add(m[2])
        plurals.add(m[2])
    name = os.path.basename(f)
    if name == "SettingsScreen.java":  # rows are translated where they are made
        for m in re.finditer(r"\b(?:config|slider|button|toggle)\(" + LIT + r",\s*(?:" + LIT + ")?", src):
            add(m[1])
            add(m[2] or "")
        for m in re.finditer(r"(?:asked \? [^:\n]*: |asked \? )" + LIT, src):
            if m[1][:1].isupper():
                add(m[1])
        for m in re.finditer(r"^\t\t\t\tbutton\(.*$", src, re.M):
            for x in re.findall(LIT, m[0]):
                if x[:1].isupper():
                    add(x)
        for m in re.finditer(r"[A-Z]+\(" + LIT + r"\)[,;]", src):
            add(m[1])
        add("Checks all files, downloads damaged ones again")
    if name == "StatsTab.java":
        for m in re.finditer(r"(?:TIME|RECENT|NAME)\(" + LIT, src):
            add(m[1])
        for m in re.finditer(LIT, src):
            if m[1][:5] in ("Delet", "Reset", "Total", "The t"):
                add(m[1])
        texts.update(["Overview", "Worlds", "Servers"])
    if name == "MicrosoftSetupScreen.java":
        for x in re.findall(LIT, src[src.index("HELP = {"):src.index("};")]):
            add(x)

pl = json.load(open(os.path.join(root, "resources", "assets", "obsidiancore", "lang", "pl_pl.json"), encoding="utf-8"))
P = "obsidian.ui."
missing = sorted(t for t in texts if P + t not in pl) + sorted(p + "|few" for p in plurals if P + p + "|few" not in pl)
wrong = [k for k, v in pl.items() if k.startswith(P) and k.count("%s") != v.count("%s")]
for t in missing:
    print("no translation:", json.dumps(t, ensure_ascii=False))
for t in wrong:
    print("different number of %s:", t)
print(len(texts), "texts,", len(missing), "missing,", len(wrong), "wrong")
sys.exit(1 if missing or wrong else 0)
