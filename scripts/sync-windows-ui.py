#!/usr/bin/env python3
"""Copies the Windows edition's interface and page scripts into the Android assets.

Usage: scripts/sync-windows-ui.py /path/to/ShunnoBrowser   (the Windows repository)

The Android host speaks the same message protocol as the Windows host (main.rs), so these files
are used unchanged. Desktop only controls are adapted at runtime by assets/android/adapter.js.
"""
import pathlib
import sys

src = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "../ShunnoBrowser")
dst = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets/windows"
dst.mkdir(parents=True, exist_ok=True)

rs = (src / "src/ui_chrome.rs").read_text(encoding="utf-8")
start = rs.index('pub const CHROME_HTML: &str = r##"') + len('pub const CHROME_HTML: &str = r##"')
end = rs.index('"##', start)
(dst / "chrome.html").write_text(rs[start:end], encoding="utf-8")

# offline_page.js is not copied: the host builds the offline page itself (Support.offlinePage).
for name in ["content_guard.min.js", "readability.min.js", "reader.js"]:
    (dst / name).write_bytes((src / "assets/js" / name).read_bytes())

version = next(l.split('"')[1] for l in (src / "Cargo.toml").read_text().splitlines() if l.startswith("version"))
(dst / "WINDOWS_VERSION").write_text(version + "\n")
print(f"Synced Windows UI v{version} into {dst}")

# Scriptlets (`site##+js(name, args)` filter rules): the Windows implementations, in a JSON asset the
# Android host assembles per page (core/filter/Scriptlets.kt).
import json
import re
sl = (src / "src/scriptlets.rs").read_text(encoding="utf-8")
helpers = re.search(r'const HELPERS: &str = r#"(.*?)"#;', sl, re.S).group(1)
table = sl[sl.index("const SCRIPTLETS"):sl.index("fn base64")]
items = []
for m in re.finditer(r'\(\s*"([^"]+)",\s*&\[([^\]]*)\],\s*r#"(.*?)"#,\s*\)', table, re.S):
    names = [m.group(1)] + re.findall(r'"([^"]+)"', m.group(2))
    body = m.group(3)
    fn = re.match(r'function ([A-Za-z0-9_]+)\(', body).group(1)
    items.append({"names": names, "fn": fn, "src": body})
(dst / "scriptlets.json").write_text(json.dumps({"helpers": helpers, "scriptlets": items}, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
print(f"Scriptlets: {len(items)}")
