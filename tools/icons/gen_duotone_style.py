#!/usr/bin/env python3
"""OpenManager's "Duotone" folder and file icons (fileduo_*), 3.6.2. Own design, VectorDrawable only.

Folders use classic-inspired black/graphite/silver tones on a subtle framed container with an
inner peeking sheet, sculpted front bevel, and optional directory emblems (Download, Music, Video,
Image, Document, Android) or parent-folder arrow.
Files sit on a crafted layered card (framed container + subtle accent wash + folded document sheet +
tinted medallion halo + Lucide pictogram + crisp extension badge), covering 51 file types across
30 base styles plus 23 extension-specific variants.

  python3 tools/icons/gen_duotone_style.py             # writes the drawables
  python3 tools/icons/gen_duotone_style.py --preview DIR
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_icon_styles as g  # noqa: E402
import gen_lucide_styles as L  # noqa: E402

PREFIX = "fileduo_"
WHITE = "#FFFFFF"

# Complete stroke-font glyphs for all extension pills.
EXTRA_FONT = {
    "B": [[(0, 0), (0, 6), (2.7, 6), (3.8, 4.9), (3.8, 4.0), (2.7, 3.0), (0, 3.0)],
          [(0, 0), (2.5, 0), (3.5, 0.9), (3.5, 2.1), (2.5, 3.0)]],
    "G": [[(3.8, 1.2), (2.8, 0), (1.0, 0), (0, 1.2), (0, 4.8), (1.0, 6), (3.0, 6), (4.0, 4.8),
           (4.0, 3.2), (2.2, 3.2)]],
    "I": [[(2.0, 0), (2.0, 6)], [(0.8, 0), (3.2, 0)], [(0.8, 6), (3.2, 6)]],
    "J": [[(3.4, 0), (3.4, 4.6), (2.3, 6), (0.9, 6), (0, 4.8)]],
    "N": [[(0, 6), (0, 0), (4.0, 6), (4.0, 0)]],
    "Q": [[(1.0, 0), (3.0, 0), (4.0, 1.2), (4.0, 4.8), (3.0, 6), (1.0, 6), (0, 4.8), (0, 1.2),
           (1.0, 0)], [(2.3, 4.2), (4.2, 6.2)]],
    "U": [[(0, 0), (0, 4.8), (1.0, 6), (3.0, 6), (4.0, 4.8), (4.0, 0)]],
    "V": [[(0, 0), (2.0, 6), (4.0, 0)]],
    "Y": [[(0, 0), (2.0, 3.1), (4.0, 0)], [(2.0, 3.1), (2.0, 6)]],
    "7": [[(0, 0), (4.0, 0), (1.3, 6)]],
    "+": [[(2.0, 1.2), (2.0, 4.8)], [(0.2, 3.0), (3.8, 3.0)]],
}
for ch, strokes in EXTRA_FONT.items():
    g.FONT.setdefault(ch, strokes)

# Keep base sheet labels concise while lifting dark-slate accents for dark-mode sheet readability.
BADGES = {"archive": "ZIP", "database": "DB", "image": None, "audio": None, "video": None}
COLOR_OVERRIDES = {
    "sh": "#3B82F6",
    "so": "#64748B",
    "text": "#5B7A9F",
    "generic": "#78889C",
}

# Extension-specific Duotone variants for richer visual variety in file lists.
EXTRA_TYPES = {
    "json": ("#D99B06", ["braces"], "JSON"),
    "html": ("#E55B2B", ["code-xml"], "HTML"),
    "css": ("#298DE0", ["hash"], "CSS"),
    "js": ("#CA9304", ["braces"], "JS"),
    "py": ("#1FA35D", ["terminal"], "PY"),
    "kt": ("#8356EB", ["braces"], "KT"),
    "java": ("#DB4B4B", ["code-xml"], "JAVA"),
    "cpp": ("#4A77E0", ["cpu"], "C++"),
    "rust": ("#D25624", ["cpu"], "RS"),
    "smali": ("#9E4EE8", ["binary"], "SML"),
    "md": ("#5B5EE6", ["text-align-start"], "MD"),
    "config": ("#12A898", ["sliders-horizontal"], "CFG"),
    "log": ("#74859A", ["text-align-start"], "LOG"),
    "exe": ("#0E93D8", ["layout-grid"], "EXE"),
    "iso": ("#6D7F96", ["hard-drive"], "IMG"),
    "sql": ("#0984CE", ["database"], "SQL"),
    "svg": ("#DF428E", ["image"], "SVG"),
    "key": ("#C98E04", ["badge-check"], "KEY"),
    "dict": ("#BE4366", ["book-open"], "MDX"),
    "backup": ("#697C5E", ["archive"], "BAK"),
    "7z": ("#CE6E06", ["archive"], "7Z"),
    "rar": ("#B45309", ["archive"], "RAR"),
    "tar": ("#C05D1B", ["archive"], "TAR"),
}

# Crafted folded sheet inside the container card (x: 5.0..19.0, y: 3.2..20.8).
SHEET_PATH = "M6.4,3.2 H14.4 L19.0,7.8 V19.4 A1.4,1.4 0 0 1 17.6,20.8 H6.4 A1.4,1.4 0 0 1 5.0,19.4 V4.6 A1.4,1.4 0 0 1 6.4,3.2 Z"
FOLD_PATH = "M14.4,3.2 V6.6 A1.2,1.2 0 0 0 15.6,7.8 H19.0 Z"
FOLD_SHADOW = "M14.4,7.8 H19.0 L19.0,9.0 Z"


def duo_file(icons, color, cands, badge):
    out = [
        # Subtle framed container backdrop with faint accent tint.
        g.fill(g.rrect(1.5, 1.5, 22.5, 22.5, 5.0), "@color/om_icon_duo_file_bg"),
        g.fill(g.rrect(1.5, 1.5, 22.5, 22.5, 5.0), color, 0.11),
        g.stroke(g.rrect(1.5, 1.5, 22.5, 22.5, 5.0), "@color/om_icon_duo_file_border", 0.7),
        # Layered folded document sheet.
        g.fill(SHEET_PATH, "@color/om_icon_duo_sheet_bg"),
        g.stroke(SHEET_PATH, "@color/om_icon_duo_sheet_edge", 0.55),
        g.fill(FOLD_SHADOW, "#000000", 0.14),
        g.fill(FOLD_PATH, color, 0.92),
    ]
    if badge:
        if cands:
            out.append(g.fill(g.circle(12.0, 10.5, 3.5), color, 0.16))
            glyph = L.lucide(icons, L.pick(icons, cands), color, 2.3)
            out.append(g.place(glyph, 0.34, 12.0, 10.5))
        # Crisp solid extension badge pill with white stroke typography.
        out.append(g.fill(g.rrect(5.8, 15.1, 18.2, 19.7, 1.5), color))
        text_h = 2.05 if len(badge) >= 4 else 2.45
        out += g.label(badge, 12.0, 17.4, text_h, WHITE, width=0.58)
    else:
        if cands:
            out.append(g.fill(g.circle(12.0, 11.4, 4.3), color, 0.17))
            glyph = L.lucide(icons, L.pick(icons, cands), color, 2.25)
            out.append(g.place(glyph, 0.41, 12.0, 11.4))
            out.append(g.fill(g.rrect(7.6, 17.7, 16.4, 19.0, 0.65), color, 0.88))
        else:
            # Generic document: clean detail lines instead of a blank page.
            out.append(g.fill(g.rrect(7.6, 9.2, 16.4, 10.4, 0.6), color, 0.65))
            out.append(g.fill(g.rrect(7.6, 12.0, 15.2, 13.2, 0.6), color, 0.50))
            out.append(g.fill(g.rrect(7.6, 14.8, 13.2, 16.0, 0.6), color, 0.38))
    return out


FOLDER_BACK_CARD = (
    "M4.8,5.0 H9.4 C9.9,5.0 10.3,5.2 10.6,5.5 L11.9,6.8 H19.2 A1.4,1.4 0 0 1 20.6,8.2 V17.8 "
    "A1.4,1.4 0 0 1 19.2,19.2 H4.8 A1.4,1.4 0 0 1 3.4,17.8 V6.4 A1.4,1.4 0 0 1 4.8,5.0 Z"
)
FOLDER_FRONT_CARD = (
    "M3.4,10.2 A1.5,1.5 0 0 1 4.9,8.7 H19.1 A1.5,1.5 0 0 1 20.6,10.2 V17.8 "
    "A1.5,1.5 0 0 1 19.1,19.3 H4.9 A1.5,1.5 0 0 1 3.4,17.8 Z"
)
FOLDER_EDGE_LIP = "M3.4,10.2 A1.5,1.5 0 0 1 4.9,8.7 H19.1 A1.5,1.5 0 0 1 20.6,10.2 V10.75 H3.4 Z"


def duo_folder(icons, arrow=False, emblem=None):
    out = [
        # Subtle framed container + classic black/grey folder layers + inner peeking sheet.
        g.fill(g.rrect(1.5, 1.5, 22.5, 22.5, 5.0), "@color/om_icon_duo_folder_bg"),
        g.stroke(g.rrect(1.5, 1.5, 22.5, 22.5, 5.0), "@color/om_icon_duo_folder_border", 0.7),
        g.fill(FOLDER_BACK_CARD, "@color/om_icon_duo_folder_back"),
        g.fill(g.rrect(5.2, 7.5, 18.8, 11.2, 0.7), "@color/om_icon_duo_folder_sheet"),
        g.fill(FOLDER_FRONT_CARD, "@color/om_icon_duo_folder_front"),
        g.fill(FOLDER_EDGE_LIP, "@color/om_icon_duo_folder_edge"),
    ]
    if arrow:
        out.append(g.place(L.lucide(icons, L.pick(icons, L.FOLDER_GLYPH), "@color/om_icon_duo_folder_glyph", 2.7),
                           0.36, 12.0, 14.3))
    elif emblem == "android":
        out.append(g.place([g.fill(g.ANDROID_HEAD, "@color/om_icon_duo_folder_glyph")], 0.45, 12.0, 14.9))
    elif emblem:
        lucide_cands = {
            "download": ["download"],
            "music": ["audio-lines", "headphones"],
            "video": ["film", "clapperboard"],
            "image": ["image"],
            "document": ["text-align-start"],
        }[emblem]
        out.append(g.place(L.lucide(icons, L.pick(icons, lucide_cands), "@color/om_icon_duo_folder_glyph", 2.5),
                           0.34, 12.0, 14.3))
    else:
        # Subtle sculpted pocket groove detail.
        out.append(g.fill(g.rrect(8.6, 13.5, 15.4, 14.5, 0.5), "@color/om_icon_duo_folder_detail", 0.85))
    return out


def build():
    icons = L.load()
    files = {}
    for name, (color, cands, badge) in L.TYPES.items():
        eff_color = COLOR_OVERRIDES.get(name, color)
        files["%s%s_icon" % (PREFIX, name)] = duo_file(icons, eff_color, cands, BADGES.get(name, badge))
    for ext_name, (color, cands, badge) in EXTRA_TYPES.items():
        files["%s%s_icon" % (PREFIX, ext_name)] = duo_file(icons, color, cands, badge)
    files[PREFIX + "directory_icon"] = duo_folder(icons)
    files[PREFIX + "parent_directory_icon"] = duo_folder(icons, arrow=True)
    for folder_kind in ("download", "music", "video", "image", "document", "android"):
        files["%sfolder_%s_icon" % (PREFIX, folder_kind)] = duo_folder(icons, emblem=folder_kind)
    return files


# Launcher icon aligned with the charcoal/graphite & silver Duotone folder design (108dp adaptive).
FOLDER_BACK_PATH = ("M4,4 H9.2 A1.2,1.2 0 0 1 10.05,4.35 L11.7,6 H20 A2,2 0 0 1 22,8 V18 A2,2 0 0 1 20,20 H4 "
                    "A2,2 0 0 1 2,18 V6 A2,2 0 0 1 4,4 Z")
FOLDER_FRONT_PATH = "M2,9.6 A1.6,1.6 0 0 1 3.6,8 H20.4 A1.6,1.6 0 0 1 22,9.6 V18 A2,2 0 0 1 20,20 H4 A2,2 0 0 1 2,18 Z"
PANES = ("M7.6,12 H11 A0.6,0.6 0 0 1 11.6,12.6 V16.9 A0.6,0.6 0 0 1 11,17.5 H7.6 A0.6,0.6 0 0 1 7,16.9 V12.6 "
         "A0.6,0.6 0 0 1 7.6,12 Z M13,12 H16.4 A0.6,0.6 0 0 1 17,12.6 V16.9 A0.6,0.6 0 0 1 16.4,17.5 H13 "
         "A0.6,0.6 0 0 1 12.4,16.9 V12.6 A0.6,0.6 0 0 1 13,12 Z")
TILE_DARK = "#181B22"
TILE_LIGHT = "#272C36"
LAUNCHER_HEADER = ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Generated by tools/icons/gen_duotone_style.py '
                   '(own design): edit the generator, not this file. -->\n')


def vector(body, size="108dp"):
    return (LAUNCHER_HEADER + '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="%s"\n    android:height="%s"\n    android:viewportWidth="108"\n'
            '    android:viewportHeight="108">\n%s</vector>\n' % (size, size, body))


def path(d, color, alpha=None, even_odd=False):
    extra = (' android:fillAlpha="%s"' % alpha if alpha else "") + (' android:fillType="evenOdd"' if even_odd else "")
    return '        <path android:fillColor="%s"%s android:pathData="%s" />\n' % (color, extra, d)


def folder_group(inner):
    return ('    <group android:scaleX="2.5" android:scaleY="2.5" android:translateX="24" '
            'android:translateY="24">\n%s    </group>\n' % inner)


def launcher_files():
    tile = path("M0,0 H108 V108 H0 Z", TILE_DARK) + path("M0,0 H108 L0,108 Z", TILE_LIGHT)
    art = folder_group(path(FOLDER_BACK_PATH, "#8E97A6") + path(FOLDER_FRONT_PATH, "#F1F5F9")
                       + path(PANES, TILE_LIGHT))
    mono = folder_group(path(FOLDER_BACK_PATH, WHITE, "0.55") + path(FOLDER_FRONT_PATH + " " + PANES, WHITE,
                                                                    even_odd=True))
    legacy_tile = ("M26,6 H82 A20,20 0 0 1 102,26 V82 A20,20 0 0 1 82,102 H26 A20,20 0 0 1 6,82 V26 "
                   "A20,20 0 0 1 26,6 Z")
    legacy = (path(legacy_tile, TILE_DARK) + path("M26,6 H82 A20,20 0 0 1 99.3,16 L16,99.3 A20,20 0 0 1 6,82 "
                                                   "V26 A20,20 0 0 1 26,6 Z", TILE_LIGHT) + art)
    adaptive = ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Generated by tools/icons/gen_duotone_style.py: edit '
                'the generator, not this file. -->\n<adaptive-icon xmlns:android='
                '"http://schemas.android.com/apk/res/android">\n'
                '    <background android:drawable="@drawable/launcher_duo_background" />\n'
                '    <foreground android:drawable="@drawable/launcher_duo_foreground" />\n'
                '    <monochrome android:drawable="@drawable/launcher_duo_monochrome" />\n</adaptive-icon>\n')
    return {
        "drawable/launcher_duo_background.xml": vector("    <group>\n" + tile + "    </group>\n"),
        "drawable/launcher_duo_foreground.xml": vector(art),
        "drawable/launcher_duo_monochrome.xml": vector(mono),
        "mipmap/launcher_icon_duo.xml": vector("    <group>\n" + legacy + "    </group>\n", "48dp"),
        "drawable/launcher_duo_preview.xml": vector("    <group>\n" + legacy + "    </group>\n", "48dp"),
        "mipmap-anydpi-v26/launcher_icon_duo.xml": adaptive,
    }


HEADER = '<!-- Generated by tools/icons/gen_icon_styles.py: edit the generator, not this file. -->'

PREVIEW_COLORS = {
    "light": {
        "@color/om_icon_duo_folder_bg": "#E5E9F0",
        "@color/om_icon_duo_folder_border": "#CBD3DF",
        "@color/om_icon_duo_folder_back": "#4B5563",
        "@color/om_icon_duo_folder_sheet": "#FFFFFF",
        "@color/om_icon_duo_folder_front": "#262B33",
        "@color/om_icon_duo_folder_edge": "#3E4652",
        "@color/om_icon_duo_folder_detail": "#64748B",
        "@color/om_icon_duo_folder_glyph": "#F1F5F9",
        "@color/om_icon_duo_file_bg": "#ECEFF4",
        "@color/om_icon_duo_file_border": "#CFD6E1",
        "@color/om_icon_duo_sheet_bg": "#FFFFFF",
        "@color/om_icon_duo_sheet_edge": "#D5DCE6",
    },
    "dark": {
        "@color/om_icon_duo_folder_bg": "#17191E",
        "@color/om_icon_duo_folder_border": "#2E333D",
        "@color/om_icon_duo_folder_back": "#525A66",
        "@color/om_icon_duo_folder_sheet": "#8D96A4",
        "@color/om_icon_duo_folder_front": "#D6DBE3",
        "@color/om_icon_duo_folder_edge": "#EEF1F6",
        "@color/om_icon_duo_folder_detail": "#9BA4B2",
        "@color/om_icon_duo_folder_glyph": "#1A1D24",
        "@color/om_icon_duo_file_bg": "#191C22",
        "@color/om_icon_duo_file_border": "#2D323C",
        "@color/om_icon_duo_sheet_bg": "#232730",
        "@color/om_icon_duo_sheet_edge": "#343A47",
    },
}


def write(name, shapes):
    xml = g.android_xml(shapes, flat=True).replace(
        HEADER, '<!-- Generated by tools/icons/gen_duotone_style.py (own design; pictograms from Lucide, '
                'ISC, tools/icons/lucide/LICENSE): edit the generator, not this file. -->')
    with open(os.path.join(g.RES, "drawable", name + ".xml"), "w") as out:
        out.write(xml)


def main():
    files = build()
    for name, shapes in files.items():
        write(name, shapes)
    for rel, xml in launcher_files().items():
        os.makedirs(os.path.dirname(os.path.join(g.RES, rel)), exist_ok=True)
        with open(os.path.join(g.RES, rel), "w") as out:
            out.write(xml)
    print("wrote %d duotone icons and the launcher icon" % len(files))
    if "--preview" in sys.argv:
        outdir = sys.argv[sys.argv.index("--preview") + 1]
        os.makedirs(outdir, exist_ok=True)
        for theme, bg in (("dark", "#121212"), ("light", "#FAFAFA")):
            g.THEME_COLORS[theme].update(PREVIEW_COLORS[theme])
            size, pad, cols = 64, 20, 10
            parts, defs, counter = [], [], [0]
            names = sorted(files)
            for i, n in enumerate(names):
                parts.append('<svg x="%d" y="%d" width="%d" height="%d" viewBox="0 0 24 24">%s</svg>' % (
                    pad + (i % cols) * (size + pad), pad + (i // cols) * (size + pad), size, size,
                    g.svg_body(files[n], theme, defs, counter)))
            height = pad + ((len(names) + cols - 1) // cols) * (size + pad)
            width = cols * (size + pad) + pad
            with open(os.path.join(outdir, "duotone_%s.svg" % theme), "w") as out:
                out.write('<svg xmlns="http://www.w3.org/2000/svg" width="%d" height="%d"><defs>%s</defs>'
                          '<rect width="100%%" height="100%%" fill="%s"/>%s</svg>'
                          % (width, height, "".join(defs), bg, "".join(parts)))
        print("previews in", outdir)


if __name__ == "__main__":
    main()
