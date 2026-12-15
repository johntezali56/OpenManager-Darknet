#!/usr/bin/env python3
"""OpenManager's redesigned "Simple" app icon pack (uisimple_*), 3.6.2.

Background-free (no tile / no fake-3D box) crafted duotone vector objects aligned with the
new charcoal/silver Duotone aesthetic. Uses theme-adaptive color resources (Light + Dark/AMOLED)
and selective vivid accents. Pure flat VectorDrawable (no gradients) for minSdk 23 compatibility.

  python3 tools/icons/gen_simple_ui_icons.py
  python3 tools/icons/gen_simple_ui_icons.py --preview DIR
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_icon_styles as g  # noqa: E402

PRIMARY = "@color/om_ui_simple_primary"
SECONDARY = "@color/om_ui_simple_secondary"
SURFACE = "@color/om_ui_simple_surface"
DETAIL = "@color/om_ui_simple_detail"
BAR_FG = "@color/om_ui_simple_bar_fg"
BAR_MUTED = "@color/om_ui_simple_bar_muted"

EMERALD = "#22C55E"
MINT = "#34D399"
BLUE = "#3B82F6"
CYAN = "#0EA5E9"
TEAL = "#14B8A6"
AMBER = "#F59E0B"
CORAL = "#EF4444"
ROSE = "#F43F5E"


def stroke_fill(d, fill_c, stroke_c, sw=1.2, fill_alpha=1.0):
    s = {"d": d, "fill": fill_c, "stroke": stroke_c, "sw": sw, "alpha": fill_alpha}
    return s


def build():
    icons = {}

    # 1. Terminal (Hero icon): background-free console window with traffic dots & crisp >_ prompt.
    icons["uisimple_terminal"] = [
        stroke_fill(g.rrect(2.2, 4.0, 21.8, 20.0, 2.5), "#141922", PRIMARY, 1.25),
        g.fill("M2.2,6.5 A2.5,2.5 0 0 1 4.7,4.0 H19.3 A2.5,2.5 0 0 1 21.8,6.5 V8.2 H2.2 Z", "#232A36"),
        g.stroke("M2.2,6.5 A2.5,2.5 0 0 1 4.7,4.0 H19.3 A2.5,2.5 0 0 1 21.8,6.5 V8.2 H2.2 Z", PRIMARY, 1.1),
        g.fill(g.circle(4.8, 6.1, 0.72), CORAL),
        g.fill(g.circle(7.0, 6.1, 0.72), AMBER),
        g.fill(g.circle(9.2, 6.1, 0.72), EMERALD),
        g.fill(g.rrect(12.2, 5.55, 19.2, 6.65, 0.55), "#64748B", 0.65),
        g.stroke(g.poly([(5.6, 11.2), (9.3, 14.0), (5.6, 16.8)], False), MINT, 1.9),
        g.fill(g.rrect(10.8, 15.6, 16.4, 17.3, 0.6), MINT),
        g.fill(g.rrect(11.4, 11.3, 18.2, 12.5, 0.5), "#64748B", 0.65),
    ]

    # 2. Root: sleek phone chassis with # superuser symbol inside screen.
    icons["uisimple_root"] = [
        stroke_fill(g.rrect(6.0, 2.2, 18.0, 21.8, 2.3), SURFACE, PRIMARY, 1.25),
        stroke_fill(g.rrect(7.5, 4.4, 16.5, 17.8, 0.9), "#161B24", SECONDARY, 0.7),
        g.fill(g.rrect(10.4, 3.0, 13.6, 3.6, 0.3), SECONDARY),
        g.fill(g.rrect(10.1, 19.2, 13.9, 20.1, 0.45), SECONDARY),
        g.stroke(g.poly([(10.8, 8.2), (10.1, 14.0)], False), ROSE, 1.35),
        g.stroke(g.poly([(13.9, 8.2), (13.2, 14.0)], False), ROSE, 1.35),
        g.stroke(g.poly([(9.0, 10.1), (15.0, 10.1)], False), ROSE, 1.35),
        g.stroke(g.poly([(8.8, 12.1), (14.8, 12.1)], False), ROSE, 1.35),
    ]

    # 3. Internal storage: sculpted microSD card with 3 metallic pins & label box.
    sd_body = "M8.8,2.4 H17.4 A1.6,1.6 0 0 1 19.0,4.0 V20.0 A1.6,1.6 0 0 1 17.4,21.6 H6.6 A1.6,1.6 0 0 1 5.0,20.0 V6.2 Z"
    icons["uisimple_internal"] = [
        stroke_fill(sd_body, SURFACE, PRIMARY, 1.25),
        g.fill(g.rrect(8.6, 4.4, 10.0, 8.6, 0.4), BLUE),
        g.fill(g.rrect(11.3, 4.4, 12.7, 8.6, 0.4), BLUE),
        g.fill(g.rrect(14.0, 4.4, 15.4, 8.6, 0.4), BLUE),
        stroke_fill(g.rrect(7.1, 11.4, 16.9, 19.3, 1.0), DETAIL, SECONDARY, 0.8),
        g.fill(g.rrect(8.8, 13.5, 15.2, 14.7, 0.5), BLUE),
        g.fill(g.rrect(8.8, 16.0, 13.4, 17.2, 0.5), SECONDARY),
    ]

    # 4. Downloads: sculpted dock tray + vivid emerald arrow.
    tray = "M2.8,13.6 H7.5 L9.3,16.0 H14.7 L16.5,13.6 H21.2 V18.8 A2.0,2.0 0 0 1 19.2,20.8 H4.8 A2.0,2.0 0 0 1 2.8,18.8 Z"
    arrow = "M10.1,3.0 H13.9 V9.0 H17.2 L12.0,14.8 L6.8,9.0 H10.1 Z"
    icons["uisimple_downloads"] = [
        stroke_fill(tray, SURFACE, PRIMARY, 1.25),
        g.fill(g.rrect(8.6, 17.7, 15.4, 18.7, 0.5), SECONDARY, 0.75),
        stroke_fill(arrow, EMERALD, "#16A34A", 0.9),
    ]

    # 5. Android/data: miniature crafted charcoal/silver folder with Android head emblem.
    folder_back = "M3.8,4.6 H9.0 C9.5,4.6 9.9,4.8 10.2,5.1 L11.6,6.5 H20.2 A1.5,1.5 0 0 1 21.7,8.0 V18.3 A1.5,1.5 0 0 1 20.2,19.8 H3.8 A1.5,1.5 0 0 1 2.3,18.3 V6.1 A1.5,1.5 0 0 1 3.8,4.6 Z"
    folder_front = "M2.3,9.6 A1.4,1.4 0 0 1 3.7,8.2 H20.3 A1.4,1.4 0 0 1 21.7,9.6 V18.3 A1.5,1.5 0 0 1 20.2,19.8 H3.8 A1.5,1.5 0 0 1 2.3,18.3 Z"
    icons["uisimple_androiddata"] = [
        g.fill(folder_back, SECONDARY),
        g.fill(g.rrect(4.4, 6.8, 19.6, 9.8, 0.6), DETAIL),
        stroke_fill(folder_front, SURFACE, PRIMARY, 1.2),
        g.fill("M7.8,16.8 A4.2,3.9 0 0 1 16.2,16.8 Z", EMERALD),
        g.stroke(g.poly([(9.5, 13.7), (8.6, 12.3)], False), EMERALD, 1.0),
        g.stroke(g.poly([(14.5, 13.7), (15.4, 12.3)], False), EMERALD, 1.0),
        g.fill(g.circle(10.3, 15.3, 0.55), "#141922"),
        g.fill(g.circle(13.7, 15.3, 0.55), "#141922"),
    ]

    # 6. Add storage: crafted mini folder + blue circular '+' badge.
    icons["uisimple_addstorage"] = [
        g.fill(folder_back, SECONDARY),
        g.fill(g.rrect(4.4, 6.8, 19.6, 9.8, 0.6), DETAIL),
        stroke_fill(folder_front, SURFACE, PRIMARY, 1.2),
        g.fill(g.circle(16.6, 15.6, 4.6), BLUE),
        g.stroke(g.poly([(16.6, 13.4), (16.6, 17.8)], False), "#FFFFFF", 1.5),
        g.stroke(g.poly([(14.4, 15.6), (18.8, 15.6)], False), "#FFFFFF", 1.5),
    ]

    # 7. Apktool: Android robot head + sculpted body with <> tool brackets.
    icons["uisimple_apktool"] = [
        g.stroke(g.poly([(8.3, 5.8), (6.7, 3.4)], False), EMERALD, 1.3),
        g.stroke(g.poly([(15.7, 5.8), (17.3, 3.4)], False), EMERALD, 1.3),
        g.fill("M5.2,13.2 A6.8,6.2 0 0 1 18.8,13.2 Z", EMERALD),
        g.fill(g.circle(9.4, 10.3, 0.9), "#141922"),
        g.fill(g.circle(14.6, 10.3, 0.9), "#141922"),
        stroke_fill(g.rrect(5.2, 14.4, 18.8, 21.4, 2.0), SURFACE, PRIMARY, 1.2),
        g.stroke("M9.8,16.5 L8.1,17.9 L9.8,19.3", EMERALD, 1.3),
        g.stroke("M14.2,16.5 L15.9,17.9 L14.2,19.3", EMERALD, 1.3),
        g.fill(g.rrect(11.3, 16.9, 12.7, 18.9, 0.4), BLUE),
    ]

    # 8. Installed apps: 2x2 crafted rounded tiles (graphite + vivid blue accent tile).
    icons["uisimple_installedapps"] = [
        stroke_fill(g.rrect(3.2, 3.2, 10.8, 10.8, 2.2), SURFACE, PRIMARY, 1.2),
        g.fill(g.rrect(13.2, 3.2, 20.8, 10.8, 2.2), BLUE),
        stroke_fill(g.rrect(3.2, 13.2, 10.8, 20.8, 2.2), SURFACE, PRIMARY, 1.2),
        stroke_fill(g.rrect(13.2, 13.2, 20.8, 20.8, 2.2), SURFACE, PRIMARY, 1.2),
        g.fill(g.circle(7.0, 7.0, 1.1), SECONDARY),
        g.fill(g.circle(17.0, 7.0, 1.2), "#FFFFFF"),
        g.fill(g.circle(7.0, 17.0, 1.1), SECONDARY),
        g.fill(g.circle(17.0, 17.0, 1.1), SECONDARY),
    ]

    # 9. Running apps: processor chip with pins & live teal triangle core.
    icons["uisimple_runningapps"] = [
        g.stroke("M8.6,2.6 V5.2 M12.0,2.6 V5.2 M15.4,2.6 V5.2 M8.6,18.8 V21.4 M12.0,18.8 V21.4 M15.4,18.8 V21.4 "
                 "M2.6,8.6 H5.2 M2.6,12.0 H5.2 M2.6,15.4 H5.2 M18.8,8.6 H21.4 M18.8,12.0 H21.4 M18.8,15.4 H21.4",
                 SECONDARY, 1.35),
        stroke_fill(g.rrect(5.0, 5.0, 19.0, 19.0, 2.4), SURFACE, PRIMARY, 1.25),
        g.fill(g.rrect(7.6, 7.6, 16.4, 16.4, 1.2), TEAL, 0.22),
        g.fill("M10.2,8.8 L15.6,12.0 L10.2,15.2 Z", TEAL),
    ]

    # 10. Text editor: folded sheet with amber corner & blue stylus.
    sheet = "M5.4,2.8 H13.6 L17.6,6.8 V19.6 A1.4,1.4 0 0 1 16.2,21.0 H5.4 A1.4,1.4 0 0 1 4.0,19.6 V4.2 A1.4,1.4 0 0 1 5.4,2.8 Z"
    fold = "M13.6,2.8 V5.6 A1.2,1.2 0 0 0 14.8,6.8 H17.6 Z"
    icons["uisimple_texteditor"] = [
        stroke_fill(sheet, SURFACE, PRIMARY, 1.2),
        g.fill(fold, AMBER),
        g.fill(g.rrect(6.6, 9.6, 14.4, 10.9, 0.5), SECONDARY),
        g.fill(g.rrect(6.6, 12.6, 13.6, 13.9, 0.5), SECONDARY),
        g.fill(g.rrect(6.6, 15.6, 10.6, 16.9, 0.5), SECONDARY, 0.75),
        g.fill("M19.2,9.2 L21.4,11.4 L14.4,18.4 L11.4,19.3 L12.3,16.3 Z", BLUE),
        g.fill("M18.2,10.2 L20.4,12.4 L19.2,13.6 L17.0,11.4 Z", AMBER),
    ]

    # 11. Connections: stacked server blades + cyan hub bus.
    icons["uisimple_connections"] = [
        stroke_fill(g.rrect(3.4, 3.6, 20.6, 9.4, 1.6), SURFACE, PRIMARY, 1.2),
        stroke_fill(g.rrect(3.4, 11.2, 20.6, 17.0, 1.6), SURFACE, PRIMARY, 1.2),
        g.fill(g.circle(6.4, 6.5, 0.9), EMERALD),
        g.fill(g.rrect(8.8, 5.9, 17.6, 7.1, 0.55), SECONDARY),
        g.fill(g.circle(6.4, 14.1, 0.9), CYAN),
        g.fill(g.rrect(8.8, 13.5, 17.6, 14.7, 0.55), SECONDARY),
        g.stroke("M12.0,17.0 V20.3 M5.6,20.3 H18.4", CYAN, 1.45),
        g.fill(g.circle(12.0, 20.3, 1.45), CYAN),
    ]

    # 12. Recycle bin: sculpted lid & tapered bin with crisp coral ribs.
    basket = "M6.0,7.6 H18.0 L16.8,19.8 A1.6,1.6 0 0 1 15.2,21.4 H8.8 A1.6,1.6 0 0 1 7.2,19.8 Z"
    icons["uisimple_recyclebin"] = [
        g.stroke(g.rrect(9.4, 2.4, 14.6, 4.8, 0.9), PRIMARY, 1.25),
        stroke_fill(basket, SURFACE, PRIMARY, 1.25),
        stroke_fill(g.rrect(3.8, 4.8, 20.2, 7.5, 1.2), SECONDARY, PRIMARY, 1.15),
        g.stroke(g.poly([(9.5, 10.6), (9.9, 18.4)], False), CORAL, 1.3),
        g.stroke(g.poly([(12.0, 10.6), (12.0, 18.4)], False), CORAL, 1.3),
        g.stroke(g.poly([(14.5, 10.6), (14.1, 18.4)], False), CORAL, 1.3),
    ]

    # 13–17. Bottom bar navigation icons (28dp): crisp background-free duotone objects.
    icons["uisimple_bar_back"] = [
        g.stroke("M18.2,7.8 L14.0,12.0 L18.2,16.2", BLUE, 1.9),
        g.stroke("M14.4,5.2 L7.6,12.0 L14.4,18.8", BAR_FG, 2.35),
    ]
    icons["uisimple_bar_forward"] = [
        g.stroke("M5.8,7.8 L10.0,12.0 L5.8,16.2", BLUE, 1.9),
        g.stroke("M9.6,5.2 L16.4,12.0 L9.6,18.8", BAR_FG, 2.35),
    ]
    icons["uisimple_bar_add"] = [
        g.stroke("M12.0,4.8 V19.2", BAR_FG, 2.5),
        g.stroke("M4.8,12.0 H19.2", EMERALD, 2.5),
    ]
    icons["uisimple_bar_swap"] = [
        g.stroke("M4.5,8.2 H19.0 L15.3,4.6", BLUE, 2.1),
        g.stroke("M19.5,15.8 H5.0 L8.7,19.4", BAR_FG, 2.1),
    ]
    home_body = "M4.2,11.0 L12.0,4.2 L19.8,11.0 V19.2 A1.4,1.4 0 0 1 18.4,20.6 H5.6 A1.4,1.4 0 0 1 4.2,19.2 Z"
    icons["uisimple_bar_home"] = [
        stroke_fill(home_body, SURFACE, BAR_FG, 1.65),
        g.stroke("M2.8,11.4 L12.0,3.4 L21.2,11.4", AMBER, 2.1),
        g.fill(g.rrect(9.9, 14.4, 14.1, 20.6, 1.0), AMBER),
    ]

    return icons


HEADER = '<!-- Generated by tools/icons/gen_icon_styles.py: edit the generator, not this file. -->'

PREVIEW_COLORS = {
    "light": {
        PRIMARY: "#2B313C", SECONDARY: "#64748B", SURFACE: "#E2E8F0",
        DETAIL: "#FFFFFF", BAR_FG: "#262B33", BAR_MUTED: "#94A3B8",
    },
    "dark": {
        PRIMARY: "#D8DEE9", SECONDARY: "#6B7280", SURFACE: "#1E222B",
        DETAIL: "#181B22", BAR_FG: "#E5E9F0", BAR_MUTED: "#6E788A",
    },
}


def android_xml_custom(shapes, size="24dp"):
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        '<!-- Generated by tools/icons/gen_simple_ui_icons.py: edit the generator, not this file. -->',
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
        '    android:width="%s"' % size,
        '    android:height="%s"' % size,
        '    android:viewportWidth="24"',
        '    android:viewportHeight="24">',
    ]
    g.emit(shapes, lines, 1, flat=True)
    lines.append("</vector>")
    return "\n".join(lines) + "\n"


def main():
    icons = build()
    out_dir = os.path.join(g.RES, "drawable")
    os.makedirs(out_dir, exist_ok=True)
    for name, shapes in icons.items():
        size = "28dp" if "_bar_" in name else "24dp"
        with open(os.path.join(out_dir, name + ".xml"), "w") as out:
            out.write(android_xml_custom(shapes, size=size))
    print("wrote %d simple UI icons" % len(icons))
    if "--preview" in sys.argv:
        outdir = sys.argv[sys.argv.index("--preview") + 1]
        os.makedirs(outdir, exist_ok=True)
        for theme, bg in (("dark", "#121212"), ("light", "#FAFAFA")):
            g.THEME_COLORS[theme].update(PREVIEW_COLORS[theme])
            size, pad, cols = 64, 20, 9
            parts, defs, counter = [], [], [0]
            names = sorted(icons)
            for i, n in enumerate(names):
                parts.append('<svg x="%d" y="%d" width="%d" height="%d" viewBox="0 0 24 24">%s</svg>' % (
                    pad + (i % cols) * (size + pad), pad + (i // cols) * (size + pad), size, size,
                    g.svg_body(icons[n], theme, defs, counter)))
            height = pad + ((len(names) + cols - 1) // cols) * (size + pad)
            width = cols * (size + pad) + pad
            with open(os.path.join(outdir, "simple_ui_%s.svg" % theme), "w") as out:
                out.write('<svg xmlns="http://www.w3.org/2000/svg" width="%d" height="%d"><defs>%s</defs>'
                          '<rect width="100%%" height="100%%" fill="%s"/>%s</svg>'
                          % (width, height, "".join(defs), bg, "".join(parts)))
        print("previews in", outdir)


if __name__ == "__main__":
    main()
