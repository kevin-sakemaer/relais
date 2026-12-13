#!/usr/bin/env python3
"""Build Relais bilingual static GitHub Pages site and verify technical SEO."""

from __future__ import annotations

import argparse
import html
import json
import pathlib
import re
import shutil
import sys
import xml.etree.ElementTree as ET
from datetime import date
from html.parser import HTMLParser

ROOT = pathlib.Path(__file__).resolve().parent.parent
SITE_DIR = ROOT / "site"
DIST_DIR = SITE_DIR / "dist"
CUSTOM_DOMAIN = "relais.sakemaer.fr"
BASE_URL = f"https://{CUSTOM_DOMAIN}"


def read_app_version() -> tuple[str, int]:
    props_text = (ROOT / "version.properties").read_text(encoding="utf-8")
    ver_m = re.search(r"^versionName\s*=\s*(.+)$", props_text, re.M)
    code_m = re.search(r"^versionCode\s*=\s*(\d+)\s*$", props_text, re.M)
    if not ver_m or not code_m:
        raise SystemExit("Unable to read versionName / versionCode from version.properties")
    return ver_m.group(1).strip(), int(code_m.group(1))


def esc(val: object) -> str:
    return html.escape(str(val), quote=True)


def sub_version(val: str, version: str) -> str:
    return val.replace("{VERSION}", version)


def build_json_ld(data: dict, version: str) -> str:
    lang = data["lang"]
    faq_entities = [
        {
            "@type": "Question",
            "name": item["q"],
            "acceptedAnswer": {"@type": "Answer", "text": item["a"]},
        }
        for item in data["faq_items"]
    ]
    graph = [
        {
            "@type": "WebSite",
            "@id": f"{BASE_URL}/#website-{lang}",
            "url": data["canonical"],
            "name": "Relais",
            "inLanguage": lang,
            "description": data["description"],
        },
        {
            "@type": "SoftwareApplication",
            "@id": f"{BASE_URL}/#app",
            "name": "Relais",
            "applicationCategory": "CommunicationApplication",
            "applicationSubCategory": "Encrypted Mesh Messenger",
            "operatingSystem": "Android, Linux, macOS, Windows",
            "softwareVersion": version,
            "inLanguage": ["en", "fr"],
            "url": data["canonical"],
            "downloadUrl": f"https://github.com/kevin-sakemaer/relais/releases/tag/v{version}",
            "screenshot": f"{BASE_URL}/assets/img/desktop-chat.webp",
            "image": data["og_image"],
            "description": data["description"],
            "offers": {"@type": "Offer", "price": "0", "priceCurrency": "USD"},
        },
        {
            "@type": "SoftwareSourceCode",
            "name": "Relais",
            "codeRepository": "https://github.com/kevin-sakemaer/relais",
            "programmingLanguage": "Kotlin",
            "runtimePlatform": ["Android", "JVM Desktop"],
        },
        {
            "@type": "FAQPage",
            "inLanguage": lang,
            "mainEntity": faq_entities,
        },
        {
            "@type": "BreadcrumbList",
            "itemListElement": [
                {
                    "@type": "ListItem",
                    "position": 1,
                    "name": "Relais",
                    "item": f"{BASE_URL}/",
                }
            ]
            + (
                [
                    {
                        "@type": "ListItem",
                        "position": 2,
                        "name": "Français",
                        "item": f"{BASE_URL}/fr/",
                    }
                ]
                if lang == "fr"
                else []
            ),
        },
    ]
    return json.dumps({"@context": "https://schema.org", "@graph": graph}, ensure_ascii=False)


def render_page(template: str, data: dict, version: str, out_file: pathlib.Path) -> None:
    asset = data["asset_prefix"]
    manifest_href = "./manifest.webmanifest" if data["lang"] == "en" else "../manifest.webmanifest"

    metrics_html = "".join(
        f'<span><strong>{esc(m["strong"])}</strong> {esc(m["label"])}</span>' for m in data["metrics"]
    )

    screen_tabs_html = "".join(
        f'<button class="tab-btn" type="button" role="tab" aria-selected="{"true" if i == 0 else "false"}" '
        f'data-screen-src="{esc(t["src"])}" data-screen-alt="{esc(t["alt"])}">{esc(t["label"])}</button>'
        for i, t in enumerate(data["screen_tabs"])
    )

    trust_html = "".join(
        f'<div class="trust-card"><h3>{esc(t["title"])}</h3><p>{esc(t["body"])}</p></div>'
        for t in data["trust_items"]
    )

    msg_chips_html = "".join(f'<span class="mini-chip">{esc(c)}</span>' for c in data["bento_msg_chips"])

    mesh_tabs_html = "".join(
        f'<button class="mesh-tab" type="button" role="tab" aria-selected="{"true" if i == 0 else "false"}" '
        f'data-mesh-tab="{esc(m["id"])}" data-range="{esc(m["range"])}" data-bitrate="{esc(m["bitrate"])}" '
        f'data-offline="{esc(m["offline"])}" data-desc="{esc(m["desc"])}">{esc(m["label"])}</button>'
        for i, m in enumerate(data["mesh_transports"])
    )

    compare_headers_html = "".join(f"<th>{esc(h)}</th>" for h in data["compare_headers"])
    compare_rows_html = "".join(
        f"<tr><td>{esc(r['cap'])}</td><td class=\"compare-yes\">✓ {esc(r['relais'])}</td>"
        f"<td class=\"compare-no\">✕ {esc(r['other'])}</td></tr>"
        for r in data["compare_rows"]
    )

    crypto_pills_html = "".join(f'<span class="crypto-pill">{esc(p)}</span>' for p in data["crypto_pills"])

    dl_cards_html = "".join(
        f'<article class="dl-card" data-os-card="{esc(c["os"])}">'
        f'<div class="dl-head"><h3>{esc(c["name"])}</h3><span class="dl-os-tag">{esc(data["dl_detected"])}</span></div>'
        f'<p class="dl-meta">{esc(sub_version(c["desc"], version))}</p>'
        f'<div class="dl-actions">'
        f'<a class="btn btn-primary btn-sm" data-dl-primary href="{esc(sub_version(c["primary_url"], version))}" target="_blank" rel="noopener">{esc(c["primary_label"])}</a>'
        f'<a class="dl-sublink" href="{esc(sub_version(c["secondary_url"], version))}" target="_blank" rel="noopener">{esc(c["secondary_label"])}</a>'
        f"</div></article>"
        for c in data["dl_cards"]
    )

    faq_html = "".join(
        f'<details class="faq-item"><summary><span>{esc(f["q"])}</span>'
        f'<svg class="faq-chevron" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true"><polyline points="6 9 12 15 18 9"></polyline></svg>'
        f'</summary><p>{esc(f["a"])}</p></details>'
        for f in data["faq_items"]
    )

    cmdk_items_html = "".join(
        f'<button class="cmdk-item" type="button" data-cmdk-action="{esc(item["action"])}">'
        f'<span>{esc(item["label"])}</span><span class="cmdk-hint">{esc(item["hint"])}</span></button>'
        for item in data["cmdk_actions"]
    )

    first_screen = data["screen_tabs"][0]
    first_mesh = data["mesh_transports"][0]

    replacements = {
        "{{LANG}}": esc(data["lang"]),
        "{{TITLE}}": esc(sub_version(data["title"], version)),
        "{{DESCRIPTION}}": esc(sub_version(data["description"], version)),
        "{{CANONICAL}}": esc(data["canonical"]),
        "{{ALT_LANG}}": esc(data["alt_lang"]),
        "{{ALT_LABEL}}": esc(data["alt_label"]),
        "{{ALT_URL}}": esc(data["alt_url"]),
        "{{ALT_HREF}}": esc(data["alt_href"]),
        "{{ASSET_PREFIX}}": esc(asset),
        "{{MANIFEST_HREF}}": esc(manifest_href),
        "{{OG_LOCALE}}": esc(data["og_locale"]),
        "{{OG_IMAGE}}": esc(data["og_image"]),
        "{{OG_IMAGE_ALT}}": esc(data["og_image_alt"]),
        "{{JSON_LD}}": build_json_ld(data, version),
        "{{VERSION}}": esc(version),
        "{{SKIP_TO_CONTENT}}": esc(data["skip_to_content"]),
        "{{NAV_FEATURES}}": esc(data["nav_features"]),
        "{{NAV_NETWORK}}": esc(data["nav_network"]),
        "{{NAV_SECURITY}}": esc(data["nav_security"]),
        "{{NAV_DOWNLOAD}}": esc(data["nav_download"]),
        "{{NAV_FAQ}}": esc(data["nav_faq"]),
        "{{NAV_GITHUB}}": esc(data["nav_github"]),
        "{{CMDK_BTN}}": esc(data["cmdk_btn"]),
        "{{THEME_TOGGLE_LABEL}}": esc(data["theme_toggle_label"]),
        "{{MENU_TOGGLE_LABEL}}": esc(data["menu_toggle_label"]),
        "{{EYEBROW}}": esc(sub_version(data["eyebrow"], version)),
        "{{HERO_H1_PREFIX}}": esc(data["hero_h1_prefix"]),
        "{{HERO_H1_ACCENT}}": esc(data["hero_h1_accent"]),
        "{{HERO_SUB}}": esc(data["hero_sub"]),
        "{{HERO_CTA_DEFAULT}}": esc(data["hero_cta_default"]),
        "{{HERO_CTA_ANDROID}}": esc(data["hero_cta_android"]),
        "{{HERO_CTA_LINUX}}": esc(data["hero_cta_linux"]),
        "{{HERO_CTA_MACOS}}": esc(data["hero_cta_macos"]),
        "{{HERO_CTA_WINDOWS}}": esc(data["hero_cta_windows"]),
        "{{HERO_CTA_GITHUB}}": esc(data["hero_cta_github"]),
        "{{METRICS_HTML}}": metrics_html,
        "{{SCREEN_TABS_HTML}}": screen_tabs_html,
        "{{FIRST_SCREEN_SRC}}": esc(first_screen["src"]),
        "{{FIRST_SCREEN_ALT}}": esc(first_screen["alt"]),
        "{{TRUST_HTML}}": trust_html,
        "{{FEATURES_KICKER}}": esc(data["features_kicker"]),
        "{{FEATURES_TITLE}}": esc(data["features_title"]),
        "{{FEATURES_SUB}}": esc(data["features_sub"]),
        "{{BENTO_MSG_BADGE}}": esc(data["bento_msg_badge"]),
        "{{BENTO_MSG_TITLE}}": esc(data["bento_msg_title"]),
        "{{BENTO_MSG_BODY}}": esc(data["bento_msg_body"]),
        "{{BENTO_MSG_CHIPS_HTML}}": msg_chips_html,
        "{{BENTO_MESH_BADGE}}": esc(data["bento_mesh_badge"]),
        "{{BENTO_MESH_TITLE}}": esc(data["bento_mesh_title"]),
        "{{BENTO_MESH_BODY}}": esc(data["bento_mesh_body"]),
        "{{MESH_TABS_HTML}}": mesh_tabs_html,
        "{{MESH_NODE_YOU}}": esc(data["mesh_node_you"]),
        "{{MESH_NODE_RADIO}}": esc(data["mesh_node_radio"]),
        "{{MESH_NODE_RELAY}}": esc(data["mesh_node_relay"]),
        "{{MESH_NODE_PEER}}": esc(data["mesh_node_peer"]),
        "{{MESH_LBL_RANGE}}": esc(data["mesh_lbl_range"]),
        "{{MESH_LBL_BITRATE}}": esc(data["mesh_lbl_bitrate"]),
        "{{MESH_LBL_MODE}}": esc(data["mesh_lbl_mode"]),
        "{{FIRST_MESH_DESC}}": esc(first_mesh["desc"]),
        "{{FIRST_MESH_RANGE}}": esc(first_mesh["range"]),
        "{{FIRST_MESH_BITRATE}}": esc(first_mesh["bitrate"]),
        "{{FIRST_MESH_OFFLINE}}": esc(first_mesh["offline"]),
        "{{BENTO_VOICE_BADGE}}": esc(data["bento_voice_badge"]),
        "{{BENTO_VOICE_TITLE}}": esc(data["bento_voice_title"]),
        "{{BENTO_VOICE_BODY}}": esc(data["bento_voice_body"]),
        "{{BENTO_MAP_BADGE}}": esc(data["bento_map_badge"]),
        "{{BENTO_MAP_TITLE}}": esc(data["bento_map_title"]),
        "{{BENTO_MAP_BODY}}": esc(data["bento_map_body"]),
        "{{BENTO_VAULT_BADGE}}": esc(data["bento_vault_badge"]),
        "{{BENTO_VAULT_TITLE}}": esc(data["bento_vault_title"]),
        "{{BENTO_VAULT_BODY}}": esc(data["bento_vault_body"]),
        "{{BENTO_UX_BADGE}}": esc(data["bento_ux_badge"]),
        "{{BENTO_UX_TITLE}}": esc(data["bento_ux_title"]),
        "{{BENTO_UX_BODY}}": esc(data["bento_ux_body"]),
        "{{SEC_KICKER}}": esc(data["sec_kicker"]),
        "{{SEC_TITLE}}": esc(data["sec_title"]),
        "{{SEC_SUB}}": esc(data["sec_sub"]),
        "{{COMPARE_HEADERS_HTML}}": compare_headers_html,
        "{{COMPARE_ROWS_HTML}}": compare_rows_html,
        "{{CRYPTO_PILLS_HTML}}": crypto_pills_html,
        "{{DL_KICKER}}": esc(data["dl_kicker"]),
        "{{DL_TITLE}}": esc(sub_version(data["dl_title"], version)),
        "{{DL_SUB}}": esc(data["dl_sub"]),
        "{{DL_CARDS_HTML}}": dl_cards_html,
        "{{VERIFY_LABEL}}": esc(data["verify_label"]),
        "{{VERIFY_COPY}}": esc(data["verify_copy"]),
        "{{VERIFY_COPIED}}": esc(data["verify_copied"]),
        "{{FAQ_KICKER}}": esc(data["faq_kicker"]),
        "{{FAQ_TITLE}}": esc(data["faq_title"]),
        "{{FAQ_HTML}}": faq_html,
        "{{FOOTER_TAGLINE}}": esc(data["footer_tagline"]),
        "{{FOOTER_ATTRIBUTION}}": esc(data["footer_attribution"]),
        "{{FOOTER_RELEASES}}": esc(data["footer_releases"]),
        "{{FOOTER_ISSUES}}": esc(data["footer_issues"]),
        "{{FOOTER_PACKAGING}}": esc(data["footer_packaging"]),
        "{{FOOTER_SWITCH_LANG}}": esc(data["footer_switch_lang"]),
        "{{CMDK_PLACEHOLDER}}": esc(data["cmdk_placeholder"]),
        "{{CMDK_ITEMS_HTML}}": cmdk_items_html,
    }
    out = template
    for k, v in replacements.items():
        out = out.replace(k, v)

    leftover = re.findall(r"\{\{[A-Z0-9_]+\}\}", out)
    if leftover:
        raise SystemExit(f"Unreplaced template placeholders in {out_file}: {leftover}")

    out_file.parent.mkdir(parents=True, exist_ok=True)
    out_file.write_text(out, encoding="utf-8")


class SeoInspector(HTMLParser):
    def __init__(self) -> None:
        super().__init__()
        self.html_lang: str | None = None
        self.title = ""
        self._in_title = False
        self.h1_count = 0
        self.metas: list[dict[str, str]] = []
        self.links: list[dict[str, str]] = []
        self.imgs: list[dict[str, str]] = []
        self.scripts: list[dict[str, str]] = []
        self.json_lds: list[str] = []
        self._in_jsonld = False
        self._jsonld_buf: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        ad = {k.lower(): (v or "") for k, v in attrs}
        if tag == "html":
            self.html_lang = ad.get("lang")
        elif tag == "title":
            self._in_title = True
        elif tag == "h1":
            self.h1_count += 1
        elif tag == "meta":
            self.metas.append(ad)
        elif tag == "link":
            self.links.append(ad)
        elif tag == "img":
            self.imgs.append(ad)
        elif tag == "script":
            self.scripts.append(ad)
            if ad.get("type") == "application/ld+json":
                self._in_jsonld = True
                self._jsonld_buf = []

    def handle_endtag(self, tag: str) -> None:
        if tag == "title":
            self._in_title = False
        elif tag == "script" and self._in_jsonld:
            self._in_jsonld = False
            self.json_lds.append("".join(self._jsonld_buf))

    def handle_data(self, data: str) -> None:
        if self._in_title:
            self.title += data
        elif self._in_jsonld:
            self._jsonld_buf.append(data)


def verify_dist(version: str) -> None:
    pages = [
        (DIST_DIR / "index.html", "en", f"{BASE_URL}/"),
        (DIST_DIR / "fr/index.html", "fr", f"{BASE_URL}/fr/"),
    ]
    for page_path, expected_lang, expected_canonical in pages:
        assert page_path.is_file(), f"Missing {page_path}"
        p = SeoInspector()
        p.feed(page_path.read_text(encoding="utf-8"))

        assert p.html_lang == expected_lang, f"{page_path}: expected lang={expected_lang}, got {p.html_lang}"
        assert 35 <= len(p.title.strip()) <= 68, f"{page_path}: title length {len(p.title.strip())} out of 35..68"
        assert p.h1_count == 1, f"{page_path}: expected 1 <h1>, got {p.h1_count}"

        desc = next((m["content"] for m in p.metas if m.get("name") == "description"), "")
        assert 110 <= len(desc) <= 165, f"{page_path}: meta description length {len(desc)} out of 110..165"

        robots = next((m["content"] for m in p.metas if m.get("name") == "robots"), "")
        assert "index" in robots and "follow" in robots, f"{page_path}: bad robots meta: {robots}"

        canonical = next((l["href"] for l in p.links if l.get("rel") == "canonical"), "")
        assert canonical == expected_canonical, f"{page_path}: canonical {canonical} != {expected_canonical}"

        hreflangs = {l.get("hreflang"): l.get("href") for l in p.links if l.get("rel") == "alternate" and l.get("hreflang")}
        assert hreflangs == {
            "en": f"{BASE_URL}/",
            "fr": f"{BASE_URL}/fr/",
            "x-default": f"{BASE_URL}/",
        }, f"{page_path}: asymmetric hreflang {hreflangs}"

        og_props = {m.get("property"): m.get("content") for m in p.metas if m.get("property")}
        for req in ("og:title", "og:description", "og:url", "og:image"):
            assert og_props.get(req), f"{page_path}: missing {req}"
        tw_card = next((m["content"] for m in p.metas if m.get("name") == "twitter:card"), "")
        assert tw_card == "summary_large_image", f"{page_path}: twitter:card={tw_card}"

        assert len(p.json_lds) == 1, f"{page_path}: expected 1 JSON-LD block"
        ld = json.loads(p.json_lds[0])
        types = {node.get("@type"): node for node in ld["@graph"]}
        for req_type in ("WebSite", "SoftwareApplication", "SoftwareSourceCode", "FAQPage", "BreadcrumbList"):
            assert req_type in types, f"{page_path}: missing schema {req_type}"
        assert types["SoftwareApplication"]["softwareVersion"] == version
        assert len(types["FAQPage"]["mainEntity"]) >= 6

        for img in p.imgs:
            src = img.get("src", "")
            assert img.get("alt"), f"{page_path}: image {src} missing alt"
            assert img.get("width", "").isdigit() and img.get("height", "").isdigit(), f"{page_path}: {src} missing explicit dimensions"
            if src.startswith("."):
                resolved = (page_path.parent / src).resolve()
                assert resolved.is_file(), f"{page_path}: broken img {src} -> {resolved}"

        for s in p.scripts:
            src = s.get("src", "")
            if src.startswith("."):
                assert (page_path.parent / src).resolve().is_file(), f"{page_path}: missing script {src}"

        for l in p.links:
            href = l.get("href", "")
            if href.startswith(".") and not href.endswith("/"):
                assert (page_path.parent / href).resolve().is_file(), f"{page_path}: missing linked file {href}"

    robots_txt = (DIST_DIR / "robots.txt").read_text(encoding="utf-8")
    assert f"Sitemap: {BASE_URL}/sitemap.xml" in robots_txt

    sitemap_tree = ET.fromstring((DIST_DIR / "sitemap.xml").read_text(encoding="utf-8"))
    locs = [el.text for el in sitemap_tree.findall(".//{http://www.sitemaps.org/schemas/sitemap/0.9}loc")]
    assert locs == [f"{BASE_URL}/", f"{BASE_URL}/fr/"], f"Unexpected sitemap <loc> entries: {locs}"

    assert (DIST_DIR / ".nojekyll").is_file()
    cname_val = (DIST_DIR / "CNAME").read_text(encoding="utf-8").strip()
    assert cname_val == CUSTOM_DOMAIN, f"Unexpected CNAME: {cname_val}"
    manifest_data = json.loads((DIST_DIR / "manifest.webmanifest").read_text(encoding="utf-8"))
    assert manifest_data.get("start_url") == "/", f"Unexpected manifest start_url: {manifest_data.get('start_url')}"
    for icon in manifest_data.get("icons", []):
        icon_src = icon.get("src", "").lstrip("/")
        assert icon_src and (DIST_DIR / icon_src).is_file(), f"Missing manifest icon: {icon_src}"
    not_found_html = (DIST_DIR / "404.html").read_text(encoding="utf-8")
    assert "/relais/" not in not_found_html, "404.html still contains /relais/ subpath links"
    print(f"SEO & SITE VERIFY OK (v{version}): {BASE_URL}/, /fr/, CNAME, JSON-LD, hreflang, sitemap.xml, robots.txt, and all assets valid.")


def build() -> str:
    version, _ = read_app_version()
    if DIST_DIR.exists():
        shutil.rmtree(DIST_DIR)
    DIST_DIR.mkdir(parents=True, exist_ok=True)

    shutil.copytree(SITE_DIR / "assets", DIST_DIR / "assets")
    template = (SITE_DIR / "templates/index.html").read_text(encoding="utf-8")

    en_data = json.loads((SITE_DIR / "data/en.json").read_text(encoding="utf-8"))
    fr_data = json.loads((SITE_DIR / "data/fr.json").read_text(encoding="utf-8"))

    render_page(template, en_data, version, DIST_DIR / "index.html")
    render_page(template, fr_data, version, DIST_DIR / "fr/index.html")
    shutil.copy2(SITE_DIR / "templates/404.html", DIST_DIR / "404.html")

    (DIST_DIR / ".nojekyll").write_text("", encoding="utf-8")
    (DIST_DIR / "CNAME").write_text(f"{CUSTOM_DOMAIN}\n", encoding="utf-8")
    (DIST_DIR / "robots.txt").write_text(
        f"User-agent: *\nAllow: /\nSitemap: {BASE_URL}/sitemap.xml\n",
        encoding="utf-8",
    )

    manifest = {
        "name": "Relais — Encrypted Mesh Messenger",
        "short_name": "Relais",
        "start_url": "/",
        "display": "standalone",
        "background_color": "#070d0e",
        "theme_color": "#0e6565",
        "icons": [
            {"src": "/assets/img/icon-512.png", "sizes": "512x512", "type": "image/png"},
            {"src": "/assets/img/relais-icon.svg", "sizes": "any", "type": "image/svg+xml"},
        ],
    }
    (DIST_DIR / "manifest.webmanifest").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    today = date.today().isoformat()
    sitemap = f"""<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"
        xmlns:xhtml="http://www.w3.org/1999/xhtml">
  <url>
    <loc>{BASE_URL}/</loc>
    <lastmod>{today}</lastmod>
    <changefreq>weekly</changefreq>
    <priority>1.0</priority>
    <xhtml:link rel="alternate" hreflang="en" href="{BASE_URL}/" />
    <xhtml:link rel="alternate" hreflang="fr" href="{BASE_URL}/fr/" />
    <xhtml:link rel="alternate" hreflang="x-default" href="{BASE_URL}/" />
  </url>
  <url>
    <loc>{BASE_URL}/fr/</loc>
    <lastmod>{today}</lastmod>
    <changefreq>weekly</changefreq>
    <priority>0.9</priority>
    <xhtml:link rel="alternate" hreflang="en" href="{BASE_URL}/" />
    <xhtml:link rel="alternate" hreflang="fr" href="{BASE_URL}/fr/" />
    <xhtml:link rel="alternate" hreflang="x-default" href="{BASE_URL}/" />
  </url>
</urlset>
"""
    (DIST_DIR / "sitemap.xml").write_text(sitemap, encoding="utf-8")
    return version


def main() -> int:
    parser = argparse.ArgumentParser(description="Build & verify Relais GitHub Pages site")
    parser.add_argument("--verify", action="store_true", help="Run automated SEO and asset integrity verification")
    args = parser.parse_args()

    version = build()
    if args.verify:
        verify_dist(version)
    else:
        print(f"Built site/dist for Relais v{version}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
