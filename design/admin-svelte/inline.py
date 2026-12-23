"""Satukan hasil build Vite ke satu index.html (JS, CSS, huruf di dalam), supaya bisa dibuka di sandbox ber-origin null."""
import base64, pathlib, re, sys
d = pathlib.Path(sys.argv[1]); out = pathlib.Path(sys.argv[2])
html = (d / "index.html").read_text()
def font(m):
    f = d / "assets" / pathlib.Path(m[1]).name
    return "url(data:font/woff2;base64," + base64.b64encode(f.read_bytes()).decode() + ")"
def css(m):
    s = (d / m[1].lstrip("./")).read_text()
    # hanya huruf latin dan latin-ext yang dipakai untuk bahasa Indonesia
    s = re.sub(r"@font-face\{[^}]*(cyrillic|vietnamese|greek|symbols|math)[^}]*\}", "", s)
    s = re.sub(r"url\((?:\./|\.\./)?(?:assets/)?([^)]+\.woff2)\)", font, s)
    s = re.sub(r",?url\([^)]+\.woff\)\s*format\(\"woff\"\)", "", s)
    return "<style>" + s + "</style>"
def js(m):
    s = (d / m[1].lstrip("./")).read_text()
    assert "</script" not in s.lower()
    return '<script type="module">' + s + "</script>"
html = re.sub(r'<link rel="stylesheet"[^>]*href="([^"]+)"[^>]*>', css, html)
html = re.sub(r'<script type="module"[^>]*src="([^"]+)"[^>]*></script>', js, html)
html = html.replace("<head>", '<head><link rel="icon" href="data:,">', 1)
assert "assets/" not in html, re.findall(r".{40}assets/.{40}", html)[:3]
out.mkdir(parents=True, exist_ok=True); (out / "index.html").write_text(html)
print(f"{out/'index.html'}: {len(html)//1024} KB")
