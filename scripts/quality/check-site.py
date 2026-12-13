"""Fast static validation gate for KnC static product site under site/.

Exit codes: 0 pass, 1 violation(s), 2 missing/invalid inputs.
"""

from __future__ import annotations

import json
import re
import sys
import xml.etree.ElementTree as ET
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urlsplit

VOID_ELEMENTS = {
    "area", "base", "br", "col", "embed", "hr", "img", "input",
    "link", "meta", "param", "source", "track", "wbr",
}
OMITTABLE_END_TAGS = {"p", "li", "td", "th", "tr", "dt", "dd", "option", "optgroup", "thead", "tbody", "tfoot"}
BANNED_PROSE_RE = re.compile(
    r"(?<![A-Za-zА-Яа-яЁёІіЇїЄєҐґ0-9_])("
    r"coming soon|soon|planned|upcoming|not yet|in development|under construction|work in progress|"
    r"will be added|stay tuned|beta|preview|experimental|"
    r"скоро|планируется|в разработке|пока нет|ещё не|экспериментально|бета|"
    r"незабаром|планується|у розробці|ще не|експериментально"
    r")(?![A-Za-zА-Яа-яЁёІіЇїЄєҐґ0-9_])",
    re.IGNORECASE,
)
EMOJI_RE = re.compile(r"[\U0001F300-\U0001FAFF\u2600-\u27BF]")
OWNER_HOSTS = {"sza.od.ua", "serzhyale.github.io", "eltr.od.ua", "knc.sza.od.ua"}
LOCALES = ("en", "ru", "uk")
GROUPS = ("landing", "guide", "history", "whats-new", "privacy", "support", "install-trust")
# SITE-FAMILY-MAP 1.22 section 2 sibling rows (omitting KnC itself under section 2).
EXPECTED_FAMILY_MAP: list[tuple[str, str, str | None]] = [
    ("Fast Media Sorter & Organizer", "https://serzhyale.github.io/FastMediaSorter_mob_v2/", None),
    (
        "Fast Media Sorter & Sharing for Windows",
        "https://serzhyale.github.io/FastMediaSorter_Lite/",
        "https://serzhyale.github.io/FastMediaSorter_Lite/docs/help/en/",
    ),
    ("FastMediaSorter for Web", "https://serzhyale.github.io/FastMediaSorter_WEB/", None),
    ("CyrFlip", "https://serzhyale.github.io/CyrFlip/", "https://serzhyale.github.io/CyrFlip/help/en/"),
    (
        "doc-html-translate",
        "https://serzhyale.github.io/doc-html-translate/",
        "https://serzhyale.github.io/doc-html-translate/help/en/",
    ),
    ("FileDO", "https://serzhyale.github.io/FileDO/", "https://serzhyale.github.io/FileDO/help/en/"),
    ("STREAMS Player", "https://serzhyale.github.io/StreamsPlayer/", None),
    (
        "StreamsPlayer",
        "https://serzhyale.github.io/StreamsPlayer_Android/",
        "https://serzhyale.github.io/StreamsPlayer_Android/help/en/",
    ),
    ("OneClickRunner", "https://serzhyale.github.io/OneClickRunner/", None),
    ("Universal Agent Kit", "https://serzhyale.github.io/universal-agent-kit/", None),
    ("DeviceInfo", "https://serzhyale.github.io/DeviceInfo_Android/", "https://serzhyale.github.io/DeviceInfo_Android/help/en/"),
    ("Tourist", "https://serzhyale.github.io/Tourist_Android/", None),
    ("Filler", "https://serzhyale.github.io/Filler_Android/", None),
    ("SZA (hub)", "https://sza.od.ua", None),
]


class PageInspector(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.stack: list[str] = []
        self.unclosed_errors: list[str] = []
        self.links: list[tuple[str, str, str]] = []  # (tag, attr, value)
        self.rel_attrs: list[tuple[str, str]] = []
        self.meta_by_name: dict[str, str] = {}
        self.meta_by_prop: dict[str, list[str]] = {}
        self.canonical: list[str] = []
        self.hreflangs: dict[str, str] = {}
        self.h1_count = 0
        self.h1_texts: list[str] = []
        self.title_text = ""
        self.json_ld_blocks: list[str] = []
        self.visible_chunks: list[str] = []
        self.attr_texts: list[str] = []
        self.has_keywords_meta = False
        self.has_icon_theme_btn = False
        self.theme_btn_visible_text = ""
        self.html_lang = ""
        self.tools_grid_links: list[tuple[str, str]] = []
        self.mailto_links: list[str] = []

        self._in_title = False
        self._in_h1 = False
        self._in_script = False
        self._in_style = False
        self._in_json_ld = False
        self._in_theme_btn = False
        self._in_tools_grid = False
        self._current_tool_href = ""
        self._current_tool_name = ""
        self._in_tool_b = False
        self._buf_json_ld: list[str] = []
        self._buf_h1: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        t = tag.lower()
        amap = {k.lower(): (v if v is not None else "") for k, v in attrs}

        if t not in VOID_ELEMENTS:
            self.stack.append(t)

        if t == "html":
            self.html_lang = amap.get("lang", "")
        if t == "title":
            self._in_title = True
        if t == "h1":
            self.h1_count += 1
            self._in_h1 = True
            self._buf_h1 = []
        if t == "script":
            self._in_script = True
            if amap.get("type", "").lower() == "application/ld+json":
                self._in_json_ld = True
                self._buf_json_ld = []
            if "src" in amap:
                self.links.append(("script", "src", amap["src"]))
        if t == "style":
            self._in_style = True

        for attr_name in ("title", "alt", "aria-label"):
            if attr_name in amap and amap[attr_name]:
                self.attr_texts.append(amap[attr_name])

        if t == "meta":
            name = amap.get("name", "").lower()
            prop = amap.get("property", "").lower()
            content = amap.get("content", "")
            if name == "keywords":
                self.has_keywords_meta = True
            if name:
                self.meta_by_name[name] = content
            if prop:
                self.meta_by_prop.setdefault(prop, []).append(content)

        if t == "link":
            rel = amap.get("rel", "").lower()
            href = amap.get("href", "")
            if href:
                self.links.append(("link", "href", href))
            if rel == "canonical" and href:
                self.canonical.append(href)
            if "alternate" in rel.split() and "hreflang" in amap and href:
                self.hreflangs[amap["hreflang"]] = href

        if t == "a":
            href = amap.get("href", "")
            if href:
                self.links.append(("a", "href", href))
                if href.startswith("mailto:"):
                    self.mailto_links.append(href[7:])
            if "rel" in amap and href:
                self.rel_attrs.append((href, amap["rel"]))
            if self._in_tools_grid:
                self._current_tool_href = href
                self._current_tool_name = ""

        if t == "div" and "tools-grid" in amap.get("class", "").split():
            self._in_tools_grid = True
        if self._in_tools_grid and t == "b":
            self._in_tool_b = True

        if t == "img" and "src" in amap:
            self.links.append(("img", "src", amap["src"]))
        if t == "iframe" and "src" in amap:
            self.links.append(("iframe", "src", amap["src"]))

        if t == "button" and "theme-btn" in amap.get("class", "").split():
            self._in_theme_btn = True
            self.has_icon_theme_btn = True

    def handle_endtag(self, tag: str) -> None:
        t = tag.lower()
        if t == "title":
            self._in_title = False
        if t == "h1":
            self._in_h1 = False
            self.h1_texts.append("".join(self._buf_h1).strip())
        if t == "script":
            if self._in_json_ld:
                self.json_ld_blocks.append("".join(self._buf_json_ld))
                self._in_json_ld = False
            self._in_script = False
        if t == "style":
            self._in_style = False
        if t == "button" and self._in_theme_btn:
            self._in_theme_btn = False
        if self._in_tools_grid and t == "b":
            self._in_tool_b = False
        if self._in_tools_grid and t == "a":
            self.tools_grid_links.append((self._current_tool_name.strip(), self._current_tool_href))
        if self._in_tools_grid and t == "div":
            self._in_tools_grid = False

        if t in VOID_ELEMENTS:
            return
        while self.stack and self.stack[-1] != t and self.stack[-1] in OMITTABLE_END_TAGS:
            self.stack.pop()
        if not self.stack or self.stack[-1] != t:
            self.unclosed_errors.append(f"Mismatched closing tag </{t}>")
        else:
            self.stack.pop()

    def handle_data(self, data: str) -> None:
        if self._in_json_ld:
            self._buf_json_ld.append(data)
        if self._in_script or self._in_style:
            return
        if self._in_title:
            self.title_text += data
        if self._in_h1:
            self._buf_h1.append(data)
        if self._in_theme_btn:
            self.theme_btn_visible_text += data
        if self._in_tool_b:
            self._current_tool_name += data
        self.visible_chunks.append(data)


def script_share(text: str) -> tuple[int, int, float]:
    cyr = sum(1 for ch in text if "\u0400" <= ch <= "\u04FF")
    lat = sum(1 for ch in text if ("A" <= ch <= "Z") or ("a" <= ch <= "z"))
    total = cyr + lat
    return cyr, lat, (cyr / total if total else 0.0)


def main() -> int:
    repo = Path(__file__).resolve().parents[2]
    site = repo / "site"
    failures: list[str] = []

    if not site.is_dir():
        print("FAIL: site/ directory missing")
        return 1

    identities = json.loads((repo / "publishing" / "identities.json").read_text(encoding="utf-8"))
    site_data = json.loads((repo / "tools" / "site" / "site-data.json").read_text(encoding="utf-8"))
    origin = identities["web"]["origin"].rstrip("/")

    # Check SITE-FAMILY-MAP 1.22 catalog rows (landing + helpIndex) and KnC self-omission
    actual_family_map = [
        (row.get("tool"), row.get("url"), row.get("helpIndex"))
        for row in site_data.get("familyMap", [])
    ]
    if actual_family_map != EXPECTED_FAMILY_MAP:
        failures.append(
            f"tools/site/site-data.json familyMap does not match SITE-FAMILY-MAP 1.22 "
            f"(expected {len(EXPECTED_FAMILY_MAP)} sibling rows with landing and helpIndex URLs, got {len(actual_family_map)})"
        )
    if any((row.get("url") or "").rstrip("/") == origin for row in site_data.get("familyMap", [])):
        failures.append("tools/site/site-data.json familyMap must omit KnC itself under SITE-FAMILY-MAP section 2")

    # Check static root files
    cname_path = site / "CNAME"
    if not cname_path.is_file() or cname_path.read_text(encoding="utf-8").strip() != "knc.sza.od.ua":
        failures.append("site/CNAME must equal knc.sza.od.ua")
    if not (site / ".nojekyll").is_file():
        failures.append("site/.nojekyll missing")

    robots_path = site / "robots.txt"
    if not robots_path.is_file():
        failures.append("site/robots.txt missing")
    else:
        rtxt = robots_path.read_text(encoding="utf-8")
        if "Disallow:" in rtxt or f"Sitemap: {origin}/sitemap.xml" not in rtxt:
            failures.append("site/robots.txt must be allow-all and point to https://knc.sza.od.ua/sitemap.xml")

    # Check workflow
    wf_path = repo / ".github" / "workflows" / "pages.yml"
    if not wf_path.is_file():
        failures.append(".github/workflows/pages.yml missing")
    else:
        wft = wf_path.read_text(encoding="utf-8")
        idx_autocrlf = wft.find("core.autocrlf false")
        idx_checkout = wft.find("actions/checkout@v4")
        if idx_autocrlf < 0 or idx_checkout < 0 or idx_autocrlf > idx_checkout:
            failures.append(".github/workflows/pages.yml must run git config --global core.autocrlf false before actions/checkout@v4")
        if "needs: check" not in wft or ":web:jsBrowserDistribution" not in wft or "_site/play" not in wft:
            failures.append(".github/workflows/pages.yml deploy job must declare needs: check, build :web:jsBrowserDistribution, and stage _site/play")

    # Check web manifest & play entrypoint
    web_manifest = json.loads((repo / "web" / "src" / "jsMain" / "resources" / "manifest.webmanifest").read_text(encoding="utf-8"))
    if web_manifest.get("id") != "/play/" or not (repo / "web" / "src" / "jsMain" / "resources" / "index.html").is_file():
        failures.append("web/src/jsMain/resources must hold /play/ manifest id and index.html")

    # Check site.css width rule (ignoring CSS comments)
    site_css = re.sub(r"/\*.*?\*/", "", (site / "assets" / "site.css").read_text(encoding="utf-8"), flags=re.S)
    if "--wide" in site_css or re.search(r"\bmax-width\s*:", site_css):
        failures.append("site/assets/site.css must not set max-width or override --wide")

    # Check routes.json
    routes_path = site / "routes.json"
    if not routes_path.is_file():
        failures.append("site/routes.json missing")
        return 1
    routes_obj = json.loads(routes_path.read_text(encoding="utf-8"))

    # Expected 21 indexable pages
    expected_pages: dict[str, tuple[str, str, str]] = {}
    for g in site_data["groups"]:
        gid = g["id"]
        for loc in LOCALES:
            rpath = g[loc]
            rel = "index.html" if rpath == "/" else rpath.strip("/") + "/index.html"
            expected_pages[f"{origin}{rpath}"] = (gid, loc, rel)

    titles_seen: dict[str, str] = {}
    descs_seen: dict[str, str] = {}
    sitemap_expected = set(expected_pages.keys())

    # Inspect all 21 indexable pages + 404.html + ua/index.html
    all_html_targets = list(expected_pages.items()) + [
        (f"{origin}/404.html", ("404", "en", "404.html")),
        (f"{origin}/ua/", ("ua-stub", "uk", "ua/index.html")),
    ]

    for url, (gid, loc, rel) in all_html_targets:
        fpath = site / rel
        if not fpath.is_file():
            failures.append(f"Missing page: site/{rel}")
            continue
        raw = fpath.read_text(encoding="utf-8")
        if raw.count("<!--") != raw.count("-->"):
            failures.append(f"Unbalanced HTML comments in site/{rel}")
        if re.search(r"\{\{[^}]+\}\}|%VERSION%|&lt;version&gt;", raw):
            failures.append(f"Unrendered template placeholder in site/{rel}")

        parser = PageInspector()
        parser.feed(raw)
        parser.close()

        remaining = [t for t in parser.stack if t not in OMITTABLE_END_TAGS]
        if parser.unclosed_errors or remaining:
            failures.append(f"HTML structure errors in site/{rel}: {parser.unclosed_errors + remaining}")

        visible_text = " ".join(parser.visible_chunks)
        prose_pool = visible_text + "\n" + "\n".join(parser.attr_texts) + "\n" + parser.title_text + "\n" + parser.meta_by_name.get("description", "")

        m_ban = BANNED_PROSE_RE.search(prose_pool)
        if m_ban:
            failures.append(f"Banned release-status word '{m_ban.group(0)}' in site/{rel}")
        if "..." in visible_text or "\u2014" in visible_text or "\u2013" in visible_text:
            failures.append(f"House text style violation (... or em/en-dash) in site/{rel}")
        if EMOJI_RE.search(prose_pool):
            failures.append(f"Emoji detected in site/{rel}")
        if "utm_" in raw or "google-analytics" in raw or "googletagmanager" in raw or "api.github.com" in raw:
            failures.append(f"Disallowed tracking or api.github.com reference in site/{rel}")
        if parser.has_keywords_meta:
            failures.append(f"Disallowed <meta name='keywords'> in site/{rel}")

        # Internal link resolution
        for tag, attr, href in parser.links:
            if href.startswith(("#", "mailto:", "javascript:")):
                continue
            parts = urlsplit(href)
            if parts.scheme in ("http", "https"):
                if parts.netloc != "knc.sza.od.ua":
                    continue
                target_path = parts.path or "/"
            else:
                target_path = parts.path
            if target_path == "/play/":
                continue
            if not target_path.startswith("/"):
                failures.append(f"Relative non-root {tag} {attr}='{href}' in site/{rel}")
                continue
            cand = site / target_path.lstrip("/")
            if target_path.endswith("/"):
                cand = cand / "index.html"
            if not cand.is_file():
                failures.append(f"Broken internal link '{href}' in site/{rel}")

        # No noreferrer on owner hosts
        for href, rel_val in parser.rel_attrs:
            host = urlsplit(href).netloc.lower()
            if host in OWNER_HOSTS and "noreferrer" in rel_val.lower().split():
                failures.append(f"Disallowed rel=noreferrer on owner host link '{href}' in site/{rel}")

        if parser.has_icon_theme_btn and parser.theme_btn_visible_text.strip():
            failures.append(f"Theme button must be icon-only in site/{rel}")

        if gid == "404":
            if "noindex" not in parser.meta_by_name.get("robots", "").lower():
                failures.append("site/404.html must carry noindex")
            continue

        if gid == "ua-stub":
            if "noindex" not in parser.meta_by_name.get("robots", "").lower():
                failures.append("site/ua/index.html must carry noindex")
            if parser.canonical != [f"{origin}/uk/"]:
                failures.append("site/ua/index.html must canonicalize to https://knc.sza.od.ua/uk/")
            continue

        # 21 indexable pages checks
        if "noindex" in parser.meta_by_name.get("robots", "").lower():
            failures.append(f"Indexable page site/{rel} must not carry noindex")
        if parser.canonical != [url]:
            failures.append(f"Canonical mismatch in site/{rel}: expected [{url}], got {parser.canonical}")
        if parser.h1_count != 1:
            failures.append(f"Expected 1 <h1> in site/{rel}, got {parser.h1_count}")

        title = parser.title_text.strip()
        desc = parser.meta_by_name.get("description", "").strip()
        if not (1 <= len(title) <= 60):
            failures.append(f"Title length {len(title)} out of 1..60 in site/{rel}: '{title}'")
        if not (50 <= len(desc) <= 155):
            failures.append(f"Description length {len(desc)} out of 50..155 in site/{rel}: '{desc}'")
        if title in titles_seen:
            failures.append(f"Duplicate title '{title}' in site/{rel} and {titles_seen[title]}")
        titles_seen[title] = rel
        if desc in descs_seen:
            failures.append(f"Duplicate description '{desc}' in site/{rel} and {descs_seen[desc]}")
        descs_seen[desc] = rel

        # OG & Twitter tags
        if parser.meta_by_prop.get("og:url") != [url]:
            failures.append(f"og:url mismatch in site/{rel}")
        if parser.meta_by_prop.get("og:image") != [f"{origin}/assets/social-card.png"]:
            failures.append(f"og:image mismatch in site/{rel}")
        if parser.meta_by_name.get("twitter:card") != "summary_large_image":
            failures.append(f"twitter:card mismatch in site/{rel}")

        # Reciprocal hreflang check
        g_row = next(g for g in site_data["groups"] if g["id"] == gid)
        expected_hl = {
            "en": f"{origin}{g_row['en']}",
            "ru": f"{origin}{g_row['ru']}",
            "uk": f"{origin}{g_row['uk']}",
            "x-default": f"{origin}{g_row['en']}",
        }
        if parser.hreflangs != expected_hl:
            failures.append(f"hreflang mismatch in site/{rel}: {parser.hreflangs}")

        # Script-free language share
        cyr, lat, share = script_share(visible_text)
        if loc == "en" and share > 0.20:
            failures.append(f"English page site/{rel} has Cyrillic share {share:.2f} > 0.20")
        if loc in ("ru", "uk") and share < 0.50:
            failures.append(f"Cyrillic page site/{rel} has Cyrillic share {share:.2f} < 0.50 (cyr={cyr}, lat={lat})")

        # JSON-LD check
        if len(parser.json_ld_blocks) != 1:
            failures.append(f"Expected 1 JSON-LD block in site/{rel}, got {len(parser.json_ld_blocks)}")
        else:
            ld = json.loads(parser.json_ld_blocks[0])
            nodes = ld.get("@graph", [ld])
            if any(k in n for n in nodes for k in ("aggregateRating", "review", "softwareVersion")):
                failures.append(f"Forbidden aggregateRating/review/softwareVersion in JSON-LD of site/{rel}")
            if gid == "landing":
                app = next((n for n in nodes if n.get("@type") == "SoftwareApplication"), {})
                if app.get("@type") != "SoftwareApplication" or app.get("offers", {}).get("price") != "0":
                    failures.append(f"Landing JSON-LD invalid in site/{rel}")
            else:
                page = next((n for n in nodes if n.get("@type") == "WebPage"), {})
                if "isPartOf" not in page or not any(n.get("@type") == "BreadcrumbList" for n in nodes):
                    failures.append(f"Child JSON-LD must be WebPage with isPartOf and BreadcrumbList in site/{rel}")

        # Footer contact check on every page + family grid on landings
        if not any(link.split("?", 1)[0] == "sza@ukr.net" for link in parser.mailto_links):
            failures.append(f"Missing sza@ukr.net contact link in site/{rel}")
        if gid == "landing":
            expected_tools = [(tool, url_item) for tool, url_item, _ in EXPECTED_FAMILY_MAP]
            if parser.tools_grid_links != expected_tools:
                failures.append(f"SITE-FAMILY-MAP footer grid mismatch in site/{rel}")
            if any(href.rstrip("/") == origin for _, href in parser.tools_grid_links):
                failures.append(f"SITE-FAMILY-MAP footer grid must omit KnC itself in site/{rel}")

        # INSTALL-TRUST 1.2 check
        if gid == "install-trust":
            if "unblock" in visible_text.lower() or "разблокировать" in visible_text.lower() or "розблокувати" in visible_text.lower():
                failures.append(f"Forbidden 'Unblock' guidance in site/{rel}")
            if "Windows protected your PC" not in visible_text:
                failures.append(f"Missing Windows SmartScreen dialog quote in site/{rel}")

    # Sitemap XML check
    sm_path = site / "sitemap.xml"
    if not sm_path.is_file():
        failures.append("site/sitemap.xml missing")
    else:
        sm_text = sm_path.read_text(encoding="utf-8")
        if "<priority>" in sm_text or "<changefreq>" in sm_text:
            failures.append("site/sitemap.xml must not contain priority or changefreq")
        root = ET.fromstring(sm_text)
        ns = {"sm": "http://www.sitemaps.org/schemas/sitemap/0.9"}
        locs = [el.text.strip() for el in root.findall("sm:url/sm:loc", ns) if el.text]
        lastmods = [el.text.strip() for el in root.findall("sm:url/sm:lastmod", ns) if el.text]
        if set(locs) != sitemap_expected or len(locs) != 21:
            failures.append(f"site/sitemap.xml URL set mismatch (count={len(locs)})")
        if len(lastmods) != 21 or any(not re.match(r"^\d{4}-\d{2}-\d{2}$", lm) for lm in lastmods):
            failures.append("site/sitemap.xml lastmod invalid")

    if failures:
        for f in failures:
            print(f"FAIL: {f}")
        print(f"check-site: FAIL ({len(failures)} findings)")
        return 1

    print(f"check-site: PASS (21 pages, 2 stubs, sitemap, robots, workflow, INSTALL-TRUST, SITE-FAMILY-MAP)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
