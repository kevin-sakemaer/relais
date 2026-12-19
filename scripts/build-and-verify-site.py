#!/usr/bin/env python3
"""Build Relais bilingual multi-page static site and verify technical SEO & factual invariants."""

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
from urllib.parse import urlsplit

ROOT = pathlib.Path(__file__).resolve().parent.parent
SITE_DIR = ROOT / "site"
DIST_DIR = SITE_DIR / "dist"
CUSTOM_DOMAIN = "relais.sakemaer.fr"
BASE_URL = f"https://{CUSTOM_DOMAIN}"
EM_DASH = "\u2014"


def read_app_version() -> tuple[str, int]:
    props_text = (ROOT / "version.properties").read_text(encoding="utf-8")
    ver_m = re.search(r"^versionName\s*=\s*(.+)$", props_text, re.M)
    code_m = re.search(r"^versionCode\s*=\s*(\d+)\s*$", props_text, re.M)
    if not ver_m or not code_m:
        raise SystemExit("Unable to read versionName / versionCode from version.properties")
    return ver_m.group(1).strip(), int(code_m.group(1))


def esc(val: object) -> str:
    return html.escape(str(val), quote=True)


SHOWCASE_SIZES = "(max-width: 768px) calc(100vw - 54px), min(994px, calc(100vw - 64px))"
MOBILE_SHOWCASE_SIZES = "(max-width: 768px) 280px, 310px"


def build_responsive_srcset(src: str, mobile: bool = False) -> str:
    if not src.endswith(".webp"):
        return ""
    stem = src[:-5]
    if mobile:
        return f"{stem}-360.webp 360w, {src} 540w"
    candidates = [f"{stem}-640.webp 640w", f"{stem}-960.webp 960w", f"{src} 1280w"]
    return ", ".join(candidates)


def render_os_icon(os_key: str) -> str:
    icons = {
        "android": (
            '<svg class="dl-os-icon" width="22" height="22" viewBox="0 0 24 24" fill="none" '
            'stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'
            '<path d="M5 10v7a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-7"></path>'
            '<path d="M7 10a5 5 0 0 1 10 0Z"></path>'
            '<path d="M8.5 5.5 7 3M15.5 5.5 17 3"></path>'
            '<circle cx="10" cy="8" r="0.6" fill="currentColor"></circle>'
            '<circle cx="14" cy="8" r="0.6" fill="currentColor"></circle></svg>'
        ),
        "linux": (
            '<svg class="dl-os-icon" width="22" height="22" viewBox="0 0 24 24" fill="none" '
            'stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'
            '<rect x="3" y="4" width="18" height="16" rx="3"></rect>'
            '<path d="m7 9 3 3-3 3M12 15h5"></path></svg>'
        ),
        "macos": (
            '<svg class="dl-os-icon" width="22" height="22" viewBox="0 0 24 24" fill="none" '
            'stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'
            '<rect x="3" y="4" width="18" height="12" rx="2.5"></rect>'
            '<path d="M2 20h20M9 16l-.5 4M15 16l.5 4"></path></svg>'
        ),
        "windows": (
            '<svg class="dl-os-icon" width="22" height="22" viewBox="0 0 24 24" fill="none" '
            'stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'
            '<rect x="3" y="3" width="8" height="8" rx="1"></rect>'
            '<rect x="13" y="3" width="8" height="8" rx="1"></rect>'
            '<rect x="3" y="13" width="8" height="8" rx="1"></rect>'
            '<rect x="13" y="13" width="8" height="8" rx="1"></rect></svg>'
        ),
    }
    return icons.get(os_key, "")


def minify_css(raw: str) -> str:
    no_comments = re.sub(r"/\*.*?\*/", "", raw, flags=re.S)
    collapsed = re.sub(r"\s+", " ", no_comments)
    collapsed = re.sub(r"\s*([{};:,>~])\s*", r"\1", collapsed)
    collapsed = re.sub(r";}", "}", collapsed)
    return collapsed.strip()


def sub_version(val: str, version: str) -> str:
    return val.replace("{VERSION}", version)


def route_to_out_file(canonical_url: str) -> pathlib.Path:
    rel = urlsplit(canonical_url).path.lstrip("/")
    if not rel:
        return DIST_DIR / "index.html"
    return DIST_DIR / rel.rstrip("/") / "index.html"


def build_hreflang_links(en_url: str, fr_url: str) -> str:
    return "\n".join(
        [
            f'  <link rel="alternate" hreflang="en" href="{esc(en_url)}">',
            f'  <link rel="alternate" hreflang="fr" href="{esc(fr_url)}">',
            f'  <link rel="alternate" hreflang="x-default" href="{esc(en_url)}">',
        ]
    )


def render_breadcrumbs(items: list[tuple[str, str | None]]) -> str:
    parts = []
    for idx, (label, href) in enumerate(items):
        if idx > 0:
            parts.append('<span aria-hidden="true">/</span>')
        if href:
            parts.append(f'<a href="{esc(href)}">{esc(label)}</a>')
        else:
            parts.append(f'<span aria-current="page">{esc(label)}</span>')
    return f'<nav class="breadcrumbs" aria-label="Breadcrumb">{"".join(parts)}</nav>'


def render_faq_section(kicker: str, title: str, items: list[dict], section_id: str | None = None) -> str:
    id_attr = f' id="{esc(section_id)}"' if section_id else ""
    faq_html = "".join(
        f'<details class="faq-item"><summary><span>{esc(item["q"])}</span>'
        f'<svg class="faq-chevron" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true"><polyline points="6 9 12 15 18 9"></polyline></svg>'
        f'</summary><p>{esc(item["a"])}</p></details>'
        for item in items
    )
    return (
        f'<section{id_attr} class="section">'
        f'<div class="container">'
        f'<div class="section-header"><span class="section-kicker">{esc(kicker)}</span><h2>{esc(title)}</h2></div>'
        f'<div class="faq-list">{faq_html}</div>'
        f"</div></section>"
    )


def render_sources_box(title: str, sources: list[dict]) -> str:
    lis = "".join(
        f'<li><a href="{esc(s["url"])}" target="_blank" rel="noopener">{esc(s["label"])}</a>'
        f'<span class="source-publisher">{esc(s["publisher"])}</span></li>'
        for s in sources
    )
    return f'<div class="sources-box"><h3>{esc(title)}</h3><ul class="sources-list">{lis}</ul></div>'


def render_home_content(site: dict, cmp_data: dict, version: str) -> str:
    h = site["home"]
    lang = site["lang"]
    metrics_html = "".join(f'<span><strong>{esc(m["strong"])}</strong> {esc(m["label"])}</span>' for m in h["metrics"])
    screen_tabs_html = "".join(
        f'<button class="tab-btn" type="button" role="tab" aria-selected="{"true" if i == 0 else "false"}" '
        f'data-screen-src="{esc(t["src"])}" data-screen-srcset="{esc(build_responsive_srcset(t["src"]))}" '
        f'data-screen-alt="{esc(t["alt"])}">{esc(t["label"])}</button>'
        for i, t in enumerate(h["screen_tabs"])
    )
    first_screen = h["screen_tabs"][0]
    mobile_tabs_html = "".join(
        f'<button class="tab-btn" type="button" role="tab" aria-selected="{"true" if i == 0 else "false"}" '
        f'data-screen-src="{esc(t["src"])}" data-screen-srcset="{esc(build_responsive_srcset(t["src"], mobile=True))}" '
        f'data-screen-alt="{esc(t["alt"])}">{esc(t["label"])}</button>'
        for i, t in enumerate(h["mobile_screen_tabs"])
    )
    first_mobile_screen = h["mobile_screen_tabs"][0]
    trust_html = "".join(
        f'<div class="trust-card"><h2>{esc(t["title"])}</h2><p>{esc(t["body"])}</p></div>'
        for t in h["trust_items"]
    )
    cards_html = []
    for card in h["cards"]:
        extra = ""
        if card.get("visual") == "voice":
            extra = (
                '<div class="voice-bars" aria-hidden="true">'
                '<span style="height:32%"></span><span style="height:68%"></span><span style="height:92%"></span>'
                '<span style="height:54%"></span><span style="height:82%"></span><span style="height:40%"></span>'
                '<span style="height:76%"></span><span style="height:100%"></span><span style="height:60%"></span>'
                '<span style="height:46%"></span><span style="height:88%"></span><span style="height:50%"></span>'
                "</div>"
            )
        elif card.get("chips"):
            chips = "".join(f'<span class="mini-chip">{esc(c)}</span>' for c in card["chips"])
            extra = f'<div class="mini-chips">{chips}</div>'
        style = ' style="grid-column: 1 / -1;"' if card["span"] == "span-12" else ""
        cards_html.append(
            f'<article class="bento-card {esc(card["span"])}"{style}>'
            f'<span class="card-badge">{esc(card["badge"])}</span>'
            f'<h3>{esc(card["title"])}</h3>'
            f'<p>{esc(card["body"])}</p>{extra}</article>'
        )

    cmp_prefix = "/compare" if lang == "en" else "/fr/comparer"
    cmp_cards_html = "".join(
        f'<a class="compare-card" href="{esc(cmp_prefix)}/{esc(p["slug"])}/">'
        f'<span class="card-badge">{esc(p["name"])}</span>'
        f'<h3>{esc(p["h1"])}</h3>'
        f'<p>{esc(p["card_summary"])}</p>'
        f'<span class="compare-card-cta">{esc(cmp_data["hub"]["read_more"])} &rarr;</span>'
        f"</a>"
        for p in cmp_data["pages"]
    )
    cmp_cards_html += (
        f'<a class="compare-card" href="{esc(site["compare_href"])}">'
        f'<span class="card-badge">{esc(site["nav_compare"])}</span>'
        f'<h3>{esc(cmp_data["hub"]["h1"])}</h3>'
        f'<p>{esc(h["compare_all_cta"])}</p>'
        f'<span class="compare-card-cta">{esc(h["compare_all_cta"])} &rarr;</span>'
        f"</a>"
    )

    dl_cards_parts = []
    for c in h["dl_cards"]:
        tone = c.get("status_tone", "tested")
        if tone not in ("tested", "experimental"):
            tone = "tested"
        specs_html = "".join(f'<span class="dl-spec-pill">{esc(sp)}</span>' for sp in c["specs"])
        sec_url = sub_version(c["secondary_url"], version)
        if c.get("secondary_is_anchor"):
            sec_link = (
                f'<a class="dl-sublink" href="{esc(sec_url)}" data-open-install-notes>'
                f'{esc(c["secondary_label"])} &darr;</a>'
            )
        else:
            sec_link = (
                f'<a class="dl-sublink" href="{esc(sec_url)}" target="_blank" rel="noopener">'
                f'{esc(c["secondary_label"])} &rarr;</a>'
            )
        dl_cards_parts.append(
            f'<article class="dl-card" data-os-card="{esc(c["os"])}">'
            f'<div class="dl-recommended-bar">{esc(h["dl_detected"])}</div>'
            f'<div class="dl-head">'
            f'<div class="dl-title-group">{render_os_icon(c["os"])}<h3>{esc(c["name"])}</h3></div>'
            f'<span class="dl-status dl-status--{tone}">{esc(c["status_label"])}</span>'
            f'</div>'
            f'<div class="dl-specs">{specs_html}</div>'
            f'<p class="dl-meta">{esc(sub_version(c["desc"], version))}</p>'
            f'<div class="dl-actions">'
            f'<a class="btn btn-primary btn-sm" data-dl-primary href="{esc(sub_version(c["primary_url"], version))}" target="_blank" rel="noopener">{esc(c["primary_label"])}</a>'
            f'{sec_link}'
            f'</div></article>'
        )
    dl_cards_html = "".join(dl_cards_parts)

    return f"""
    <section class="hero">
      <div class="container">
        <div class="eyebrow-pill">
          <span class="pulse-dot" aria-hidden="true"></span>
          <span>{esc(sub_version(h["eyebrow"], version))}</span>
        </div>
        <h1>{esc(h["h1_prefix"])}<span class="text-gradient">{esc(h["h1_accent"])}</span></h1>
        <p class="hero-sub">{esc(h["sub"])}</p>
        <div class="hero-cta-row">
          <a id="hero-primary-dl" class="btn btn-primary btn-lg" href="#download"
             data-label-android="{esc(h["cta_android"])}"
             data-label-linux="{esc(h["cta_linux"])}"
             data-label-macos="{esc(h["cta_macos"])}"
             data-label-windows="{esc(h["cta_windows"])}">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"></path>
              <polyline points="7 10 12 15 17 10"></polyline>
              <line x1="12" y1="15" x2="12" y2="3"></line>
            </svg>
            <span data-hero-dl-label>{esc(h["cta_default"])}</span>
          </a>
          <a class="btn btn-secondary btn-lg" href="{esc(site["how_it_works_href"])}">{esc(h["cta_secondary"])} &rarr;</a>
        </div>
        <div class="hero-metrics">{metrics_html}</div>
        <div class="showcase-mode-bar">
          <div class="device-switch" role="group" aria-label="{esc(h["showcase_device_label"])}">
            <button class="device-switch-btn" type="button" data-device-switch="desktop" aria-pressed="true">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <rect x="2" y="3" width="20" height="14" rx="2"></rect>
                <path d="M8 21h8M12 17v4"></path>
              </svg>
              <span>{esc(h["showcase_desktop_label"])}</span>
            </button>
            <button class="device-switch-btn" type="button" data-device-switch="mobile" aria-pressed="false">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <rect x="5" y="2" width="14" height="20" rx="2.5"></rect>
                <line x1="12" y1="18" x2="12.01" y2="18"></line>
              </svg>
              <span>{esc(h["showcase_mobile_label"])}</span>
            </button>
          </div>
        </div>
        <div class="showcase-shell">
          <div class="showcase-panel showcase-panel--desktop">
            <div class="showcase-frame">
              <div class="showcase-toolbar">
                <div class="window-dots" aria-hidden="true"><span></span><span></span><span></span></div>
                <div class="showcase-tabs" role="tablist" aria-label="{esc(h["showcase_desktop_label"])}">{screen_tabs_html}</div>
                <span class="mono" style="font-size:0.75rem;color:var(--muted);">v{esc(version)}</span>
              </div>
              <div class="showcase-viewport">
                <img class="showcase-img" src="{esc(first_screen["src"])}" srcset="{esc(build_responsive_srcset(first_screen["src"]))}" sizes="{esc(SHOWCASE_SIZES)}" alt="{esc(first_screen["alt"])}" width="1280" height="800" fetchpriority="high">
              </div>
            </div>
          </div>
          <div class="showcase-panel showcase-panel--mobile">
            <div class="showcase-frame showcase-frame--mobile">
              <div class="showcase-toolbar">
                <div class="showcase-tabs" role="tablist" aria-label="{esc(h["showcase_mobile_label"])}">{mobile_tabs_html}</div>
                <span class="mono" style="font-size:0.75rem;color:var(--muted);">v{esc(version)}</span>
              </div>
              <div class="showcase-viewport showcase-viewport--mobile">
                <div class="phone-bezel">
                  <div class="phone-notch" aria-hidden="true"></div>
                  <img class="showcase-img" src="{esc(first_mobile_screen["src"])}" srcset="{esc(build_responsive_srcset(first_mobile_screen["src"], mobile=True))}" sizes="{esc(MOBILE_SHOWCASE_SIZES)}" alt="{esc(first_mobile_screen["alt"])}" width="540" height="1200" decoding="async">
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>

    <section class="section" style="padding-top:26px;padding-bottom:36px;">
      <div class="container">
        <div class="trust-grid">{trust_html}</div>
      </div>
    </section>

    <section id="features" class="section">
      <div class="container">
        <div class="section-header">
          <span class="section-kicker">{esc(h["features_kicker"])}</span>
          <h2>{esc(h["features_title"])}</h2>
          <p>{esc(h["features_sub"])}</p>
        </div>
        <div class="bento-grid">{"".join(cards_html)}</div>
      </div>
    </section>

    <section class="section">
      <div class="container">
        <div class="section-header">
          <span class="section-kicker">{esc(h["compare_kicker"])}</span>
          <h2>{esc(h["compare_title"])}</h2>
          <p>{esc(h["compare_sub"])}</p>
        </div>
        <div class="compare-cards-grid">{cmp_cards_html}</div>
        <div class="tech-callout" style="margin-top:24px;">
          <div>
            <span class="section-kicker" style="margin-bottom:6px;">{esc(h["tech_kicker"])}</span>
            <h3>{esc(h["tech_title"])}</h3>
            <p>{esc(h["tech_body"])}</p>
          </div>
          <a class="btn btn-secondary btn-lg" href="{esc(site["how_it_works_href"])}">{esc(h["tech_cta"])} &rarr;</a>
        </div>
      </div>
    </section>

    <section id="download" class="section">
      <div class="container">
        <div class="section-header">
          <span class="section-kicker">{esc(h["dl_kicker"])}</span>
          <h2>{esc(sub_version(h["dl_title"], version))}</h2>
          <p>{esc(h["dl_sub"])}</p>
        </div>
        <div class="download-grid">{dl_cards_html}</div>
        <div class="verify-box">
          <div>
            <strong style="display:block;font-size:0.9rem;margin-bottom:4px;">{esc(h["verify_label"])}</strong>
            <code class="verify-cmd">sha256sum -c SHA256SUMS.txt</code>
          </div>
          <div class="verify-actions">
            <a class="dl-sublink" href="{esc(sub_version(h["verify_all_checksums_url"], version))}" target="_blank" rel="noopener">{esc(h["verify_all_checksums_label"])}</a>
            <a class="dl-sublink" href="{esc(sub_version(h["verify_all_releases_url"], version))}" target="_blank" rel="noopener">{esc(h["verify_all_releases_label"])}</a>
            <button class="btn btn-secondary btn-sm" type="button" data-copy-text="sha256sum -c SHA256SUMS.txt" data-copied-label="{esc(h["verify_copied"])}">{esc(h["verify_copy"])}</button>
          </div>
        </div>
        <details id="install-notes" class="install-notes-box">
          <summary>
            <span>{esc(h["install_notes_summary"])}</span>
            <svg class="faq-chevron" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true"><polyline points="6 9 12 15 18 9"></polyline></svg>
          </summary>
          <div class="install-notes-body">
            <p>{h["install_notes_macos"]}</p>
            <div class="install-cmd-row">
              <code class="verify-cmd">xattr -cr /Applications/Relais.app</code>
              <button class="btn btn-secondary btn-sm" type="button" data-copy-text="xattr -cr /Applications/Relais.app" data-copied-label="{esc(h["verify_copied"])}">{esc(h["verify_copy"])}</button>
            </div>
            <p style="margin-top:12px;">{h["install_notes_windows"]}</p>
          </div>
        </details>
      </div>
    </section>

    {render_faq_section(h["faq_kicker"], h["faq_title"], h["faq_items"], section_id="faq")}
    """


def render_how_it_works_content(site: dict, version: str) -> str:
    t = site["how_it_works"]
    breadcrumbs = render_breadcrumbs([(site["footer_home"], site["home_href"]), (t["crumb_label"], None)])

    spec_cards = []
    for sp in t["specs"]:
        lis = "".join(f"<li>{item}</li>" for item in sp["items"])
        spec_cards.append(
            f'<article class="spec-card"><span class="card-badge">{esc(sp["badge"])}</span>'
            f'<h2>{esc(sp["title"])}</h2><ul class="clean-list">{lis}</ul></article>'
        )

    mesh_tabs_html = "".join(
        f'<button class="mesh-tab" type="button" role="tab" aria-selected="{"true" if i == 0 else "false"}" '
        f'data-mesh-tab="{esc(m["id"])}" data-range="{esc(m["range"])}" data-bitrate="{esc(m["bitrate"])}" '
        f'data-offline="{esc(m["offline"])}" data-desc="{esc(m["desc"])}">{esc(m["label"])}</button>'
        for i, m in enumerate(t["mesh_transports"])
    )
    first_mesh = t["mesh_transports"][0]
    limits_lis = "".join(f"<li>{item}</li>" for item in t["limits_items"])

    return f"""
    <section class="page-hero">
      <div class="container">
        {breadcrumbs}
        <span class="section-kicker">{esc(t["kicker"])}</span>
        <h1>{esc(t["h1"])}</h1>
        <p class="hero-sub">{esc(t["sub"])}</p>
        <div class="verified-pill"><span class="pulse-dot" aria-hidden="true"></span><span>{esc(sub_version(t["verified_badge"], version))}</span></div>
      </div>
    </section>

    <section class="section">
      <div class="container">
        <div class="spec-grid">{"".join(spec_cards)}</div>
      </div>
    </section>

    <section id="network" class="section" style="padding-top:12px;">
      <div class="container">
        <div class="section-header">
          <span class="section-kicker">{esc(t["mesh_kicker"])}</span>
          <h2>{esc(t["mesh_title"])}</h2>
          <p>{esc(t["mesh_body"])}</p>
        </div>
        <article class="bento-card">
          <div class="mesh-tabs" role="tablist">{mesh_tabs_html}</div>
          <div class="mesh-diagram-wrap">
            <svg class="mesh-svg" viewBox="0 0 520 135" fill="none" role="img" aria-label="{esc(t["mesh_title"])}">
              <path data-mesh-path="lan" d="M74 68 C160 22, 360 22, 446 68" stroke="#2de0a7" stroke-width="3.2" stroke-linecap="round"/>
              <path data-mesh-path="ble" d="M74 68 L260 32 L446 68" stroke="#25494d" stroke-width="1.6" stroke-opacity="0.45" stroke-dasharray="5 5"/>
              <path data-mesh-path="lora" d="M74 68 C145 112, 200 112, 260 105 C320 112, 375 112, 446 68" stroke="#25494d" stroke-width="1.6" stroke-opacity="0.45"/>
              <path data-mesh-path="tcp" d="M74 68 L260 68 L446 68" stroke="#25494d" stroke-width="1.6" stroke-opacity="0.45"/>
              <path data-mesh-path="prop" d="M74 68 Q260 140 446 68" stroke="#25494d" stroke-width="1.6" stroke-opacity="0.45" stroke-dasharray="3 4"/>
              <rect x="14" y="46" width="118" height="44" rx="12" fill="#0e191c" stroke="#7ad4d3" stroke-opacity="0.45"/>
              <text x="73" y="72" text-anchor="middle" fill="#ecf4f4" font-size="12" font-family="Inter, sans-serif" font-weight="600">{esc(t["mesh_node_you"])}</text>
              <rect x="200" y="12" width="120" height="36" rx="10" fill="#0e191c" stroke="#7ad4d3" stroke-opacity="0.3"/>
              <text x="260" y="34" text-anchor="middle" fill="#98b0b2" font-size="11" font-family="JetBrains Mono, monospace">{esc(t["mesh_node_radio"])}</text>
              <rect x="200" y="88" width="120" height="36" rx="10" fill="#0e191c" stroke="#7ad4d3" stroke-opacity="0.3"/>
              <text x="260" y="110" text-anchor="middle" fill="#98b0b2" font-size="11" font-family="JetBrains Mono, monospace">{esc(t["mesh_node_relay"])}</text>
              <rect x="388" y="46" width="118" height="44" rx="12" fill="#0e191c" stroke="#2de0a7" stroke-opacity="0.55"/>
              <text x="447" y="72" text-anchor="middle" fill="#ecf4f4" font-size="12" font-family="Inter, sans-serif" font-weight="600">{esc(t["mesh_node_peer"])}</text>
            </svg>
            <p id="mesh-spec-desc" style="margin:6px 0 0;font-size:0.86rem;color:var(--muted);">{esc(first_mesh["desc"])}</p>
            <div class="mesh-readout">
              <div><span>{esc(t["mesh_lbl_range"])}</span><strong id="mesh-spec-range">{esc(first_mesh["range"])}</strong></div>
              <div><span>{esc(t["mesh_lbl_bitrate"])}</span><strong id="mesh-spec-bitrate">{esc(first_mesh["bitrate"])}</strong></div>
              <div><span>{esc(t["mesh_lbl_mode"])}</span><strong id="mesh-spec-offline">{esc(first_mesh["offline"])}</strong></div>
            </div>
          </div>
        </article>
      </div>
    </section>

    <section class="section" style="padding-top:12px;">
      <div class="container" style="display:grid;gap:20px;">
        <div class="limits-box">
          <h3>{esc(t["limits_title"])}</h3>
          <p style="margin:0 0 12px;color:var(--muted);">{esc(t["limits_sub"])}</p>
          <ul class="clean-list">{limits_lis}</ul>
        </div>
        {render_sources_box(t["sources_title"], t["sources"])}
      </div>
    </section>

    {render_faq_section(t["faq_kicker"], t["faq_title"], t["faq_items"])}
    """


def render_cell(cell: dict) -> str:
    tone = cell.get("tone", "info")
    if tone not in ("yes", "partial", "no", "info"):
        tone = "info"
    return f'<td><span class="status-pill status-{tone}">{esc(cell["badge"])}</span><span class="cell-detail">{esc(cell["detail"])}</span></td>'


def render_compare_hub_content(site: dict, cmp_data: dict) -> str:
    hub = cmp_data["hub"]
    lang = site["lang"]
    prefix = "/compare" if lang == "en" else "/fr/comparer"
    breadcrumbs = render_breadcrumbs([(site["footer_home"], site["home_href"]), (hub["crumb_label"], None)])

    headers_html = "".join(f"<th>{esc(h)}</th>" for h in hub["matrix_headers"])
    rows_html = "".join(
        f"<tr><td><strong>{esc(r['criterion'])}</strong></td>{''.join(render_cell(c) for c in r['cells'])}</tr>"
        for r in hub["matrix_rows"]
    )
    cards_html = "".join(
        f'<a class="compare-card" href="{esc(prefix)}/{esc(p["slug"])}/">'
        f'<span class="card-badge">{esc(p["name"])}</span>'
        f'<h3>{esc(p["h1"])}</h3>'
        f'<p>{esc(p["card_summary"])}</p>'
        f'<span class="compare-card-cta">{esc(hub["read_more"])} &rarr;</span>'
        f"</a>"
        for p in cmp_data["pages"]
    )
    return f"""
    <section class="page-hero">
      <div class="container">
        {breadcrumbs}
        <span class="section-kicker">{esc(hub["kicker"])}</span>
        <h1>{esc(hub["h1"])}</h1>
        <p class="hero-sub">{esc(hub["sub"])}</p>
        <div class="verified-pill"><span class="pulse-dot" aria-hidden="true"></span><span>{esc(hub["verified_badge"])}</span></div>
      </div>
    </section>

    <section class="section">
      <div class="container">
        <div class="compare-wrap">
          <table class="compare-table" style="min-width:860px;">
            <thead><tr>{headers_html}</tr></thead>
            <tbody>{rows_html}</tbody>
          </table>
        </div>
        <p class="compare-matrix-note">{esc(hub["matrix_note"])}</p>
      </div>
    </section>

    <section class="section" style="padding-top:12px;">
      <div class="container">
        <div class="section-header"><h2>{esc(hub["cards_title"])}</h2></div>
        <div class="compare-cards-grid">{cards_html}</div>
        <div style="margin-top:26px;">{render_sources_box(hub["sources_title"], hub["sources"])}</div>
      </div>
    </section>
    """


def render_compare_detail_content(site: dict, cmp_data: dict, page: dict) -> str:
    hub = cmp_data["hub"]
    lang = site["lang"]
    prefix = "/compare" if lang == "en" else "/fr/comparer"
    breadcrumbs = render_breadcrumbs(
        [(site["footer_home"], site["home_href"]), (hub["crumb_label"], site["compare_href"]), (page["h1"], None)]
    )
    pills_nav = "".join(
        f'<a class="compare-pill-link" href="{esc(prefix)}/{esc(p["slug"])}/"'
        f'{" aria-current=\"page\"" if p["slug"] == page["slug"] else ""}>{esc(p["name"])}</a>'
        for p in cmp_data["pages"]
    )
    headers_html = "".join(f"<th>{esc(h)}</th>" for h in page["headers"])
    rows_html = "".join(
        f"<tr><td><strong>{esc(r['criterion'])}</strong></td>{render_cell(r['relais'])}{render_cell(r['other'])}</tr>"
        for r in page["rows"]
    )
    comp_title = f'Where {page["name"]} excels' if lang == "en" else f'Les points forts de {page["name"]}'
    rel_title = "Where Relais excels" if lang == "en" else "Les points forts de Relais"
    decision_title = "Which one should you choose?" if lang == "en" else "Lequel choisir ?"
    faq_kicker = "Comparison FAQ" if lang == "en" else "Questions fréquentes"
    faq_title = f'{page["h1"]}: Key Facts' if lang == "en" else f'{page["h1"]} : Réponses factuelles'
    sources_title = "Official primary sources" if lang == "en" else "Sources officielles"

    comp_lis = "".join(f"<li>{esc(x)}</li>" for x in page["competitor_strengths"])
    rel_lis = "".join(f"<li>{esc(x)}</li>" for x in page["relais_strengths"])

    return f"""
    <section class="page-hero">
      <div class="container">
        {breadcrumbs}
        <span class="section-kicker">{esc(hub["kicker"])}</span>
        <h1>{esc(page["h1"])}</h1>
        <p class="hero-sub">{esc(page["sub"])}</p>
        <div class="compare-pills-nav">{pills_nav}</div>
      </div>
    </section>

    <section class="section">
      <div class="container" style="display:grid;gap:24px;">
        <div class="compare-wrap">
          <table class="compare-table">
            <thead><tr>{headers_html}</tr></thead>
            <tbody>{rows_html}</tbody>
          </table>
        </div>

        <div class="versus-grid">
          <article class="versus-card">
            <h2>{esc(comp_title)}</h2>
            <ul class="clean-list">{comp_lis}</ul>
          </article>
          <article class="versus-card">
            <h2>{esc(rel_title)}</h2>
            <ul class="clean-list">{rel_lis}</ul>
          </article>
        </div>

        <article class="decision-box">
          <h2>{esc(decision_title)}</h2>
          <ul class="clean-list">
            <li><strong>{esc(page["name"])}:</strong> {esc(page["when_other"])}</li>
            <li><strong>Relais:</strong> {esc(page["when_relais"])}</li>
          </ul>
          <div class="hero-cta-row" style="justify-content:flex-start;margin:18px 0 0;">
            <a class="btn btn-primary btn-sm" href="{esc(site["download_href"])}">{esc(site["nav_download"])} Relais</a>
            <a class="btn btn-secondary btn-sm" href="{esc(site["how_it_works_href"])}">{esc(site["nav_how_it_works"])}</a>
            <a class="btn btn-secondary btn-sm" href="{esc(site["compare_href"])}">{esc(site["footer_compare_all"])}</a>
          </div>
        </article>

        {render_sources_box(sources_title, page["sources"])}
      </div>
    </section>

    {render_faq_section(faq_kicker, faq_title, page["faq_items"])}
    """


def build_json_ld(
    page_kind: str,
    site: dict,
    title: str,
    description: str,
    canonical: str,
    breadcrumbs: list[tuple[str, str]],
    version: str,
    faq_items: list[dict] | None = None,
) -> str:
    lang = site["lang"]
    graph: list[dict] = [
        {
            "@type": "WebSite",
            "@id": f"{BASE_URL}/#website-{lang}",
            "url": f"{BASE_URL}{site['home_href']}",
            "name": "Relais",
            "inLanguage": lang,
            "description": site["home"]["description"],
        },
        {
            "@type": "BreadcrumbList",
            "itemListElement": [
                {"@type": "ListItem", "position": idx + 1, "name": name, "item": url}
                for idx, (name, url) in enumerate(breadcrumbs)
            ],
        },
    ]

    if page_kind == "home":
        graph.append(
            {
                "@type": "SoftwareApplication",
                "@id": f"{BASE_URL}/#app",
                "name": "Relais",
                "applicationCategory": "CommunicationApplication",
                "applicationSubCategory": "Encrypted Mesh Messenger",
                "operatingSystem": "Android, Linux, macOS, Windows",
                "softwareVersion": version,
                "inLanguage": ["en", "fr"],
                "url": canonical,
                "downloadUrl": f"https://github.com/kevin-sakemaer/relais/releases/tag/v{version}",
                "screenshot": f"{BASE_URL}/assets/img/desktop-chat.webp",
                "image": site["og_image"],
                "description": description,
                "offers": {"@type": "Offer", "price": "0", "priceCurrency": "USD"},
            }
        )
        graph.append(
            {
                "@type": "SoftwareSourceCode",
                "name": "Relais",
                "codeRepository": "https://github.com/kevin-sakemaer/relais",
                "programmingLanguage": "Kotlin",
                "runtimePlatform": ["Android", "JVM Desktop"],
            }
        )
    elif page_kind == "tech":
        graph.append(
            {
                "@type": "TechArticle",
                "headline": title,
                "description": description,
                "inLanguage": lang,
                "url": canonical,
                "image": site["og_image"],
                "proficiencyLevel": "Intermediate",
                "about": {"@id": f"{BASE_URL}/#app"},
            }
        )
    elif page_kind == "compare_hub":
        graph.append(
            {
                "@type": "CollectionPage",
                "name": title,
                "description": description,
                "inLanguage": lang,
                "url": canonical,
            }
        )
    elif page_kind == "compare_detail":
        graph.append(
            {
                "@type": "Article",
                "headline": title,
                "description": description,
                "inLanguage": lang,
                "url": canonical,
                "image": site["og_image"],
                "about": {"@id": f"{BASE_URL}/#app"},
            }
        )

    if faq_items:
        graph.append(
            {
                "@type": "FAQPage",
                "inLanguage": lang,
                "mainEntity": [
                    {
                        "@type": "Question",
                        "name": item["q"],
                        "acceptedAnswer": {"@type": "Answer", "text": item["a"]},
                    }
                    for item in faq_items
                ],
            }
        )

    return json.dumps({"@context": "https://schema.org", "@graph": graph}, ensure_ascii=False)


def render_page(
    template: str,
    inline_css: str,
    site: dict,
    cmp_data: dict,
    version: str,
    title: str,
    description: str,
    canonical: str,
    en_url: str,
    fr_url: str,
    alt_href: str,
    og_type: str,
    extra_head: str,
    json_ld: str,
    page_content: str,
    out_file: pathlib.Path,
) -> None:
    lang = site["lang"]
    cmp_prefix = "/compare" if lang == "en" else "/fr/comparer"
    footer_cmp_links = "".join(
        f'<li><a href="{esc(cmp_prefix)}/{esc(p["slug"])}/">Relais vs {esc(p["name"])}</a></li>'
        for p in cmp_data["pages"]
    )
    cmdk_items = "".join(
        f'<button class="cmdk-item" type="button" data-cmdk-action="{esc(item["action"])}">'
        f'<span>{esc(item["label"])}</span><span class="cmdk-hint">{esc(item["hint"])}</span></button>'
        for item in site["cmdk_actions"]
    )

    replacements = {
        "{{LANG}}": esc(lang),
        "{{TITLE}}": esc(sub_version(title, version)),
        "{{DESCRIPTION}}": esc(sub_version(description, version)),
        "{{CANONICAL}}": esc(canonical),
        "{{HREFLANG_LINKS}}": build_hreflang_links(en_url, fr_url),
        "{{OG_TYPE}}": esc(og_type),
        "{{OG_LOCALE}}": esc(site["og_locale"]),
        "{{OG_LOCALE_ALT}}": esc(site["og_locale_alt"]),
        "{{OG_IMAGE}}": esc(site["og_image"]),
        "{{OG_IMAGE_ALT}}": esc(site["og_image_alt"]),
        "{{EXTRA_HEAD}}": extra_head,
        "{{INLINE_CSS}}": inline_css,
        "{{JSON_LD}}": json_ld,
        "{{HOME_HREF}}": esc(site["home_href"]),
        "{{HOW_IT_WORKS_HREF}}": esc(site["how_it_works_href"]),
        "{{COMPARE_HREF}}": esc(site["compare_href"]),
        "{{DOWNLOAD_HREF}}": esc(site["download_href"]),
        "{{SKIP_TO_CONTENT}}": esc(site["skip_to_content"]),
        "{{NAV_ARIA_LABEL}}": esc(site["nav_aria_label"]),
        "{{NAV_FEATURES}}": esc(site["nav_features"]),
        "{{NAV_HOW_IT_WORKS}}": esc(site["nav_how_it_works"]),
        "{{NAV_COMPARE}}": esc(site["nav_compare"]),
        "{{NAV_DOWNLOAD}}": esc(site["nav_download"]),
        "{{NAV_FAQ}}": esc(site["nav_faq"]),
        "{{NAV_GITHUB}}": esc(site["nav_github"]),
        "{{CMDK_BTN}}": esc(site["cmdk_btn"]),
        "{{ALT_HREF}}": esc(alt_href),
        "{{ALT_LANG}}": esc(site["alt_lang"]),
        "{{ALT_LABEL}}": esc(site["alt_label"]),
        "{{THEME_TOGGLE_LABEL}}": esc(site["theme_toggle_label"]),
        "{{MENU_TOGGLE_LABEL}}": esc(site["menu_toggle_label"]),
        "{{PAGE_CONTENT}}": page_content,
        "{{FOOTER_TAGLINE}}": esc(site["footer_tagline"]),
        "{{FOOTER_ATTRIBUTION}}": esc(site["footer_attribution"]),
        "{{FOOTER_COL_EXPLORE}}": esc(site["footer_col_explore"]),
        "{{FOOTER_COL_COMPARE}}": esc(site["footer_col_compare"]),
        "{{FOOTER_HOME}}": esc(site["footer_home"]),
        "{{FOOTER_COMPARE_ALL}}": esc(site["footer_compare_all"]),
        "{{FOOTER_RELEASES}}": esc(site["footer_releases"]),
        "{{FOOTER_DISCUSSIONS}}": esc(site["footer_discussions"]),
        "{{FOOTER_ISSUES}}": esc(site["footer_issues"]),
        "{{FOOTER_COMPARE_LINKS_HTML}}": footer_cmp_links,
        "{{FOOTER_SWITCH_LANG}}": esc(site["footer_switch_lang"]),
        "{{CMDK_PLACEHOLDER}}": esc(site["cmdk_placeholder"]),
        "{{CMDK_ITEMS_HTML}}": cmdk_items,
    }
    out = template
    for k, v in replacements.items():
        out = out.replace(k, v)

    leftover = re.findall(r"\{\{[A-Z0-9_]+\}\}", out)
    if leftover:
        raise SystemExit(f"Unreplaced template placeholders in {out_file}: {leftover}")
    if EM_DASH in out:
        raise SystemExit(f"Forbidden em-dash ({EM_DASH!r}) detected in {out_file}")

    out_file.parent.mkdir(parents=True, exist_ok=True)
    out_file.write_text(out, encoding="utf-8")


class SeoInspector(HTMLParser):
    def __init__(self) -> None:
        super().__init__()
        self.html_lang: str | None = None
        self.title = ""
        self._in_title = False
        self.h1_count = 0
        self.heading_levels: list[int] = []
        self.metas: list[dict[str, str]] = []
        self.links: list[dict[str, str]] = []
        self.anchors: list[dict[str, str]] = []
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
        elif tag in ("h1", "h2", "h3", "h4", "h5", "h6"):
            level = int(tag[1])
            self.heading_levels.append(level)
            if tag == "h1":
                self.h1_count += 1
        elif tag == "meta":
            self.metas.append(ad)
        elif tag == "link":
            self.links.append(ad)
        elif tag == "a":
            self.anchors.append(ad)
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


def resolve_local_asset(page_path: pathlib.Path, raw_url: str) -> pathlib.Path | None:
    path = urlsplit(raw_url).path
    if not path:
        return None
    if path.startswith("/"):
        candidate = DIST_DIR / path.lstrip("/")
    else:
        candidate = (page_path.parent / path).resolve()
    if candidate.is_dir() or raw_url.endswith("/") or "#" in raw_url and path.endswith("/"):
        idx = candidate / "index.html"
        return idx if idx.is_file() else candidate
    return candidate


def expected_manifest(version: str) -> list[dict]:
    en = json.loads((SITE_DIR / "data/en.json").read_text(encoding="utf-8"))
    fr = json.loads((SITE_DIR / "data/fr.json").read_text(encoding="utf-8"))
    cmp_en = json.loads((SITE_DIR / "data/compare-en.json").read_text(encoding="utf-8"))
    cmp_fr = json.loads((SITE_DIR / "data/compare-fr.json").read_text(encoding="utf-8"))

    pages = [
        {
            "file": DIST_DIR / "index.html",
            "lang": "en",
            "canonical": en["home"]["canonical"],
            "en_url": en["home"]["canonical"],
            "fr_url": fr["home"]["canonical"],
            "required_schemas": ("WebSite", "SoftwareApplication", "SoftwareSourceCode", "FAQPage", "BreadcrumbList"),
        },
        {
            "file": DIST_DIR / "fr/index.html",
            "lang": "fr",
            "canonical": fr["home"]["canonical"],
            "en_url": en["home"]["canonical"],
            "fr_url": fr["home"]["canonical"],
            "required_schemas": ("WebSite", "SoftwareApplication", "SoftwareSourceCode", "FAQPage", "BreadcrumbList"),
        },
        {
            "file": DIST_DIR / "how-it-works/index.html",
            "lang": "en",
            "canonical": en["how_it_works"]["canonical"],
            "en_url": en["how_it_works"]["canonical"],
            "fr_url": fr["how_it_works"]["canonical"],
            "required_schemas": ("WebSite", "TechArticle", "FAQPage", "BreadcrumbList"),
        },
        {
            "file": DIST_DIR / "fr/fonctionnement/index.html",
            "lang": "fr",
            "canonical": fr["how_it_works"]["canonical"],
            "en_url": en["how_it_works"]["canonical"],
            "fr_url": fr["how_it_works"]["canonical"],
            "required_schemas": ("WebSite", "TechArticle", "FAQPage", "BreadcrumbList"),
        },
        {
            "file": DIST_DIR / "compare/index.html",
            "lang": "en",
            "canonical": cmp_en["hub"]["canonical"],
            "en_url": cmp_en["hub"]["canonical"],
            "fr_url": cmp_fr["hub"]["canonical"],
            "required_schemas": ("WebSite", "CollectionPage", "BreadcrumbList"),
        },
        {
            "file": DIST_DIR / "fr/comparer/index.html",
            "lang": "fr",
            "canonical": cmp_fr["hub"]["canonical"],
            "en_url": cmp_en["hub"]["canonical"],
            "fr_url": cmp_fr["hub"]["canonical"],
            "required_schemas": ("WebSite", "CollectionPage", "BreadcrumbList"),
        },
    ]

    for p_en, p_fr in zip(cmp_en["pages"], cmp_fr["pages"]):
        en_canon = f'{BASE_URL}/compare/{p_en["slug"]}/'
        fr_canon = f'{BASE_URL}/fr/comparer/{p_fr["slug"]}/'
        pages.append(
            {
                "file": route_to_out_file(en_canon),
                "lang": "en",
                "canonical": en_canon,
                "en_url": en_canon,
                "fr_url": fr_canon,
                "required_schemas": ("WebSite", "Article", "FAQPage", "BreadcrumbList"),
            }
        )
        pages.append(
            {
                "file": route_to_out_file(fr_canon),
                "lang": "fr",
                "canonical": fr_canon,
                "en_url": en_canon,
                "fr_url": fr_canon,
                "required_schemas": ("WebSite", "Article", "FAQPage", "BreadcrumbList"),
            }
        )
    return pages


def verify_dist(version: str) -> None:
    pages = expected_manifest(version)
    assert len(pages) == 16, f"Expected 16 bilingual pages, got {len(pages)}"

    seen_titles: set[str] = set()
    seen_descs: set[str] = set()
    expected_locs: list[str] = []

    for spec in pages:
        page_path: pathlib.Path = spec["file"]
        assert page_path.is_file(), f"Missing {page_path}"
        raw_html = page_path.read_text(encoding="utf-8")
        assert EM_DASH not in raw_html, f"{page_path}: contains forbidden em-dash"
        assert "fonts.googleapis.com" not in raw_html and "fonts.gstatic.com" not in raw_html, (
            f"{page_path}: must self-host fonts without external Google Fonts requests"
        )
        assert not re.findall(r"\{\{[A-Z0-9_]+\}\}", raw_html), f"{page_path}: unreplaced template markers"

        p = SeoInspector()
        p.feed(raw_html)

        title = p.title.strip()
        assert p.html_lang == spec["lang"], f"{page_path}: expected lang={spec['lang']}, got {p.html_lang}"
        assert 35 <= len(title) <= 68, f"{page_path}: title length {len(title)} out of 35..68 ({title!r})"
        assert title not in seen_titles, f"Duplicate <title>: {title!r}"
        seen_titles.add(title)
        assert p.h1_count == 1, f"{page_path}: expected 1 <h1>, got {p.h1_count}"
        for prev_lvl, next_lvl in zip(p.heading_levels, p.heading_levels[1:]):
            assert next_lvl <= prev_lvl + 1, (
                f"{page_path}: non-sequential heading jump h{prev_lvl} -> h{next_lvl}"
            )

        desc = next((m["content"] for m in p.metas if m.get("name") == "description"), "")
        assert 110 <= len(desc) <= 165, f"{page_path}: meta description length {len(desc)} out of 110..165 ({desc!r})"
        assert desc not in seen_descs, f"Duplicate meta description: {desc!r}"
        seen_descs.add(desc)

        robots = next((m["content"] for m in p.metas if m.get("name") == "robots"), "")
        assert "index" in robots and "follow" in robots, f"{page_path}: bad robots meta: {robots}"

        canonical = next((l["href"] for l in p.links if l.get("rel") == "canonical"), "")
        assert canonical == spec["canonical"], f"{page_path}: canonical {canonical} != {spec['canonical']}"
        expected_locs.append(canonical)

        hreflangs = {l.get("hreflang"): l.get("href") for l in p.links if l.get("rel") == "alternate" and l.get("hreflang")}
        assert hreflangs == {
            "en": spec["en_url"],
            "fr": spec["fr_url"],
            "x-default": spec["en_url"],
        }, f"{page_path}: asymmetric hreflang {hreflangs}"

        og_props = {m.get("property"): m.get("content") for m in p.metas if m.get("property")}
        for req in ("og:title", "og:description", "og:url", "og:image"):
            assert og_props.get(req), f"{page_path}: missing {req}"
        tw_card = next((m["content"] for m in p.metas if m.get("name") == "twitter:card"), "")
        assert tw_card == "summary_large_image", f"{page_path}: twitter:card={tw_card}"

        assert len(p.json_lds) == 1, f"{page_path}: expected 1 JSON-LD block"
        ld = json.loads(p.json_lds[0])
        types = {node.get("@type"): node for node in ld["@graph"]}
        for req_type in spec["required_schemas"]:
            assert req_type in types, f"{page_path}: missing schema {req_type}"
        if "SoftwareApplication" in types:
            assert types["SoftwareApplication"]["softwareVersion"] == version

        for img in p.imgs:
            src = img.get("src", "")
            is_decorative = img.get("aria-hidden") == "true"
            if is_decorative:
                assert img.get("alt") == "", f"{page_path}: decorative image {src} must use empty alt"
            else:
                assert img.get("alt"), f"{page_path}: image {src} missing alt"
            assert img.get("width", "").isdigit() and img.get("height", "").isdigit(), f"{page_path}: {src} missing dimensions"
            if src.startswith("/") or src.startswith("."):
                resolved = resolve_local_asset(page_path, src)
                assert resolved and resolved.is_file(), f"{page_path}: broken img {src} -> {resolved}"
            for entry in img.get("srcset", "").split(","):
                cand = entry.strip().split(" ")[0]
                if cand.startswith("/") or cand.startswith("."):
                    resolved = resolve_local_asset(page_path, cand)
                    assert resolved and resolved.is_file(), f"{page_path}: broken srcset {cand} -> {resolved}"

        for s in p.scripts:
            src = s.get("src", "")
            if src.startswith("/") or src.startswith("."):
                resolved = resolve_local_asset(page_path, src)
                assert resolved and resolved.is_file(), f"{page_path}: missing script {src}"

        for l in p.links:
            href = l.get("href", "")
            if (href.startswith("/") or href.startswith(".")) and l.get("rel") not in ("canonical", "alternate"):
                resolved = resolve_local_asset(page_path, href)
                assert resolved and resolved.is_file(), f"{page_path}: missing linked file {href}"
            for entry in l.get("imagesrcset", "").split(","):
                cand = entry.strip().split(" ")[0]
                if cand.startswith("/") or cand.startswith("."):
                    resolved = resolve_local_asset(page_path, cand)
                    assert resolved and resolved.is_file(), f"{page_path}: broken imagesrcset {cand} -> {resolved}"

        for a in p.anchors:
            href = a.get("href", "")
            if not href or href.startswith("#") or href.startswith("http"):
                continue
            resolved = resolve_local_asset(page_path, href)
            assert resolved and resolved.is_file(), f"{page_path}: broken internal anchor {href} -> {resolved}"

    robots_txt = (DIST_DIR / "robots.txt").read_text(encoding="utf-8")
    assert f"Sitemap: {BASE_URL}/sitemap.xml" in robots_txt

    sitemap_tree = ET.fromstring((DIST_DIR / "sitemap.xml").read_text(encoding="utf-8"))
    locs = [el.text for el in sitemap_tree.findall(".//{http://www.sitemaps.org/schemas/sitemap/0.9}loc")]
    assert locs == expected_locs, f"Unexpected sitemap <loc> count/entries: {len(locs)} vs {len(expected_locs)}"

    assert (DIST_DIR / ".nojekyll").is_file()
    cname_val = (DIST_DIR / "CNAME").read_text(encoding="utf-8").strip()
    assert cname_val == CUSTOM_DOMAIN, f"Unexpected CNAME: {cname_val}"

    manifest_raw = (DIST_DIR / "manifest.webmanifest").read_text(encoding="utf-8")
    assert EM_DASH not in manifest_raw, "manifest.webmanifest contains forbidden em-dash"
    manifest_data = json.loads(manifest_raw)
    assert manifest_data.get("start_url") == "/"
    for icon in manifest_data.get("icons", []):
        icon_src = icon.get("src", "").lstrip("/")
        assert icon_src and (DIST_DIR / icon_src).is_file(), f"Missing manifest icon: {icon_src}"

    not_found_html = (DIST_DIR / "404.html").read_text(encoding="utf-8")
    assert EM_DASH not in not_found_html, "404.html contains forbidden em-dash"
    assert "/relais/" not in not_found_html, "404.html still contains /relais/ subpath links"

    print(
        f"SEO & SITE VERIFY OK (v{version}): 16 bilingual pages, zero em-dashes, "
        f"CNAME, JSON-LD, hreflang, internal links, sitemap.xml, robots.txt, and all assets valid."
    )


def build() -> str:
    version, _ = read_app_version()
    if DIST_DIR.exists():
        shutil.rmtree(DIST_DIR)
    DIST_DIR.mkdir(parents=True, exist_ok=True)

    shutil.copytree(SITE_DIR / "assets", DIST_DIR / "assets")
    layout = (SITE_DIR / "templates/layout.html").read_text(encoding="utf-8")
    inline_css = minify_css((SITE_DIR / "assets/styles.css").read_text(encoding="utf-8"))
    for font_ref in re.findall(r"url\((?:\"|\')?(/assets/fonts/[^)\"\']+)", inline_css):
        font_file = DIST_DIR / font_ref.lstrip("/")
        if not font_file.is_file():
            raise SystemExit(f"Missing self-hosted font referenced by CSS: {font_ref}")

    en = json.loads((SITE_DIR / "data/en.json").read_text(encoding="utf-8"))
    fr = json.loads((SITE_DIR / "data/fr.json").read_text(encoding="utf-8"))
    cmp_en = json.loads((SITE_DIR / "data/compare-en.json").read_text(encoding="utf-8"))
    cmp_fr = json.loads((SITE_DIR / "data/compare-fr.json").read_text(encoding="utf-8"))

    sitemap_pairs: list[tuple[str, str, str]] = []  # (loc, en_alt, fr_alt)

    # 1. Home pages (EN & FR)
    for site, cmp_d in ((en, cmp_en), (fr, cmp_fr)):
        h = site["home"]
        en_c, fr_c = en["home"]["canonical"], fr["home"]["canonical"]
        json_ld = build_json_ld(
            "home",
            site,
            sub_version(h["title"], version),
            sub_version(h["description"], version),
            h["canonical"],
            [(site["footer_home"], f"{BASE_URL}{site['home_href']}")],
            version,
            h["faq_items"],
        )
        preload = (
            '  <link rel="preload" as="image" media="(min-width: 769px)" href="/assets/img/desktop-chat.webp" '
            f'imagesrcset="{esc(build_responsive_srcset("/assets/img/desktop-chat.webp"))}" '
            f'imagesizes="{esc(SHOWCASE_SIZES)}" fetchpriority="high">\n'
            '  <link rel="preload" as="image" media="(max-width: 768px)" href="/assets/img/mobile-chats.webp" '
            f'imagesrcset="{esc(build_responsive_srcset("/assets/img/mobile-chats.webp", mobile=True))}" '
            f'imagesizes="{esc(MOBILE_SHOWCASE_SIZES)}" fetchpriority="high">'
        )
        render_page(
            layout,
            inline_css,
            site,
            cmp_d,
            version,
            h["title"],
            h["description"],
            h["canonical"],
            en_c,
            fr_c,
            h["alt_href"],
            "website",
            preload,
            json_ld,
            render_home_content(site, cmp_d, version),
            route_to_out_file(h["canonical"]),
        )
    sitemap_pairs.append((en["home"]["canonical"], en["home"]["canonical"], fr["home"]["canonical"]))
    sitemap_pairs.append((fr["home"]["canonical"], en["home"]["canonical"], fr["home"]["canonical"]))

    # 2. Technical How It Works pages (EN & FR)
    for site, cmp_d in ((en, cmp_en), (fr, cmp_fr)):
        t = site["how_it_works"]
        en_c, fr_c = en["how_it_works"]["canonical"], fr["how_it_works"]["canonical"]
        json_ld = build_json_ld(
            "tech",
            site,
            t["title"],
            t["description"],
            t["canonical"],
            [(site["footer_home"], f"{BASE_URL}{site['home_href']}"), (t["crumb_label"], t["canonical"])],
            version,
            t["faq_items"],
        )
        render_page(
            layout,
            inline_css,
            site,
            cmp_d,
            version,
            t["title"],
            t["description"],
            t["canonical"],
            en_c,
            fr_c,
            t["alt_href"],
            "article",
            "",
            json_ld,
            render_how_it_works_content(site, version),
            route_to_out_file(t["canonical"]),
        )
    sitemap_pairs.append((en["how_it_works"]["canonical"], en["how_it_works"]["canonical"], fr["how_it_works"]["canonical"]))
    sitemap_pairs.append((fr["how_it_works"]["canonical"], en["how_it_works"]["canonical"], fr["how_it_works"]["canonical"]))

    # 3. Compare Hub pages (EN & FR)
    for site, cmp_d in ((en, cmp_en), (fr, cmp_fr)):
        hub = cmp_d["hub"]
        en_c, fr_c = cmp_en["hub"]["canonical"], cmp_fr["hub"]["canonical"]
        json_ld = build_json_ld(
            "compare_hub",
            site,
            hub["title"],
            hub["description"],
            hub["canonical"],
            [(site["footer_home"], f"{BASE_URL}{site['home_href']}"), (hub["crumb_label"], hub["canonical"])],
            version,
        )
        render_page(
            layout,
            inline_css,
            site,
            cmp_d,
            version,
            hub["title"],
            hub["description"],
            hub["canonical"],
            en_c,
            fr_c,
            hub["alt_href"],
            "website",
            "",
            json_ld,
            render_compare_hub_content(site, cmp_d),
            route_to_out_file(hub["canonical"]),
        )
    sitemap_pairs.append((cmp_en["hub"]["canonical"], cmp_en["hub"]["canonical"], cmp_fr["hub"]["canonical"]))
    sitemap_pairs.append((cmp_fr["hub"]["canonical"], cmp_en["hub"]["canonical"], cmp_fr["hub"]["canonical"]))

    # 4. 5 Comparison Detail pairs (10 pages)
    for p_en, p_fr in zip(cmp_en["pages"], cmp_fr["pages"]):
        en_c = f'{BASE_URL}/compare/{p_en["slug"]}/'
        fr_c = f'{BASE_URL}/fr/comparer/{p_fr["slug"]}/'
        for site, cmp_d, p, canon, alt_href in (
            (en, cmp_en, p_en, en_c, f'/fr/comparer/{p_fr["slug"]}/'),
            (fr, cmp_fr, p_fr, fr_c, f'/compare/{p_en["slug"]}/'),
        ):
            json_ld = build_json_ld(
                "compare_detail",
                site,
                p["title"],
                p["description"],
                canon,
                [
                    (site["footer_home"], f"{BASE_URL}{site['home_href']}"),
                    (cmp_d["hub"]["crumb_label"], f"{BASE_URL}{site['compare_href']}"),
                    (p["h1"], canon),
                ],
                version,
                p["faq_items"],
            )
            render_page(
                layout,
                inline_css,
                site,
                cmp_d,
                version,
                p["title"],
                p["description"],
                canon,
                en_c,
                fr_c,
                alt_href,
                "article",
                "",
                json_ld,
                render_compare_detail_content(site, cmp_d, p),
                route_to_out_file(canon),
            )
        sitemap_pairs.append((en_c, en_c, fr_c))
        sitemap_pairs.append((fr_c, en_c, fr_c))

    shutil.copy2(SITE_DIR / "templates/404.html", DIST_DIR / "404.html")
    (DIST_DIR / ".nojekyll").write_text("", encoding="utf-8")
    (DIST_DIR / "CNAME").write_text(f"{CUSTOM_DOMAIN}\n", encoding="utf-8")
    (DIST_DIR / "robots.txt").write_text(
        f"User-agent: *\nAllow: /\nSitemap: {BASE_URL}/sitemap.xml\n",
        encoding="utf-8",
    )

    manifest = {
        "name": "Relais: Encrypted Chat, Voice & Video",
        "short_name": "Relais",
        "start_url": "/",
        "display": "standalone",
        "background_color": "#070d0e",
        "theme_color": "#16a19a",
        "icons": [
            {"src": "/assets/img/icon-512.png", "sizes": "512x512", "type": "image/png"},
            {"src": "/assets/img/apple-touch-icon.png", "sizes": "180x180", "type": "image/png"},
        ],
    }
    (DIST_DIR / "manifest.webmanifest").write_text(json.dumps(manifest, indent=2), encoding="utf-8")

    today = date.today().isoformat()
    url_blocks = []
    for loc, en_alt, fr_alt in sitemap_pairs:
        prio = "1.0" if loc in (en["home"]["canonical"], fr["home"]["canonical"]) else ("0.9" if loc.endswith(("/how-it-works/", "/fr/fonctionnement/", "/compare/", "/fr/comparer/")) else "0.85")
        url_blocks.append(
            f"""  <url>
    <loc>{esc(loc)}</loc>
    <xhtml:link rel="alternate" hreflang="en" href="{esc(en_alt)}"/>
    <xhtml:link rel="alternate" hreflang="fr" href="{esc(fr_alt)}"/>
    <xhtml:link rel="alternate" hreflang="x-default" href="{esc(en_alt)}"/>
    <lastmod>{today}</lastmod>
    <priority>{prio}</priority>
  </url>"""
        )

    sitemap = f"""<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"
        xmlns:xhtml="http://www.w3.org/1999/xhtml">
{chr(10).join(url_blocks)}
</urlset>
"""
    (DIST_DIR / "sitemap.xml").write_text(sitemap, encoding="utf-8")
    return version


def main() -> int:
    parser = argparse.ArgumentParser(description="Build and verify Relais GitHub Pages site")
    parser.add_argument("--verify", action="store_true", help="Run SEO and asset checks after building")
    args = parser.parse_args()

    version = build()
    if args.verify:
        verify_dist(version)
    else:
        print(f"Built site/dist for Relais v{version}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
