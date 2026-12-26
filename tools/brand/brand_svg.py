"""Ubah SVG logo AJT (path absolut M/L/H/V/Q/Z, grup translate+skewX) ke path tanpa transformasi."""
import math, re, sys

def parse(svg):
    """Hasil: daftar (fill, fill_rule, [perintah]) dengan koordinat dalam ruang viewBox logo."""
    out = []
    # grup miring
    g = re.search(r'<g transform="translate\(([-\d.]+) ([-\d.]+)\) scale\(1\) skewX\(([-\d.]+)\)">(.*?)</g>', svg, re.S)
    tx, ty, sk = float(g.group(1)), float(g.group(2)), math.tan(math.radians(float(g.group(3))))
    skew = lambda x, y: (x + sk * y + tx, y + ty)
    ident = lambda x, y: (x, y)
    for body, f in ((g.group(4), skew), (svg[:g.start()] + svg[g.end():], ident)):
        for m in re.finditer(r'<path fill="(#[0-9A-Fa-f]{6})"( fill-rule="evenodd")? d="([^"]+)"', body):
            out.append((m.group(1), bool(m.group(2)), absolute(m.group(3), f)))
    return out

def absolute(d, f):
    toks = re.findall(r'[MLHVQZ]|-?\d*\.?\d+(?:e-?\d+)?', d)
    i, cmd, x, y, res = 0, None, 0.0, 0.0, []
    num = lambda: float(toks[i])
    while i < len(toks):
        t = toks[i]
        if t in 'MLHVQZ':
            cmd = t; i += 1
            if t == 'Z': res.append(('Z',)); continue
        if cmd == 'M' or cmd == 'L':
            x, y = float(toks[i]), float(toks[i+1]); i += 2
            res.append((cmd, f(x, y)))
            if cmd == 'M': cmd = 'L'
        elif cmd == 'H':
            x = float(toks[i]); i += 1; res.append(('L', f(x, y)))
        elif cmd == 'V':
            y = float(toks[i]); i += 1; res.append(('L', f(x, y)))
        elif cmd == 'Q':
            cx, cy, x, y = (float(v) for v in toks[i:i+4]); i += 4
            res.append(('Q', f(cx, cy), f(x, y)))
        else:
            raise ValueError(cmd)
    return res

def fmt(cmds, s=1.0, ox=0.0, oy=0.0, prec=2):
    p = lambda pt: f"{pt[0]*s+ox:.{prec}f},{pt[1]*s+oy:.{prec}f}"
    out = []
    for c in cmds:
        if c[0] == 'Z': out.append('Z')
        elif c[0] == 'Q': out.append(f"Q{p(c[1])} {p(c[2])}")
        else: out.append(f"{c[0]}{p(c[1])}")
    return ''.join(out)

def vector(paths, vw, vh, wdp, hdp, s=1.0, ox=0.0, oy=0.0, colors=None, bg=None, comment="", prec=2):
    lines = ['<?xml version="1.0" encoding="utf-8"?>']
    if comment: lines.append(f'<!-- {comment} -->')
    lines.append(f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="{wdp}dp"\n    android:height="{hdp}dp"\n    android:viewportWidth="{vw}"\n    android:viewportHeight="{vh}">')
    if bg: lines.append(f'    <path android:fillColor="{bg[0]}" android:pathData="{bg[1]}" />')
    for fill, evenodd, cmds in paths:
        c = (colors or {}).get(fill.upper(), fill.upper())
        rule = '\n        android:fillType="evenOdd"' if evenodd else ''
        lines.append(f'    <path\n        android:fillColor="{c}"{rule}\n        android:pathData="{fmt(cmds, s, ox, oy, prec)}" />')
    lines.append('</vector>')
    return '\n'.join(lines) + '\n'

def svg(paths, vw, vh, s=1.0, ox=0.0, oy=0.0, colors=None, bg=None, title=None):
    out = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {vw} {vh}"' + (' role="img"' if title else ' aria-hidden="true"') + '>']
    if title: out.append(f'<title>{title}</title>')
    if bg: out.append(bg)
    for fill, evenodd, cmds in paths:
        c = (colors or {}).get(fill.upper(), fill.upper())
        out.append(f'<path fill="{c}"' + (' fill-rule="evenodd"' if evenodd else '') + f' d="{fmt(cmds, s, ox, oy)}"/>')
    out.append('</svg>')
    return ''.join(out)
