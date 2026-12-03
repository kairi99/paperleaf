# SPDX-License-Identifier: GPL-3.0-or-later
"""The 20 generated tuning pages for the Word layout test (used by make_test_pages.py --mode layout).

Pages are 1240x1754 RGB, straight (no photo, so "corners" is null). Every text block, picture and table is drawn on
its own transparent layer; its truth box is the tight box of what was really drawn on that layer. Text inside
pictures and tables gets no box of its own. Pictures are drawn in code (no photos, no real logos, original text).
The page mix is fixed in PAGES below and was set before the layout model was ever run on anything.
Same Pillow + same fonts + same seed = identical files.
"""
import json
import math
import random
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont, ImageOps

W, H = 1240, 1754
NOISE = 1  # grey levels, the same on all three channels (keeps the PNGs small: all 20 together are under 25 MB)
BLUR = (0.5, 0.9)
LIGHT_MAX = 0.10
GAP = 26

EN = [
    "The harbour wakes slowly. Before the first boat leaves, the water is flat and grey, and the only sound is a rope creaking against an iron ring. By seven the baker has opened her shutters and the smell of warm bread drifts along the quay.",
    "Most of the nets are mended by hand in the winter months. Each knot is checked twice, because a weak knot costs a whole morning's catch, and nobody at the cooperative likes to explain that to the neighbours.",
    "A small tide table hangs beside the door of the old signal house. It was printed locally, and every year someone corrects the figures in pencil after comparing them with what the sea actually did.",
    "Visitors often ask why the lamps along the pier are painted green. The answer is mostly practical: green paint lasted longer in the salt air than any red the town could buy, and by now nobody wants to change it.",
    "Volunteers meet on the first Saturday of each month to sort donated books. The best ones go on the shelves by the window, the damaged ones are repaired with tape and patience, and the rest are sold by the kilo.",
    "Our records show that rainfall was above average in three of the last five springs. The orchard committee has therefore moved the planting day two weeks later and bought extra drainage pipe for the lower rows.",
    "To reset the timer, hold the left button for five seconds until the display blinks twice. If it keeps blinking, remove the battery for a minute and try again before calling the workshop.",
    "The committee thanks everyone who helped carry chairs, wash cups and stack tables after the autumn fair. Next year's date will be announced in the spring newsletter, together with a request for more volunteers.",
    "Soup of the day changes with whatever arrives from the farm. Ask the kitchen about allergies, and please tell us if you would like your bread without seeds.",
    "A good map shows less than you expect. It leaves out the fences, the puddles and the dog behind the gate, and trusts you to notice them yourself.",
]
ES = [
    "El mercado abre a las ocho, pero los primeros puestos ya están listos mucho antes. Se oyen las cajas de fruta, las ruedas del carrito y a alguien que prueba una vieja balanza para comprobar que sigue siendo justa.",
    "En invierno la biblioteca del barrio organiza tardes de lectura en voz alta. Los niños eligen el libro, los mayores traen el café y nadie mira el reloj hasta que se apagan las luces del pasillo.",
    "Para preparar la salsa, calienta el aceite a fuego suave y añade el ajo picado sin dejar que se dore. Después incorpora los tomates, una pizca de sal y un poco de azúcar si están demasiado ácidos.",
    "La cooperativa agradece a todas las personas que ayudaron con la limpieza del río. Gracias a ese trabajo se recogieron más de cuarenta bolsas de basura y hasta una bicicleta oxidada que nadie reclamó.",
    "El horario del taller cambiará durante el verano. Abriremos por las mañanas y cerraremos al mediodía, cuando el calor hace imposible trabajar con el metal sin quemarse las manos.",
    "Una buena conversación se parece a una sopa lenta: necesita tiempo, algo de paciencia y alguien que se acuerde de remover de vez en cuando para que nada se pegue al fondo.",
    "Los cuadernos de campo de mi abuelo están llenos de dibujos de pájaros, notas sobre el viento y listas de compras que siempre terminaban con la palabra pan.",
    "Si el aparato no se enciende, comprueba primero el cable y el enchufe. Si sigue sin funcionar, pulsa el botón pequeño durante diez segundos y vuelve a intentarlo antes de llevarlo a reparar.",
]


class PageError(Exception):
    pass


_fonts = {}
_glyph_ok = set()


def get_font(gen, family, variant, weight, size):
    key = (family, variant, weight, size)
    if key not in _fonts:
        _fonts[key] = ImageFont.truetype(gen.FONTS[(family, variant, weight)][0], size, layout_engine=ImageFont.Layout.BASIC)
    return _fonts[key]


class Page:
    """The canvas plus the truth: boxes come from what each layer really drew."""

    def __init__(self, gen, style, rng):
        self.gen, self.style, self.rng, self.lang = gen, style, rng, style["lang"]
        self.paper = tuple(rng.randint(238, 250) for _ in range(3))
        self.ink = rng.randint(25, 55)
        self.img = Image.new("RGBA", (W, H), self.paper + (255,))
        self.pictures, self.tables, self.text, self.kinds = [], [], [], set()

    def font(self, weight="regular", size=None):
        s = self.style
        return get_font(self.gen, s["family"], s["variant"], weight, size or s["body"])

    def glyphs(self, font, text):
        """Stop if the font cannot draw a character of `text` (it would draw its missing-glyph box)."""
        todo = {c for c in text if c != " " and (font.path, font.size, c) not in _glyph_ok}
        bad = self.gen.glyph_problems(font, "".join(todo)) if todo else []
        _glyph_ok.update((font.path, font.size, c) for c in todo if c not in bad)
        if bad:
            raise PageError(f"characters missing in the font: {bad}")

    def put(self, layer, x, y, bucket, words=None):
        bb = layer.getchannel("A").getbbox()
        if bb is None:
            raise PageError("empty layer")
        self.img.alpha_composite(layer, (x, y))
        box = [x + bb[0], y + bb[1], x + bb[2], y + bb[3]]
        if bucket == "text":
            self.text.append({"box": box, "words": words})
        else:
            getattr(self, bucket).append(box)
        return box

    def text_layer(self, text, font, width, align="left", weight_ink=None):
        self.glyphs(font, text)
        lines = self.gen.wrap(font, text, width)
        pitch = round(font.size * 1.4)
        layer = Image.new("RGBA", (width, pitch * len(lines) + font.size), (0, 0, 0, 0))
        d, ink = ImageDraw.Draw(layer), (weight_ink or self.ink,) * 3 + (255,)
        for i, line in enumerate(lines):
            x = {"left": 0, "center": (width - font.getlength(line)) / 2, "right": width - font.getlength(line)}[align]
            d.text((round(x), pitch * i + font.size), line, fill=ink, font=font, anchor="ls")
        words = sum(len(line.split()) for line in lines)
        if words != len(text.split()):
            raise PageError("words drawn differ from the text")
        return layer, words


class Doc:
    """Vertical flow inside the column x0..x1; sub-documents share the page."""

    def __init__(self, page, x0, x1, y):
        self.page, self.x0, self.x1, self.y = page, x0, x1, y

    def sub(self, x0, x1):
        return Doc(self.page, x0, x1, self.y)

    def block(self, text, font, align="left", x0=None, x1=None, y=None, ink=None):
        x0 = self.x0 if x0 is None else x0
        x1 = self.x1 if x1 is None else x1
        layer, words = self.page.text_layer(text, font, x1 - x0, align, ink)
        return self.page.put(layer, x0, self.y if y is None else y, "text", words)

    def gap(self, n):
        self.y += n

    def h(self, text, size=44, align="left"):
        box = self.block(text, self.page.font("bold", size), align)
        self.page.kinds.add("heading")
        self.y = box[3] + GAP

    def p(self, text, size=None):
        self.y = self.block(text, self.page.font(size=size), "left")[3] + GAP

    def small(self, text, align="left"):
        self.y = self.block(text, self.page.font(size=22), align)[3] + GAP

    def picture(self, kind, w, h, align="left", x=None, y=None):
        """Draw a picture at the left, centre or right of the column (or at x, y); returns its box."""
        layer = DRAW[kind](self.page, w, h)
        x = x if x is not None else {"left": self.x0, "center": (self.x0 + self.x1 - w) // 2, "right": self.x1 - w}[align]
        box = self.page.put(layer, x, self.y if y is None else y, "pictures")
        self.page.kinds.add(kind)
        return box

    def pic(self, kind, w, h, caption=None, align="left"):
        box = self.picture(kind, w, h, align)
        self.y = box[3] + 12
        if caption:
            self.y = self.block(caption, self.page.font(size=22), "center", box[0], box[2])[3] + 12
            self.page.kinds.add("caption")
        self.y += GAP - 12

    def prow(self, items):
        """Pictures in a row with their captions below; items are (kind, w, h, caption)."""
        total = sum(i[1] for i in items)
        gap = (self.x1 - self.x0 - total) // max(len(items) - 1, 1)
        x, bottom = self.x0, self.y
        for kind, w, h, caption in items:
            box = self.picture(kind, w, h, x=x)
            cap = self.block(caption, self.page.font(size=22), "center", box[0], box[2], y=box[3] + 12)
            bottom = max(bottom, cap[3])
            x += w + gap
        self.page.kinds.add("caption")
        self.y = bottom + GAP

    def side(self, kind, w, h, text, caption=None, left=True):
        """A picture with a paragraph beside it (caption under the picture)."""
        tw = self.x1 - self.x0 - w - 30
        px, tx = (self.x0, self.x0 + w + 30) if left else (self.x1 - w, self.x0)
        box = self.picture(kind, w, h, x=px)
        bottom = box[3]
        if caption:
            bottom = self.block(caption, self.page.font(size=22), "center", box[0], box[2], y=box[3] + 12)[3]
            self.page.kinds.add("caption")
        t = self.block(text, self.page.font(), "left", tx, tx + tw, y=box[1] + 4)
        self.page.kinds.add("pic_beside_text")
        self.y = max(bottom, t[3]) + GAP

    def columns(self, widths, fns, gutter=50):
        x, bottom = self.x0, self.y
        for w, fn in zip(widths, fns):
            d = self.sub(x, x + w)
            fn(d)
            bottom = max(bottom, d.y)
            x += w + gutter
        self.page.kinds.add("columns")
        self.y = bottom

    def table(self, rows, widths, bordered, right=(), align="left"):
        pg, font, bold, pad = self.page, self.page.font(size=24), self.page.font("bold", 24), 12
        rh = font.size + 2 * pad
        for row in rows:
            pg.glyphs(font, "".join(row))
            for c, s in enumerate(row):
                if (bold if row is rows[0] else font).getlength(s) + 2 * pad > widths[c]:
                    raise PageError(f"table cell too wide: {s!r}")
        tw, ink = sum(widths), (pg.ink,) * 3 + (255,)
        layer = Image.new("RGBA", (tw + 4, rh * len(rows) + 4), (0, 0, 0, 0))
        d = ImageDraw.Draw(layer)
        if bordered:
            d.rectangle((0, 0, tw, rh), fill=(205, 205, 205, 255))
            for r in range(len(rows) + 1):
                d.line((0, r * rh, tw, r * rh), fill=ink, width=2)
            x = 0
            for w in [0] + list(widths):
                x += w
                d.line((x, 0, x, rh * len(rows)), fill=ink, width=2)
        x0 = 0
        for c, w in enumerate(widths):
            for r, row in enumerate(rows):
                f = bold if r == 0 else font
                if c in right:
                    d.text((x0 + w - pad, r * rh + rh // 2), row[c], fill=ink, font=f, anchor="rm")
                else:
                    d.text((x0 + pad, r * rh + rh // 2), row[c], fill=ink, font=f, anchor="lm")
            x0 += w
        x = {"left": self.x0, "center": (self.x0 + self.x1 - tw) // 2}[align]
        box = pg.put(layer, x, self.y, "tables")
        pg.kinds.add("table-bordered" if bordered else "table-borderless")
        self.y = box[3] + GAP

    def receipt_line(self, left, price="", bold=False, align="left", pitch=36):
        """One receipt line: the item on the left, the price at the right edge; one text box for the line."""
        font = self.page.font("bold" if bold else "regular", 24)
        width = self.x1 - self.x0
        self.page.glyphs(font, left + price)
        layer = Image.new("RGBA", (width, 40), (0, 0, 0, 0))
        d, ink = ImageDraw.Draw(layer), (self.page.ink,) * 3 + (255,)
        x = 0 if align == "left" else round((width - font.getlength(left)) / 2)
        d.text((x, 28), left, fill=ink, font=font, anchor="ls")
        if price:
            d.text((width, 28), price, fill=ink, font=font, anchor="rs")
        box = self.page.put(layer, self.x0, self.y, "text", len(left.split()) + len(price.split()))
        self.page.kinds.add("receipt")
        self.y = box[3] + pitch - (box[3] - box[1])


# ---------------------------------------------------------------- pictures drawn in code

PALETTE = [(46, 105, 170), (210, 95, 50), (60, 150, 90), (225, 175, 40), (130, 70, 150), (30, 140, 150)]


def _blend(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def _gradient(w, h, top, bottom):
    return ImageOps.colorize(Image.linear_gradient("L").resize((w, h)), top, bottom)


def draw_photo(pg, w, h):
    rng = pg.rng
    scene = rng.choice(["landscape", "skyline", "still"])
    im = Image.new("RGB", (w, h))
    d = ImageDraw.Draw(im)
    if scene == "landscape":
        im.paste(_gradient(w, h, (rng.randint(50, 110), rng.randint(120, 170), rng.randint(200, 245)),
                           (rng.randint(235, 255), rng.randint(205, 235), rng.randint(150, 200))), (0, 0))
        sx, sy, r = rng.randint(w // 5, w * 4 // 5), rng.randint(h // 8, h // 3), rng.randint(h // 14, h // 8)
        d.ellipse((sx - r, sy - r, sx + r, sy + r), fill=(255, 240, 190))
        for layer in range(3):
            base, amp, ph = h * (0.55 + 0.13 * layer), rng.randint(15, 45), rng.uniform(0, 6)
            pts = [(x, base + amp * math.sin(x / rng.randint(60, 140) + ph)) for x in range(0, w + 40, 40)]
            d.polygon(pts + [(w, h), (0, h)], fill=_blend((60, 120, 70), (25, 70, 45), layer / 2))
        for _ in range(rng.randint(4, 9)):
            tx, ty, th = rng.randint(10, w - 10), rng.randint(int(h * 0.72), h - 20), rng.randint(30, 70)
            d.polygon([(tx, ty - th), (tx - th // 3, ty), (tx + th // 3, ty)], fill=(15, 50, 30))
    elif scene == "skyline":
        im.paste(_gradient(w, h, (25, 35, 90), (235, 140, 90)), (0, 0))
        d.ellipse((w * 3 // 4, h // 8, w * 3 // 4 + h // 6, h // 8 + h // 6), fill=(250, 245, 220))
        x = 0
        while x < w:
            bw, bh = rng.randint(40, 110), rng.randint(h // 5, h * 3 // 5)
            shade = rng.randint(20, 50)
            d.rectangle((x, h - bh, x + bw, h), fill=(shade, shade, shade + 15))
            for wy in range(h - bh + 12, h - 10, 22):
                for wx in range(x + 8, x + bw - 12, 18):
                    if rng.random() < 0.45:
                        d.rectangle((wx, wy, wx + 8, wy + 11), fill=(250, 220, 120))
            x += bw + rng.randint(0, 6)
    else:
        im.paste(_gradient(w, h, (140, 95, 60), (90, 55, 35)), (0, 0))
        d.rectangle((0, 0, w, h // 3), fill=(215, 205, 185))
        for _ in range(rng.randint(5, 9)):
            r = rng.randint(h // 12, h // 6)
            cx, cy = rng.randint(r, w - r), rng.randint(h // 3, h - r)
            c = rng.choice([(200, 50, 40), (230, 170, 40), (90, 150, 60), (210, 120, 40)])
            d.ellipse((cx - r + 8, cy - r + 14, cx + r + 8, cy + r + 14), fill=(60, 35, 20))
            d.ellipse((cx - r, cy - r, cx + r, cy + r), fill=c)
            d.ellipse((cx - r // 2, cy - r // 2, cx - r // 6, cy - r // 6), fill=_blend(c, (255, 255, 255), 0.55))
    im = im.filter(ImageFilter.GaussianBlur(1.1))
    vig = Image.radial_gradient("L").resize((w, h)).point(lambda v: 255 - v // 5)
    im = ImageChops.multiply(im, Image.merge("RGB", (vig, vig, vig)))
    return im.convert("RGBA")


def draw_logo(pg, w, h):
    rng = pg.rng
    layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    c1, c2 = rng.sample(PALETTE, 2)
    letters = "".join(rng.choice("ABCDEFGHKLMNOPRSTV") for _ in range(2))
    if w > h * 1.6:
        d.rounded_rectangle((0, 0, w - 1, h - 1), radius=h // 4, fill=c1)
        d.rounded_rectangle((8, 8, w - 9, h - 9), radius=h // 5, outline=(255, 255, 255), width=3)
        size = h // 2
        while pg.font("bold", size).getlength(letters + " & CO") > w - 40:
            size -= 2
        d.text((w // 2, h // 2), letters + " & CO", fill=(255, 255, 255), font=pg.font("bold", size), anchor="mm")
    else:
        s = min(w, h)
        d.ellipse((0, 0, s - 1, s - 1), fill=c1)
        d.polygon([(s // 2, s // 8), (s * 7 // 8, s * 3 // 4), (s // 8, s * 3 // 4)], fill=c2)
        d.ellipse((s // 4, s // 4, s * 3 // 4, s * 3 // 4), outline=(255, 255, 255), width=max(3, s // 25))
        d.text((s // 2, s // 2), letters, fill=(255, 255, 255), font=pg.font("bold", s // 3), anchor="mm")
    return layer


def draw_diagram(pg, w, h):
    rng = pg.rng
    layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    ink, font = (pg.ink,) * 3 + (255,), pg.font("bold", 24)
    labels = rng.choice({"en": [["Input", "Filter", "Store", "Report"], ["Seed", "Grow", "Pick", "Sell"]],
                         "es": [["Entrada", "Filtro", "Archivo", "Informe"], ["Semilla", "Brote", "Cosecha", "Venta"]]}[pg.lang])
    n, bw, bh = len(labels), (w - 3 * 70) // 4, h // 4
    y = h // 5
    for i, name in enumerate(labels):
        x = i * (bw + 70)
        d.rounded_rectangle((x, y, x + bw, y + bh), radius=14, fill=_blend(PALETTE[i], (255, 255, 255), 0.6), outline=ink, width=3)
        d.text((x + bw // 2, y + bh // 2), name, fill=ink, font=font, anchor="mm")
        if i < n - 1:
            ax = x + bw
            d.line((ax + 6, y + bh // 2, ax + 56, y + bh // 2), fill=ink, width=4)
            d.polygon([(ax + 64, y + bh // 2), (ax + 48, y + bh // 2 - 10), (ax + 48, y + bh // 2 + 10)], fill=ink)
    y2 = y + bh + h // 5
    d.line((bw // 2, y + bh + 6, bw // 2, y2 - 6), fill=ink, width=3)
    d.line((w - bw // 2, y + bh + 6, w - bw // 2, y2 - 6), fill=ink, width=3)
    d.rounded_rectangle((0, y2, w - 1, y2 + bh), radius=14, outline=ink, width=3, fill=(245, 245, 245, 255))
    d.text((w // 2, y2 + bh // 2), labels[0] + " / " + labels[-1], fill=ink, font=font, anchor="mm")
    return layer


def draw_chart(pg, w, h):
    rng = pg.rng
    layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    ink, f, fb = (pg.ink,) * 3 + (255,), pg.font(size=22), pg.font("bold", 26)
    kind = rng.choice(["bars", "lines", "pie"])
    es = pg.lang == "es"
    d.text((0, 20), "Datos de prueba" if es else "Sample data", fill=ink, font=fb, anchor="ls")
    left, top, right, bottom = 70, 50, w - 20, h - 50
    if kind == "pie":
        r = min(right - left - 260, bottom - top) // 2
        cx, cy, start = left + r, (top + bottom) // 2, rng.randint(0, 60)
        vals = [rng.randint(10, 40) for _ in range(4)]
        for i, v in enumerate(vals):
            end = start + 360 * v / sum(vals)
            d.pieslice((cx - r, cy - r, cx + r, cy + r), start, end, fill=PALETTE[i], outline=(255, 255, 255), width=2)
            start = end
            d.rectangle((cx + r + 40, cy - 70 + i * 40, cx + r + 62, cy - 48 + i * 40), fill=PALETTE[i])
            d.text((cx + r + 76, cy - 59 + i * 40), f"{(['Norte', 'Sur', 'Este', 'Oeste'] if es else ['North', 'South', 'East', 'West'])[i]} {v}%", fill=ink, font=f, anchor="lm")
        return layer
    d.line((left, top, left, bottom, right, bottom), fill=ink, width=3)
    top_v = 100
    for t in range(0, top_v + 1, 25):
        y = bottom - (bottom - top - 10) * t // top_v
        d.line((left - 8, y, left, y), fill=ink, width=2)
        d.text((left - 14, y), str(t), fill=ink, font=f, anchor="rm")
    cats = ["Ene", "Feb", "Mar", "Abr", "May", "Jun"] if es else ["Jan", "Feb", "Mar", "Apr", "May", "Jun"]
    step = (right - left) // len(cats)
    vals = [[rng.randint(15, 95) for _ in cats] for _ in range(2)]
    for i, name in enumerate(cats):
        cx = left + step * i + step // 2
        d.text((cx, bottom + 24), name, fill=ink, font=f, anchor="mm")
        if kind == "bars":
            y = bottom - (bottom - top - 10) * vals[0][i] // top_v
            d.rectangle((cx - step // 3, y, cx + step // 3, bottom - 2), fill=PALETTE[i % 3])
    if kind == "lines":
        for s in range(2):
            pts = [(left + step * i + step // 2, bottom - (bottom - top - 10) * vals[s][i] // top_v) for i in range(len(cats))]
            d.line(pts, fill=PALETTE[s], width=4)
            for p in pts:
                d.ellipse((p[0] - 6, p[1] - 6, p[0] + 6, p[1] + 6), fill=PALETTE[s])
    return layer


DRAW = {"photo": draw_photo, "logo": draw_logo, "diagram": draw_diagram, "chart": draw_chart}


# ---------------------------------------------------------------- the 20 pages (the mix is fixed here)
# Each entry: (style, function). Pictures per page: 0 0 1 1 1 1 1 3 0 0 1 2 1 2 1 3 1 1 0 2 = 22.

def s(lang, family="DejaVu", variant="sans", body=27, left=100, right=100, top=110):
    return dict(lang=lang, family=family, variant=variant, body=body, left=left, right=right, top=top)


def pagenum(d, n):
    d.block(str(n), d.page.font(size=22), "center", y=H - 110)


def p01(d):  # English, one column, text only
    d.h("Notes on a Quiet Harbour", 48)
    for t in EN[0:4]:
        d.p(t)
    pagenum(d, 1)


def p02(d):  # Spanish, two columns, text only
    d.h("Cuaderno del barrio", 46)
    d.columns([510, 510], [lambda c: [c.p(t) for t in ES[0:3]], lambda c: [c.p(t) for t in ES[3:6]]])
    pagenum(d, 2)


def p03(d):  # English, picture at the top
    d.h("A Morning on the Water", 44)
    d.pic("photo", 1000, 420, "Fig. 1  Picture drawn for this test.", "center")
    for t in EN[1:4]:
        d.p(t)


def p04(d):  # Spanish, picture at the bottom
    d.h("Ciudad al atardecer", 44)
    for t in ES[3:6]:
        d.p(t)
    d.y = max(d.y, 1000)
    d.pic("photo", 800, 480, "Imagen 2  Dibujo hecho para la prueba.", "center")
    pagenum(d, 4)


def p05(d):  # English, two columns, picture in the right column with its caption
    d.h("The Orchard Committee", 44)
    def left(c):
        for t in EN[5:8]:
            c.p(t)
    def right(c):
        c.gap(8)
        c.pic("photo", 420, 560, "Fig. 3  Second sample picture.", "center")
        c.p(EN[8])
    d.columns([560, 460], [left, right])


def p06(d):  # English, chart in the middle
    d.h("Rainfall and Planting", 44)
    d.p(EN[5])
    d.pic("chart", 900, 520, "Fig. 4  Sample chart, made-up figures.", "center")
    d.p(EN[6])
    d.p(EN[7])


def p07(d):  # Spanish, diagram
    d.h("Cómo llega el pan a la mesa", 44)
    d.p(ES[0])
    d.pic("diagram", 920, 420, "Esquema 1  Cuatro pasos del proceso.", "center")
    d.p(ES[1])
    d.p(ES[2])


def p08(d):  # English, three pictures in a row (two photos and a small logo)
    d.h("Around the Quay", 44)
    d.prow([("photo", 320, 240, "Left: sample A."), ("logo", 170, 170, "Badge."), ("photo", 320, 240, "Right: sample B.")])
    d.p(EN[0])
    d.p(EN[9])


def p09(d):  # English, bordered table
    d.h("Harbour Tides This Week", 44)
    d.p(EN[2])
    d.table([["Day", "High tide", "Low tide", "Notes"], ["Monday", "06:10", "12:25", "Calm"],
             ["Tuesday", "06:55", "13:05", "Light wind"], ["Wednesday", "07:40", "13:50", "Fog early"],
             ["Thursday", "08:30", "14:40", "Calm"]], [230, 220, 220, 330], True, right=(1, 2))
    d.p(EN[3])


def p10(d):  # Spanish, table without borders
    d.h("Horario del taller", 44)
    d.table([["Día", "Apertura", "Cierre"], ["Lunes", "08:00", "13:00"], ["Martes", "08:00", "13:00"],
             ["Miércoles", "08:00", "13:00"], ["Jueves", "08:00", "12:00"], ["Viernes", "08:00", "12:00"]], [300, 240, 240], False)
    d.p(ES[4])
    d.p(ES[7])


def p11(d):  # receipt with a small logo
    d.gap(20)
    d.picture("logo", 170, 170, "center")
    d.y += 170 + 30
    d.receipt_line("VERDE TALLER", bold=True, align="center")
    d.receipt_line("Calle del Olivo 12", align="center")
    d.receipt_line("Tel 555 0142", align="center", pitch=60)
    for item, price in [("Cafe con leche", "2.40"), ("Tostada de tomate", "3.10"), ("Zumo de naranja", "2.80"),
                        ("Ensalada mixta", "6.50"), ("Agua 0.5 L", "1.20")]:
        d.receipt_line(item, price)
    d.gap(24)
    d.receipt_line("SUBTOTAL", "16.00")
    d.receipt_line("IVA 10 %", "1.60")
    d.receipt_line("TOTAL", "17.60", bold=True, pitch=60)
    d.receipt_line("Gracias por su visita", align="center")
    d.receipt_line("Ticket 004871", align="center")


def p12(d):  # Spanish, pictures at the side of text
    d.h("Una tarde en la biblioteca", 44)
    d.side("photo", 380, 300, ES[1], "Imagen 3  Primer dibujo.", left=True)
    d.side("photo", 380, 300, ES[5], "Imagen 4  Segundo dibujo.", left=False)
    d.p(ES[6])


def p13(d):  # Spanish letter with a small logo and address block
    logo = d.picture("logo", 210, 110, "left")
    d.block("Taller Alba, Calle Mayor 8, 28001 Madrid", d.page.font(size=24), "right", d.x1 - 330, d.x1, y=logo[1] + 8)
    d.y = logo[3] + 60
    d.h("Aviso a nuestros clientes", 40)
    d.p("Estimados clientes:")
    d.p(ES[4])
    d.p(ES[7])
    d.p("Un cordial saludo, el equipo del taller.")


def p14(d):  # English, small logo beside the heading, table and chart
    logo = d.picture("logo", 120, 120, "right")
    d.block("Annual Report", d.page.font("bold", 46), "left", d.x0, d.x1 - 160, y=logo[1] + 30)
    d.y = logo[3] + 30
    d.columns([505, 505], [lambda c: c.p(EN[5]), lambda c: c.p(EN[7])])
    d.table([["Year", "Trees", "Crates", "Income"], ["2021", "120", "340", "2,100"], ["2022", "135", "410", "2,650"],
             ["2023", "150", "385", "2,500"]], [200, 240, 240, 240], True, right=(1, 2, 3), align="center")
    d.pic("chart", 760, 400, "Fig. 5  Sample chart, made-up figures.", "center")


def p15(d):  # Spanish, borderless table and a chart
    d.h("Ventas de la cooperativa", 44)
    d.table([["Producto", "Kilos", "Precio"], ["Naranjas", "420", "1.20"], ["Limones", "180", "1.45"], ["Aceitunas", "95", "3.80"]],
            [380, 220, 220], False, right=(1, 2))
    d.pic("chart", 880, 480, "Gráfico 2  Datos inventados.", "center")
    d.p(ES[3])


def p16(d):  # English, pictures in two columns and a wide one at the bottom
    d.h("Field Trip Report", 44)
    def left(c):
        c.pic("photo", 470, 320, "Fig. 6  First sample.", "center")
        c.p(EN[1])
    def right(c):
        c.pic("diagram", 470, 320, "Fig. 7  Diagram.", "center")
        c.p(EN[9])
    d.columns([490, 490], [left, right], gutter=60)
    d.pic("photo", 1000, 300, "Fig. 8  Wide sample.", "center")


def p17(d):  # Spanish, wide margins
    d.h("El huerto en primavera", 42)
    d.pic("photo", 640, 400, "Imagen 5  Dibujo hecho para la prueba.", "center")
    d.p(ES[2])
    d.p(ES[6])
    d.p(ES[0])


def p18(d):  # English, narrow margins, two columns with a pie chart
    d.h("Market Day Summary", 44)
    def left(c):
        c.p(EN[4])
        c.pic("chart", 500, 340, "Fig. 9  Pie chart.", "center")
    def right(c):
        c.p(EN[7])
        c.p(EN[8])
        c.p(EN[6])
    d.columns([555, 555], [left, right], gutter=40)


def p19(d):  # English, no pictures: subheadings, table and small text
    d.h("Volunteer Handbook", 46)
    d.h("1. Before you start", 34)
    d.p(EN[4])
    d.h("2. Shifts", 34)
    d.table([["Shift", "Hours", "People"], ["Morning", "08:00-12:00", "4"], ["Afternoon", "12:00-16:00", "3"]], [260, 300, 200], True, right=(2,))
    d.small("Please arrive ten minutes early and sign the sheet by the door.")
    d.h("3. Contact", 34)
    d.p(EN[6])
    pagenum(d, 19)


def p20(d):  # Spanish flyer: small logo beside the heading, wide photo, two text columns
    logo = d.picture("logo", 170, 170, "left")
    d.block("Fiesta de la cooperativa", d.page.font("bold", 54), "left", d.x0 + 210, d.x1, y=logo[1] + 40)
    d.y = logo[3] + 40
    d.pic("photo", 1020, 380, "Imagen 6  Dibujo hecho para la prueba.", "center")
    d.columns([505, 505], [lambda c: c.p(ES[0]), lambda c: c.p(ES[3])])
    d.h("Sábado a las seis de la tarde", 34, "center")


PAGES = [
    (s("en", "DejaVu", "serif", 28, 110, 110), p01), (s("es", "Liberation", "sans", 27, 100, 100), p02),
    (s("en", "DejaVu", "sans", 27, 100, 100), p03), (s("es", "Liberation", "serif", 28, 120, 120), p04),
    (s("en", "Liberation", "sans", 26, 90, 90), p05), (s("en", "DejaVu", "serif", 27, 100, 100), p06),
    (s("es", "Liberation", "sans", 28, 110, 110), p07), (s("en", "DejaVu", "sans", 26, 100, 100), p08),
    (s("en", "Liberation", "serif", 28, 110, 110), p09), (s("es", "DejaVu", "sans", 27, 130, 130), p10),
    (s("es", "Liberation", "sans", 24, 340, 340, 130), p11), (s("es", "DejaVu", "serif", 26, 100, 100), p12),
    (s("es", "Liberation", "sans", 27, 120, 120), p13), (s("en", "DejaVu", "sans", 26, 100, 100), p14),
    (s("es", "Liberation", "serif", 28, 110, 110), p15), (s("en", "DejaVu", "serif", 26, 90, 90), p16),
    (s("es", "Liberation", "sans", 28, 220, 220), p17), (s("en", "DejaVu", "sans", 25, 60, 70, 80), p18),
    (s("en", "Liberation", "serif", 27, 140, 100), p19), (s("es", "DejaVu", "sans", 26, 100, 100), p20),
]
# Kinds the whole set must contain; checked from what was drawn, not from this list of pages.
REQUIRED_KINDS = {"heading", "caption", "columns", "photo", "diagram", "chart", "logo", "table-bordered", "table-borderless",
                  "receipt", "pic_beside_text"}
MIN_PICTURES = 20


# ---------------------------------------------------------------- rendering and checks

def finish(pg):
    """Lighting, blur and noise as for the OCR pages, but on RGB; returns the final page image."""
    rng = pg.rng
    img = pg.img.convert("RGB")
    base = Image.linear_gradient("L")
    ops = [lambda g: g, lambda g: g.transpose(Image.Transpose.FLIP_TOP_BOTTOM),
           lambda g: g.transpose(Image.Transpose.ROTATE_90), lambda g: g.transpose(Image.Transpose.ROTATE_270)]
    g = Image.blend(rng.choice(ops)(base), rng.choice(ops)(base), 0.5).resize((W, H), Image.Resampling.BILINEAR)
    depth = rng.uniform(0.04, LIGHT_MAX)
    g = g.point(lambda v: round(255 * (1 - depth) + v * depth))
    img = ImageChops.multiply(img, Image.merge("RGB", (g, g, g)))
    img = img.filter(ImageFilter.GaussianBlur(rng.uniform(*BLUR)))
    n = Image.frombytes("L", (W, H), rng.randbytes(W * H)).point(lambda v: v * 2 * NOISE // 255)
    return ImageChops.add(img, Image.merge("RGB", (n, n, n)), 1.0, -NOISE)


def _overlap(a, b):
    return min(a[2], b[2]) > max(a[0], b[0]) and min(a[3], b[3]) > max(a[1], b[1])


def check_page(pg, name):
    """Boxes on the page with positive area, whole word counts, no overlaps; and every drawn pixel is inside a box."""
    boxes = [("picture", b) for b in pg.pictures] + [("table", b) for b in pg.tables] + [("text", t["box"]) for t in pg.text]
    for t in pg.text:
        if not isinstance(t["words"], int) or t["words"] < 0:
            raise PageError(f"{name}: bad word count {t['words']!r}")
    for kind, b in boxes:
        if not (20 <= b[0] < b[2] <= W - 20 and 20 <= b[1] < b[3] <= H - 20):
            raise PageError(f"{name}: {kind} box {b} outside the page or empty")
    for i, (ka, a) in enumerate(boxes):
        for kb, b in boxes[i + 1:]:
            if _overlap(a, b):
                raise PageError(f"{name}: {ka} box {a} overlaps {kb} box {b}")
    ink = ImageChops.difference(pg.img.convert("RGB"), Image.new("RGB", (W, H), pg.paper)).convert("L").point(lambda v: 255 if v > 0 else 0)
    for kind, b in boxes:  # every box edge touches drawn pixels (box is tight)
        for strip in [(b[0], b[1], b[0] + 2, b[3]), (b[2] - 2, b[1], b[2], b[3]), (b[0], b[1], b[2], b[1] + 2), (b[0], b[3] - 2, b[2], b[3])]:
            if ink.crop(strip).getbbox() is None:
                raise PageError(f"{name}: {kind} box {b} is not tight at {strip}")
    d = ImageDraw.Draw(ink)
    for _, b in boxes:
        d.rectangle((b[0] - 1, b[1] - 1, b[2], b[3]), fill=0)
    if ink.getbbox() is not None:
        raise PageError(f"{name}: drawn pixels outside every box at {ink.getbbox()}")


def build(gen, number, style, fn, seed):
    rng = random.Random(f"{seed}/layout/{number}")
    pg = Page(gen, style, rng)
    fn(Doc(pg, style["left"], W - style["right"], style["top"]))
    check_page(pg, f"page {number:02d}")
    return pg


def generate(gen, out, seed, only=None):
    """Write OUT/tune/NN.png and NN.json (or only the page numbers in `only`); returns the number of pages."""
    gen.check_fonts()
    out = Path(out)
    if out.exists() and any(out.iterdir()):
        raise gen.PageError(f"{out} is not empty; refusing to overwrite")
    (out / "tune").mkdir(parents=True, exist_ok=True)
    kinds, pictures = set(), 0
    for number, (style, fn) in enumerate(PAGES, 1):
        if only and number not in only:
            continue
        try:
            pg = build(gen, number, style, fn, seed)
        except PageError as e:
            raise gen.PageError(str(e)) from None
        kinds |= pg.kinds
        pictures += len(pg.pictures)
        data = {"corners": None, "pictures": pg.pictures, "tables": pg.tables, "text": pg.text}
        (out / "tune" / f"{number:02d}.json").write_text(json.dumps(data, separators=(",", ":")) + "\n", encoding="utf-8", newline="\n")
        finish(pg).save(out / "tune" / f"{number:02d}.png", optimize=True)
    if not only and (kinds < REQUIRED_KINDS or pictures < MIN_PICTURES):
        raise gen.PageError(f"page mix incomplete: missing {sorted(REQUIRED_KINDS - kinds)}, {pictures} pictures")
    return len(list((out / "tune").glob("*.png")))
