"""Assembles the download website into a folder, ready to be published on GitHub Pages.

The catalog CI and the Site workflow both publish it next to the catalog's index.json.
Usage: python site/build.py OUT_DIR (needs Pillow).

The site is one page (index.html + app.js) with several addresses: catalogo/, comprobar/,
sugerir/, guia/, sdk/ and port/<id>/. GitHub Pages has no rewrites, so each address gets its own
copy of index.html, with <base> pointing back at the root. A port's copy carries its own
title, description and image, so a shared link shows the game.
"""

import hashlib
import html as htmlmod
import json
import os
import re
import shutil
import sys
from pathlib import Path

from PIL import Image

SITE = Path(__file__).resolve().parent
ROOT = SITE.parent
FILES = ["index.html", "style.css", "strings.js", "app.js", "icon.png", "badge.svg", "badge-en.svg", "recompa-agent.md"]
PAGES = ["catalogo", "comprobar", "sugerir", "guia", "sdk"]
PORT_ID = re.compile(r"^[a-z0-9][a-z0-9._-]*$")
# Recompa updating itself is a catalog entry for old apps, not a game for the website.
HIDDEN_PORT_IDS = {"recompa-app"}
# Cloudflare Web Analytics (visits, no cookies). The token is public: it is in the page.
WEB_ANALYTICS_TOKEN = ""


def main(out: Path) -> None:
    out.mkdir(parents=True, exist_ok=True)
    for name in FILES:
        shutil.copy2(SITE / name, out / name)
    # Browsers cache app.js and style.css; versioning their URLs keeps them in step with index.html.
    html = (out / "index.html").read_text(encoding="utf-8")
    for name in ("strings.js", "app.js", "style.css"):
        version = hashlib.sha256((SITE / name).read_bytes()).hexdigest()[:10]
        html = html.replace(f'"{name}"', f'"{name}?v={version}"')
    # The page says "more than N ports": N comes from the catalog, rounded down to the hundred.
    count = listed_ports(out)
    html = html.replace("__PORTS_EXACT__", str(count) if count else "800+")
    html = html.replace("__PORTS__", str(rounded(count) if count else 800))
    if WEB_ANALYTICS_TOKEN:
        beacon = ("<script defer src=\"https://static.cloudflareinsights.com/beacon.min.js\" "
                  f"data-cf-beacon='{{\"token\": \"{WEB_ANALYTICS_TOKEN}\"}}'></script>\n")
        html = html.replace("</body>", beacon + "</body>")
    (out / "index.html").write_text(html, encoding="utf-8")
    shutil.copy2(ROOT / "docs" / "logo.svg", out / "logo.svg")
    # The home page's screenshots of the app, one folder per app language.
    shutil.rmtree(out / "img", ignore_errors=True)
    shutil.copytree(SITE / "img", out / "img")
    # The README screenshots are large PNGs; the site uses smaller JPEGs.
    shots = out / "screenshots"
    shots.mkdir(exist_ok=True)
    for png in sorted((ROOT / "docs" / "screenshots").glob("*.png")):
        img = Image.open(png).convert("RGB")
        img.thumbnail((1280, 1280))
        img.save(shots / f"{png.stem}.jpg", quality=82, optimize=True, progressive=True)
    (out / ".nojekyll").touch()
    write_pages(out, html)


def listed_ports(out: Path) -> int:
    """How many ports the website lists, as app.js counts them; 0 without a catalog."""
    catalog = out / "index.json"
    if not catalog.exists():
        return 0
    ports = json.loads(catalog.read_text(encoding="utf-8")).get("ports", [])
    return sum(1 for p in ports
               if p.get("id") not in HIDDEN_PORT_IDS and any(f.get("release") for f in p.get("forks", [])))


def rounded(count: int) -> int:
    """850 → 800: the number that "more than" stays true for."""
    return count // 100 * 100 if count >= 100 else count // 10 * 10


def domain(out: Path) -> str:
    cname = out / "CNAME"
    name = cname.read_text().strip() if cname.exists() else os.environ.get("PAGES_DOMAIN", "")
    return name or "recompa.app"


def with_meta(page: str, base: str, url: str, title: str | None = None, desc: str | None = None,
              image: str | None = None) -> str:
    """index.html with another <base>, a canonical address and, for a port, its own meta tags."""
    e = lambda v: htmlmod.escape(v, quote=True)
    page = page.replace('<base href="./">', f'<base href="{base}">', 1)
    extra = f'<link rel="canonical" href="{e(url)}">\n  <meta property="og:url" content="{e(url)}">\n  '
    page = page.replace('<link rel="stylesheet"', extra + '<link rel="stylesheet"', 1)
    if title:
        page = re.sub(r"<title>.*?</title>", f"<title>{e(title)}</title>", page, count=1)
        page = re.sub(r'<meta property="og:title" content="[^"]*">', f'<meta property="og:title" content="{e(title)}">', page, count=1)
    if desc:
        page = re.sub(r'<meta name="description" content="[^"]*">', f'<meta name="description" content="{e(desc)}">', page, count=1)
        page = re.sub(r'<meta property="og:description" content="[^"]*">', f'<meta property="og:description" content="{e(desc)}">', page, count=1)
    if image:
        page = re.sub(r'<meta property="og:image" content="[^"]*">', f'<meta property="og:image" content="{e(image)}">', page, count=1)
    return page


def short(text: str, limit: int = 200) -> str:
    text = " ".join(text.split())
    return text if len(text) <= limit else text[: limit - 1].rsplit(" ", 1)[0] + "…"


def write_pages(out: Path, page: str) -> None:
    root = f"https://{domain(out)}/"
    (out / "index.html").write_text(with_meta(page, "./", root), encoding="utf-8")
    # Unknown addresses: GitHub Pages serves 404.html, which shows the "not found" view.
    (out / "404.html").write_text(page.replace('<base href="./">', '<base href="/">', 1), encoding="utf-8")
    urls = [root]
    for name in PAGES:
        (out / name).mkdir(exist_ok=True)
        (out / name / "index.html").write_text(with_meta(page, "../", f"{root}{name}/"), encoding="utf-8")
        urls.append(f"{root}{name}/")
    # Port pages are rebuilt from the catalog every time, so removed ports disappear.
    shutil.rmtree(out / "port", ignore_errors=True)
    catalog = out / "index.json"
    if catalog.exists():
        ports = json.loads(catalog.read_text(encoding="utf-8")).get("ports", [])
        for port in ports:
            if port["id"] in HIDDEN_PORT_IDS:
                continue
            if not any(f.get("release") for f in port.get("forks", [])):
                continue
            art = port.get("art") or {}
            desc = short((port.get("i18n", {}).get("es", {}) or {}).get("description") or port.get("description") or "")
            image = art.get("hero") or (art.get("screenshots") or [None])[0] or art.get("cover")
            title = f"{port['name']} en Android · Recompa"
            for pid in [port["id"], *port.get("aliases", [])]:
                if not PORT_ID.match(pid):
                    continue
                url = f"{root}port/{port['id']}/"
                folder = out / "port" / pid
                folder.mkdir(parents=True, exist_ok=True)
                (folder / "index.html").write_text(with_meta(page, "../../", url, title, desc, image), encoding="utf-8")
            if PORT_ID.match(port["id"]):
                urls.append(f"{root}port/{port['id']}/")
    sitemap = "".join(f"  <url><loc>{htmlmod.escape(u)}</loc></url>\n" for u in urls)
    (out / "sitemap.xml").write_text(
        f'<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n{sitemap}</urlset>\n',
        encoding="utf-8")
    (out / "robots.txt").write_text(f"User-agent: *\nAllow: /\nSitemap: {root}sitemap.xml\n", encoding="utf-8")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(Path(sys.argv[1]))
