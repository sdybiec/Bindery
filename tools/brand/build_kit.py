import io, os, sys
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
import uharfbuzz as hb

FONTDIR = sys.argv[1]
OUT = sys.argv[2]
os.makedirs(OUT, exist_ok=True)

NAVY, ORANGE = "#16213A", "#C2410C"
LIGHT, ORANGE_DK = "#F4F5F7", "#FB923C"


def load(path):
    f = TTFont(path)
    f.flavor = None
    buf = io.BytesIO(); f.save(buf)
    data = buf.getvalue()
    return TTFont(io.BytesIO(data)), data

SERIF = load(f"{FONTDIR}/ibm-plex-serif-2.0.0/package/fonts/complete/woff2/IBMPlexSerif-Medium.woff2")
SANS = load(f"{FONTDIR}/ibm-plex-sans-2.0.0/package/fonts/complete/woff2/IBMPlexSans-Regular.woff2")


def text_path(font, text, size, x, y):
    """Return (svg path d, advance width) for text with baseline at (x, y)."""
    tt, data = font
    upem = tt["head"].unitsPerEm
    face = hb.Face(data); hbf = hb.Font(face)
    buf = hb.Buffer(); buf.add_str(text); buf.guess_segment_properties()
    hb.shape(hbf, buf, {"kern": True, "liga": True})
    gs = tt.getGlyphSet(); order = tt.getGlyphOrder()
    s = size / upem
    pen = SVGPathPen(gs)
    cx = 0
    for info, pos in zip(buf.glyph_infos, buf.glyph_positions):
        name = order[info.codepoint]
        tp = TransformPen(pen, (s, 0, 0, -s, x + (cx + pos.x_offset) * s, y - pos.y_offset * s))
        gs[name].draw(tp)
        cx += pos.x_advance
    return pen.getCommands(), cx * s

# ---- marks (64-unit grid) ----
B_INK = '<path d="M20 10v44"/><path d="M20 10h14a10 10 0 0 1 0 20H20"/><path d="M20 30h17a12 12 0 0 1 0 24H20"/>'
B_THR = '<path d="M14 18h8M14 32h8M14 46h8"/>'
FAMILY = {
    "bindery": (B_INK, B_THR),
    "vellum": ('<path d="M16 8h22l12 12v36H16z"/><path d="M24 32h18M24 40h18M24 48h10"/>', '<path d="M38 8v12h12"/>'),
    "tessera": ('<rect x="12" y="12" width="18" height="18" rx="3"/><rect x="34" y="12" width="18" height="18" rx="3"/><rect x="12" y="34" width="18" height="18" rx="3"/>',
                '<rect x="34" y="34" width="18" height="18" rx="3"/>'),
    "cambium": ('<circle cx="32" cy="32" r="22"/><circle cx="32" cy="32" r="6"/>', '<circle cx="32" cy="32" r="14"/>'),
}
STROKE = 'fill="none" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"'


def mark_group(name, ink, thr, transform=""):
    i, t = FAMILY[name]
    tr = f' transform="{transform}"' if transform else ""
    return (f'<g{tr} {STROKE}><g stroke="{ink}">{i}</g><g stroke="{thr}">{t}</g></g>')


def write(path, svg):
    with open(os.path.join(OUT, path), "w") as fh:
        fh.write(svg)

for name in FAMILY:
    title = name.capitalize()
    for variant, ink, thr in (("", NAVY, ORANGE), ("-dark", LIGHT, ORANGE_DK), ("-mono", "currentColor", "currentColor")):
        write(f"{name}-mark{variant}.svg",
              f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64" role="img" aria-label="{title}"><title>{title}</title>{mark_group(name, ink, thr)}</svg>\n')

# ---- pixel-tuned 16 px Bindery mark ----
SMALL = ('<g fill="none" stroke-width="2" stroke-linejoin="round">'
         '<g stroke="{ink}"><path d="M6 2v12"/><path d="M6 3h3.5a2.5 2.5 0 0 1 0 5H6"/>'
         '<path d="M6 8h4a2.5 2.5 0 0 1 0 5H6"/></g>'
         '<g stroke="{thr}"><path d="M2 5h5M2 11h5"/></g></g>')
write("bindery-mark-16.svg", f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16" role="img" aria-label="Bindery"><title>Bindery</title>{SMALL.format(ink=NAVY, thr=ORANGE)}</svg>\n')
write("bindery-mark-16-dark.svg", f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16" role="img" aria-label="Bindery"><title>Bindery</title>{SMALL.format(ink=LIGHT, thr=ORANGE_DK)}</svg>\n')

# ---- lockups (mark + outlined wordmark) ----
def lockup(word, ink, thr, text_fill, fname):
    size = 44
    d, w = text_path(SERIF, word, size, 76, 47)
    width = int(76 + w + 8)
    write(fname, f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} 64" role="img" aria-label="{word}"><title>{word}</title>'
                 f'{mark_group("bindery", ink, thr)}<path fill="{text_fill}" d="{d}"/></svg>\n')

lockup("Bindery", NAVY, ORANGE, NAVY, "bindery-lockup.svg")
lockup("Bindery", LIGHT, ORANGE_DK, LIGHT, "bindery-lockup-dark.svg")
lockup("EMF Bindery", NAVY, ORANGE, NAVY, "emf-bindery-lockup.svg")
lockup("EMF Bindery", LIGHT, ORANGE_DK, LIGHT, "emf-bindery-lockup-dark.svg")

# ---- GitHub social preview 1280x640 ----
title_d, _ = text_path(SERIF, "EMF Bindery", 96, 96, 384)
l1, _ = text_path(SANS, "One way to open, save and share EMF models,", 36, 96, 456)
l2, _ = text_path(SANS, "wherever they live.", 36, 96, 504)
foot, _ = text_path(SANS, "Persistence for Eclipse EMF  ·  XMI  ·  Vellum  ·  EMFStore  ·  CDO", 22, 96, 576)
social = (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1280 640" width="1280" height="640" role="img" aria-label="EMF Bindery: One way to open, save and share EMF models, wherever they live.">'
          f'<rect width="1280" height="640" fill="{NAVY}"/>'
          f'{mark_group("bindery", LIGHT, ORANGE_DK, "translate(96 72) scale(2.5)")}'
          f'<path fill="{LIGHT}" d="{title_d}"/>'
          f'<path fill="#C9D1DE" d="{l1}"/><path fill="#C9D1DE" d="{l2}"/>'
          f'<path fill="#8E9AB0" d="{foot}"/></svg>\n')
write("social-preview.svg", social)
print("done")
