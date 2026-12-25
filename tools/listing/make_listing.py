"""KMP Swift Lens: README / Marketplace screenshots (2560x1600, twice the Marketplace's 1280x800) and the banner
(1920x1080), in the style of KMP Device Hub and KMP Translations Hub, from the plugin's own panel renders.

    ./gradlew :idea-plugin:test --tests '*ListingRender*' -Pswiftlens.listing=true
    python3 tools/listing/make_listing.py idea-plugin/build/listing docs

Writes docs/banner.png and docs/screenshots/*.png. Needs Pillow and macOS system fonts.
"""
import random
import sys
from pathlib import Path
from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

RENDERS, OUT = Path(sys.argv[1]), Path(sys.argv[2])
SHOTS = OUT / "screenshots"
SHOTS.mkdir(parents=True, exist_ok=True)
SF = "/System/Library/Fonts/SFNS.ttf"
HELVETICA = "/System/Library/Fonts/HelveticaNeue.ttc"
PT = 3  # the renders are 3x


def sf(size, bold=False):
    f = ImageFont.truetype(SF, size)
    f.set_variation_by_name("Bold" if bold else "Regular")
    return f


def helvetica(size, bold=False):
    return ImageFont.truetype(HELVETICA, size, index=1 if bold else 0)


def render(name):
    """A panel render without its one-point border."""
    img = Image.open(RENDERS / f"{name}.png").convert("RGB")
    return img.crop((PT * 2, PT * 2, img.width - PT * 2, img.height - PT * 2))


def rounded(img, r):
    big = Image.new("L", (img.width * 4, img.height * 4), 0)
    ImageDraw.Draw(big).rounded_rectangle((0, 0, big.width - 1, big.height - 1), r * 4, fill=255)
    out = Image.new("RGBA", img.size)
    out.paste(img.convert("RGBA"), (0, 0), big.resize(img.size, Image.LANCZOS))
    return out


def card(canvas, img, xy, r=24, shadow=40, glow=(0, 0, 0, 150)):
    c = rounded(img, r)
    sh = Image.new("RGBA", (c.width + shadow * 2, c.height + shadow * 2), (0, 0, 0, 0))
    ImageDraw.Draw(sh).rounded_rectangle((shadow, shadow, shadow + c.width, shadow + c.height), r, fill=glow)
    canvas.alpha_composite(sh.filter(ImageFilter.GaussianBlur(shadow / 2)), (xy[0] - shadow, xy[1] - shadow + 14))
    canvas.alpha_composite(c, xy)


def fit(img, mw, mh):
    s = min(mw / img.width, mh / img.height)
    return img.resize((int(img.width * s), int(img.height * s)), Image.LANCZOS)


def window(panel, title, bar=108, dark=False):
    """A minimal IDE window frame around a panel render."""
    w, h = panel.size
    frame = Image.new("RGB", (w, h + bar), (43, 45, 48) if dark else (235, 236, 240))
    d = ImageDraw.Draw(frame)
    for i, c in enumerate([(255, 95, 87), (254, 188, 46), (40, 200, 64)]):
        d.ellipse((bar * 0.37 + i * bar * 0.53, bar * 0.34, bar * 0.68 + i * bar * 0.53, bar * 0.65), fill=c)
    d.text((w // 2, bar // 2), title, fill=(200, 202, 210) if dark else (60, 63, 70), font=sf(int(bar * 0.4), True), anchor="mm")
    frame.paste(panel, (0, bar))
    return frame


def ide(name):
    """The editor with the Swift Lens tool window on its right, as in the IDE."""
    editor, lens = render(f"{name}-editor"), render(f"{name}-lens")
    both = Image.new("RGB", (editor.width + PT + lens.width, editor.height), (209, 211, 217))
    both.paste(editor, (0, 0))
    both.paste(lens, (editor.width + PT, 0))
    return both


# ---- Screenshots --------------------------------------------------------------------------------------------

W, H = 2560, 1600


def gradient_background(w, h):
    """The icon's violet to orange, darkened for contrast."""
    top, mid, bottom = (44, 24, 104), (62, 24, 88), (92, 34, 46)
    small = Image.new("RGB", (w // 8, h // 8))
    px = small.load()
    for y in range(small.height):
        for x in range(small.width):
            t = x / small.width * 0.45 + y / small.height * 0.55
            a, b, u = (top, mid, t / 0.55) if t < 0.55 else (mid, bottom, (t - 0.55) / 0.45)
            px[x, y] = tuple(int(a[i] + (b[i] - a[i]) * u) for i in range(3))
    return small.resize((w, h), Image.BICUBIC)


def draw_icon(size):
    """META-INF/pluginIcon.svg, drawn: Pillow has no SVG reader."""
    k = size * 4 / 40
    img = Image.new("RGB", (size * 4, size * 4))
    stops = [(0, (127, 82, 255)), (0.55, (177, 75, 216)), (1, (255, 122, 69))]
    ramp = Image.new("RGB", (128, 128))
    for y in range(128):
        for x in range(128):
            t = (x + y) / 254
            (t0, a), (t1, b) = (stops[0], stops[1]) if t < 0.55 else (stops[1], stops[2])
            u = (t - t0) / (t1 - t0)
            ramp.putpixel((x, y), tuple(int(a[i] + (b[i] - a[i]) * u) for i in range(3)))
    img.paste(ramp.resize(img.size, Image.BICUBIC))
    d = ImageDraw.Draw(img)

    def line(points, width, color):
        pts = [(x * k, y * k) for x, y in points]
        d.line(pts, fill=color, width=int(width * k), joint="curve")
        for x, y in pts:
            d.ellipse((x - width * k / 2, y - width * k / 2, x + width * k / 2, y + width * k / 2), fill=color)

    line([(25, 25), (31.5, 31.5)], 4, (255, 255, 255))
    d.ellipse((8 * k, 8 * k, 28 * k, 28 * k), fill=(255, 255, 255))
    line([(14.8, 12.8), (14.8, 23.2)], 2.3, (127, 82, 255))
    line([(21.6, 12.8), (15, 18.2), (21.6, 23.2)], 2.3, (127, 82, 255))
    inset = int(2 * k)
    return rounded(img.crop((inset, inset, img.width - inset, img.height - inset)).resize((size, size), Image.LANCZOS), size // 4)


BG = gradient_background(W, H)


def screenshot(name, title, subtitle, place):
    canvas = BG.copy().convert("RGBA")
    d = ImageDraw.Draw(canvas)
    d.text((140, 120), title, fill=(255, 255, 255), font=sf(88, True))
    d.text((140, 240), subtitle, fill=(222, 208, 236), font=sf(44))
    canvas.alpha_composite(draw_icon(88), (W - 140 - 88, 116))
    d.text((W - 140 - 88 - 24, 160), "KMP Swift Lens", fill=(236, 228, 245), font=sf(40, True), anchor="rm")
    place(canvas)
    canvas.convert("RGB").save(SHOTS / name, optimize=True)
    print("wrote", SHOTS / name)


def centered(img, top=380, bottom=110, side=140):
    def place(canvas):
        shot = fit(img, W - 2 * side, H - top - bottom)
        card(canvas, shot, ((W - shot.width) // 2, top + (H - top - bottom - shot.height) // 2))
    return place


screenshot("01-swift-lens.png", "See your Kotlin the way iOS sees it",
           "The Swift version of the code under the caret. No framework build, no Xcode.",
           centered(window(ide("CartRepository"), "CartRepository.kt")))


def fix_place(canvas):
    before = fit(window(ide("Before"), "Before: Swift can't catch it, the iOS app crashes"), W - 280, 550)
    after = fit(window(ide("After"), "After Alt+Enter: Swift calls it with try"), W - 280, 550)
    x = (W - before.width) // 2
    card(canvas, before, (x, 360))
    card(canvas, after, (x, 360 + before.height + 50))


screenshot("02-quick-fixes.png", "Fix it before iOS finds out",
           "A Kotlin exception without @Throws crashes the iOS app. One Alt+Enter adds it.", fix_place)

screenshot("03-swift-names.png", "The names Swift really uses",
           "Nested types, protocols and sealed hierarchies, named the way the Kotlin compiler exports them.",
           centered(window(ide("CheckoutState"), "CheckoutState.kt")))

screenshot("04-surprises.png", "No more surprises in Xcode",
           "Renamed members, clashing overloads and types that turn into Any, flagged as you type.",
           centered(window(ide("Product"), "Product.kt")))


# ---- Banner -------------------------------------------------------------------------------------------------

BW, BH = 1920, 1080


def banner_background():
    img = Image.new("RGB", (BW, BH), (16, 10, 36))
    glow = Image.new("RGB", (BW, BH), (0, 0, 0))
    d = ImageDraw.Draw(glow)
    for cx, cy, r, c in [(480, 340, 620, (52, 30, 112)), (1500, 560, 700, (72, 26, 70)), (1700, 1100, 520, (90, 36, 26))]:
        d.ellipse((cx - r, cy - r, cx + r, cy + r), fill=c)
    img = ImageChops.add(img, glow.filter(ImageFilter.GaussianBlur(220)))
    stars = ImageDraw.Draw(img)
    rnd = random.Random(7)
    for _ in range(260):
        x, y, b, s = rnd.randrange(BW), rnd.randrange(BH), rnd.randrange(70, 190), rnd.choice([1, 1, 1, 2])
        stars.ellipse((x, y, x + s, y + s), fill=(b, b, min(255, b + 30)))
    return img.convert("RGBA")


def gradient_text(canvas, xy, text, fnt, left=(198, 180, 255), right=(255, 208, 186)):
    mask = Image.new("L", canvas.size, 0)
    ImageDraw.Draw(mask).multiline_text(xy, text, font=fnt, fill=255, spacing=6)
    x0, _, x1, _ = mask.getbbox()
    grad = Image.new("RGBA", canvas.size)
    gd = ImageDraw.Draw(grad)
    for x in range(x0, x1 + 1):
        t = (x - x0) / max(1, x1 - x0)
        gd.line((x, 0, x, BH), fill=tuple(int(left[i] + (right[i] - left[i]) * t) for i in range(3)) + (255,))
    canvas.paste(grad, (0, 0), mask)


banner = banner_background()
banner.alpha_composite(draw_icon(108), (96, 112))
gradient_text(banner, (92, 262), "Your Kotlin,\nseen from Swift", helvetica(96, True))
d = ImageDraw.Draw(banner)
d.multiline_text((96, 510), "KMP Swift Lens shows what your shared code\nlooks like on iOS while you write it, right in\nAndroid Studio and IntelliJ IDEA.",
                 font=helvetica(34), fill=(212, 202, 232), spacing=12)
for i, f in enumerate([
    "Live Swift view of the code under the caret",
    "Warnings for what crashes the iOS app",
    "Quick fixes: @Throws, overloads, @ObjCName",
    "No framework build, no Xcode, any OS",
    "Your code never leaves the IDE",
]):
    y = 712 + i * 50
    d.line([(100, y + 19), (110, y + 29), (128, y + 8)], fill=(74, 222, 128), width=5, joint="curve")
    d.text((146, y + 2), f, font=helvetica(30), fill=(236, 230, 245))

editor = fit(window(render("CartRepository-editor"), "CartRepository.kt", bar=80, dark=True), 860, 640)
lens = fit(window(render("CartRepository-lens"), "Swift Lens", bar=80, dark=True), 700, 620)
card(banner, editor, (980, 90), r=14, shadow=36, glow=(127, 82, 255, 120))
card(banner, lens, (BW - 60 - lens.width, BH - 70 - lens.height), r=14, shadow=36, glow=(255, 122, 69, 120))
banner.convert("RGB").save(OUT / "banner.png", optimize=True)
print("wrote", OUT / "banner.png")
