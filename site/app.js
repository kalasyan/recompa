"use strict";

// The download website: a home page with the app, featured ports and shelves; the full catalog;
// a page for each port; an in-browser ROM checker; a form to suggest a port; and a guide.
// Each page has its own address (catalogo/, port/<id>/, comprobar/, sugerir/, guia/, sdk/): build.py
// writes a copy of index.html in each folder, with <base> pointing back at the site's root.

const REPO = "kalasyan/recompa";
const APK_URL = `https://github.com/${REPO}/releases/latest/download/recompa.apk`;
const FEEDBACK_URL = "https://feedback.recompa.app";
const PAGE = 60;

const PLATFORMS = {
  n64: "Nintendo 64", gamecube: "GameCube", wii: "Wii", wiiu: "Wii U", ds: "Nintendo DS",
  switch: "Switch", snes: "Super Nintendo", genesis: "Mega Drive", nes: "NES", gb: "Game Boy",
  gbc: "Game Boy Color", gba: "Game Boy Advance", "32x": "32X", amiga: "Amiga", ps1: "PlayStation",
  ps2: "PlayStation 2", ps3: "PlayStation 3", psp: "PSP", xbox: "Xbox", xbox360: "Xbox 360", pc: "PC",
};
// Recompa updating itself is a catalog entry for old apps, not a game for the website.
const HIDDEN_PORT_IDS = new Set(["recompa-app"]);
const GENRES = ["action", "adventure", "platform", "shooter", "rpg", "fighting", "racing", "sports",
  "strategy", "simulation", "puzzle", "horror", "arcade", "music"];
const TYPES = ["recomp", "decomp", "source-port", "emulator"];
const SORTS = ["name", "added", "downloads", "rating", "stars", "updated"];

const ES_HTML = {};
const BASE = new URL(document.baseURI);
let lang = "es";
const LANGS = ["es", "en", "fr", "pt", "de"];
let release = null;
let index = null;
let ports = [];
const byId = new Map();
let platformNames = {};
let latestDay = "";
/** Mean of every star given, to smooth the "stars" order (`bayes`). */
let globalStarsMean = 0;
let route = { view: "home" };
let catalogShown = PAGE;

// ---------------------------------------------------------------- helpers

function store(key, value) {
  try { localStorage.setItem(key, value); } catch (e) { /* private mode */ }
}
function stored(key) {
  try { return localStorage.getItem(key); } catch (e) { return null; }
}

function t(key, vars) {
  // Falls back to the Spanish text, so a missing translation never shows the key.
  // Other languages fall back to English: only some pages are translated into all of them.
  let s = (lang !== "es" ? STRINGS[lang]?.[key] ?? STRINGS.en[key] : undefined) ?? ES_HTML[key] ?? STRINGS.es[key] ?? key;
  if (vars) for (const [k, v] of Object.entries(vars)) s = s.split(`{${k}}`).join(v);
  return s;
}

function el(tag, attrs, ...children) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v == null || v === false) continue;
    if (k === "class") node.className = v;
    else if (k === "text") node.textContent = v;
    else if (k === "html") node.innerHTML = v;
    else if (k.startsWith("on")) node.addEventListener(k.slice(2), v);
    else node.setAttribute(k, v === true ? "" : v);
  }
  for (const c of children.flat()) if (c != null && c !== false) node.append(c);
  return node;
}

function svg(path, extra = "") {
  const s = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  s.setAttribute("viewBox", "0 0 24 24");
  s.setAttribute("aria-hidden", "true");
  s.innerHTML = path + extra;
  return s;
}
const ICON = {
  left: '<path d="m15 5-7 7 7 7" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>',
  right: '<path d="m9 5 7 7-7 7" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>',
  download: '<path d="M12 3v12m0 0-5-5m5 5 5-5M5 21h14" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>',
  open: '<path d="M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>',
  link: '<path d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>',
  check: '<path d="M12 3 5 6v5c0 4.5 3 8.3 7 10 4-1.7 7-5.5 7-10V6z" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/><path d="m9 12 2 2 4-4" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>',
  github: '<path fill="currentColor" d="M12 2a10 10 0 0 0-3.2 19.5c.5.1.7-.2.7-.5v-1.7c-2.8.6-3.4-1.3-3.4-1.3-.5-1.2-1.1-1.5-1.1-1.5-.9-.6.1-.6.1-.6 1 .1 1.5 1 1.5 1 .9 1.5 2.3 1.1 2.9.8.1-.6.3-1.1.6-1.3-2.2-.3-4.6-1.1-4.6-5a3.9 3.9 0 0 1 1-2.7 3.6 3.6 0 0 1 .1-2.7s.8-.3 2.8 1a9.5 9.5 0 0 1 5 0c1.9-1.3 2.8-1 2.8-1 .5 1.4.2 2.4.1 2.7a3.9 3.9 0 0 1 1 2.7c0 3.9-2.3 4.7-4.6 5 .4.3.7.9.7 1.9V21c0 .3.2.6.7.5A10 10 0 0 0 12 2Z"/>',
};

function platformName(code) {
  if (code === "other") return t("platform.other");
  return platformNames[code] || PLATFORMS[code] || String(code).toUpperCase();
}

// The game's original platforms: the port's first, then its versions' own (a PC port of an N64 game...).
function platformsOf(p) {
  const out = [p.original_platform];
  (p.forks || []).forEach((f) => { if (f.original_platform && !out.includes(f.original_platform)) out.push(f.original_platform); });
  // A collection is under each of its games' platforms too.
  (p.games || []).forEach((g) => { if (g.original_platform && !out.includes(g.original_platform)) out.push(g.original_platform); });
  return out;
}

function platformLabel(p) {
  return platformsOf(p).map(platformName).join(" · ");
}

function description(p) {
  return (lang !== "en" && p.i18n?.[lang]?.description) || p.description || "";
}

function formatDate(iso) {
  if (!iso) return "";
  return new Date(iso).toLocaleDateString(lang, { day: "numeric", month: "short", year: "numeric" });
}
function formatNumber(n) {
  return new Intl.NumberFormat(lang).format(n);
}
function formatSize(bytes) {
  if (bytes >= 1073741824) return `${(bytes / 1073741824).toFixed(1)} GB`;
  if (bytes >= 1048576) return `${Math.round(bytes / 1048576)} MB`;
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}
const ANDROID = { 21: "5.0", 22: "5.1", 23: "6.0", 24: "7.0", 25: "7.1", 26: "8.0", 27: "8.1", 28: "9", 29: "10", 30: "11", 31: "12", 32: "12L", 33: "13", 34: "14", 35: "15", 36: "16" };

function esc(s) {
  return String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

/** The little Markdown the catalog's instructions use: paragraphs, lists, bold, code and links. */
function markdown(text) {
  const inline = (s) => esc(s)
    .replace(/`([^`]+)`/g, "<code>$1</code>")
    .replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>")
    .replace(/\[([^\]]+)\]\((https?:\/\/[^)\s]+)\)/g, '<a href="$2" rel="noopener">$1</a>');
  const out = [];
  for (const block of String(text || "").trim().split(/\n\s*\n/)) {
    const lines = block.split("\n");
    if (lines.every((l) => /^\s*([-*]|\d+\.)\s+/.test(l))) {
      const ordered = /^\s*\d+\./.test(lines[0]);
      const items = lines.map((l) => `<li>${inline(l.replace(/^\s*([-*]|\d+\.)\s+/, ""))}</li>`).join("");
      out.push(ordered ? `<ol>${items}</ol>` : `<ul>${items}</ul>`);
    } else {
      out.push(`<p>${lines.map(inline).join("<br>")}</p>`);
    }
  }
  return out.join("");
}

// ---------------------------------------------------------------- catalog data

const ARTICLES = ["the ", "a ", "an ", "el ", "la ", "los ", "las ", "le ", "les ", "l'", "der ", "die ", "das ", "o ", "os "];
/** Alphabetical key, as the app sorts: sort_name or game, no accents, no leading article. */
function sortKey(p) {
  const plain = (p.sort_name || p.game || p.name).trim().normalize("NFD").replace(/\p{M}+/gu, "").toLowerCase();
  const article = ARTICLES.find((a) => plain.startsWith(a) && plain.length > a.length);
  return article ? plain.slice(article.length).trimStart() : plain;
}
function reportTotals(list) {
  const s = { great: 0, playable: 0, broken: 0, total: 0 };
  for (const r of list || []) {
    s.great += r.great || 0; s.playable += r.playable || 0; s.broken += r.broken || 0;
  }
  s.total = s.great + s.playable + s.broken;
  return s;
}
/** Share of reports that say it works, smoothed like the app's; -1 when nobody reported. */
function rating(p) {
  const s = reportTotals(p.reports);
  return s.total ? (s.great + s.playable + 1) / (s.total + 2) : -1;
}
/** The mean of every star given to [list], to smooth the ranking of the "stars" order. */
function starsMean(list) {
  let n = 0, sum = 0;
  for (const p of list) {
    const r = p.rating;
    if (!r || !r.n) continue;
    n += r.n;
    sum += (r.hist || []).reduce((acc, count, i) => acc + count * (i + 1), 0);
  }
  return n ? sum / n : 0;
}
/** The smoothed average that ranks rated ports, so a single 5 doesn't top the list. */
function bayes(r, mean, c = 5) {
  if (!r || !r.n) return -1;
  const sum = (r.hist || []).reduce((acc, count, i) => acc + count * (i + 1), 0);
  return (c * mean + sum) / (c + r.n);
}
/** The average with one decimal and the page's separator ("4,3" in Spanish). */
function starAvg(r) {
  return Number(r.avg || 0).toLocaleString(lang, { minimumFractionDigits: 1, maximumFractionDigits: 1 });
}
function worksWell(p) {
  const s = reportTotals(p.reports);
  return s.total > 0 && s.great + s.playable > s.broken;
}
function lastRelease(p) {
  return p.forks.map((f) => f.release?.published_at).filter(Boolean).sort().pop() || "";
}
function isNew(p) {
  return latestDay && (p.added_at || "").slice(0, 10) === latestDay;
}
const byName = (a, b) => sortKey(a).localeCompare(sortKey(b), lang);
const COMPARATORS = {
  name: byName,
  added: (a, b) => (b.added_at || "").localeCompare(a.added_at || "") || byName(a, b),
  downloads: (a, b) => (b.downloads || 0) - (a.downloads || 0) || byName(a, b),
  rating: (a, b) => rating(b) - rating(a) || reportTotals(b.reports).total - reportTotals(a.reports).total || byName(a, b),
  updated: (a, b) => lastRelease(b).localeCompare(lastRelease(a)) || byName(a, b),
};
function sorted(list, sort) {
  if (sort === "stars") {
    return [...list].sort((a, b) => bayes(b.rating, globalStarsMean) - bayes(a.rating, globalStarsMean) || byName(a, b));
  }
  return [...list].sort(COMPARATORS[sort] || byName);
}

function portHref(p) {
  return `port/${encodeURIComponent(p.id)}/`;
}

/** A cover image that falls back to IGDB's cover, then to the game's name. */
function coverImage(p, cls = "cover") {
  const box = el("div", { class: cls });
  const sources = [p.art?.cover, p.art?.igdb_cover].filter(Boolean);
  // A collection without a cover of its own: its games' covers, 2 x 2.
  const mosaic = (p.games || []).map((g) => g.cover).filter(Boolean).slice(0, 4);
  if (!sources.length && mosaic.length) {
    // Slanted strips cut by parallel diagonals (bottom-left to top-right), as in the app.
    box.classList.add("mosaic");
    const n = mosaic.length;
    const dx = 1.5 * Math.tan((17 * Math.PI) / 180) * 100; // the slant, in % of the width (2:3 cover)
    const cut = (k, y) => (100 * k) / n + dx * (0.5 - y);
    mosaic.forEach((src, i) => {
      const left = (y) => (i === 0 ? "-1%" : `calc(${cut(i, y)}% + 1px)`);
      const right = (y) => (i === n - 1 ? "101%" : `calc(${cut(i + 1, y)}% - 1px)`);
      const x0 = i === 0 ? 0 : Math.max(0, cut(i, 1));
      const x1 = i === n - 1 ? 100 : Math.min(100, cut(i + 1, 0));
      const strip = el("div", { class: "strip", style: `clip-path: polygon(${left(0)} 0, ${right(0)} 0, ${right(1)} 100%, ${left(1)} 100%)` },
        el("img", { src, alt: "", loading: "lazy", decoding: "async", referrerpolicy: "no-referrer", style: `left:${x0}%;width:${x1 - x0}%`, onerror: (e) => { e.target.style.visibility = "hidden"; } }));
      box.append(strip);
    });
    return box;
  }
  const placeholder = () => box.replaceChildren(el("span", { text: p.game || p.name }));
  if (!sources.length) { placeholder(); return box; }
  const img = el("img", { alt: "", loading: "lazy", decoding: "async", referrerpolicy: "no-referrer" });
  let i = 0;
  img.addEventListener("error", () => { i += 1; if (i < sources.length) img.src = sources[i]; else placeholder(); });
  img.src = sources[0];
  box.append(img);
  return box;
}

function heroImage(p) {
  return p.art?.hero || p.art?.screenshots?.[0] || "";
}

function portCard(p) {
  const cover = coverImage(p);
  if (isNew(p)) cover.append(el("span", { class: "badge new", text: t("badge.new") }));
  if (p.games?.length) cover.append(el("span", { class: "badge games", text: t("collection.count", { n: p.games.length }) }));
  return el("a", { class: "port", href: portHref(p), "data-link": true, title: p.name },
    cover,
    el("div", { class: "name", text: p.name }),
    el("div", { class: "plat", text: platformLabel(p) }),
    p.rating && p.rating.n >= 3
      ? el("div", { class: "card-stars", text: `★ ${starAvg(p.rating)}` }) : null);
}

async function loadCatalog() {
  try {
    const res = await fetch(new URL("index.json", BASE), { cache: "no-cache" });
    if (!res.ok) throw new Error(res.status);
    index = await res.json();
    platformNames = Object.fromEntries((index.platforms || []).map((p) => [p.id, p.name]));
    ports = index.ports.filter((p) => !HIDDEN_PORT_IDS.has(p.id) && p.forks.some((f) => f.release));
    for (const p of ports) {
      byId.set(p.id, p);
      for (const alias of p.aliases || []) if (!byId.has(alias)) byId.set(alias, p);
    }
    // Pages whose game is only in a collection: not listed, but their address still works.
    for (const p of index.linked_pages || []) if (!byId.has(p.id)) byId.set(p.id, p);
    latestDay = ports.map((p) => (p.added_at || "").slice(0, 10)).sort().pop() || "";
    globalStarsMean = starsMean(ports);
    document.getElementById("stat-ports").textContent = ports.length;
    document.querySelectorAll("[data-count]").forEach((n) => { n.textContent = t(n.dataset.i18n, { n: portsRounded() }); });
    document.getElementById("stat-platforms").textContent = new Set(ports.flatMap(platformsOf)).size;
  } catch (e) {
    console.error(e);
    index = { error: true };
  }
  render({ keepScroll: true });
}
const catalogReady = () => index && !index.error;

function catalogError(box) {
  box.replaceChildren(el("p", { class: "empty", text: index ? t("catalog.error") : t("catalog.loading") }));
}

// ---------------------------------------------------------------- language

function applyLang() {
  document.documentElement.lang = lang;
  document.getElementById("lang").value = lang;
  const count = { n: portsRounded() };
  document.querySelectorAll("[data-i18n]").forEach((n) => { n.textContent = t(n.dataset.i18n, count); });
  document.querySelectorAll("[data-i18n-html]").forEach((n) => { n.innerHTML = t(n.dataset.i18nHtml); });
  document.querySelectorAll("[data-i18n-alt]").forEach((n) => { n.alt = t(n.dataset.i18nAlt); });
  showcaseLang();
  document.querySelectorAll("[data-i18n-placeholder]").forEach((n) => { n.placeholder = t(n.dataset.i18nPlaceholder); });
  document.querySelectorAll("[data-i18n-aria]").forEach((n) => { n.setAttribute("aria-label", t(n.dataset.i18nAria)); });
  renderVersion();
  render({ keepScroll: true });
}

function setupLang() {
  // Keep the Spanish text that is in the HTML so the page can switch back to it.
  document.querySelectorAll("[data-i18n]").forEach((n) => { ES_HTML[n.dataset.i18n] = n.textContent; });
  document.querySelectorAll("[data-i18n-html]").forEach((n) => { ES_HTML[n.dataset.i18nHtml] = n.innerHTML; });
  document.querySelectorAll("[data-i18n-alt]").forEach((n) => { ES_HTML[n.dataset.i18nAlt] = n.alt; });
  document.querySelectorAll("[data-i18n-placeholder]").forEach((n) => { ES_HTML[n.dataset.i18nPlaceholder] = n.placeholder; });
  const browser = (navigator.language || "es").toLowerCase().slice(0, 2);
  lang = stored("lang") || browser;
  if (!LANGS.includes(lang)) lang = "en";
  const picker = document.getElementById("lang");
  picker.value = lang;
  picker.addEventListener("change", () => {
    lang = picker.value;
    store("lang", lang);
    applyLang();
  });
  if (lang !== "es") applyLang();
}

// ---------------------------------------------------------------- app release and download

function renderVersion() {
  const node = document.getElementById("version");
  if (!release) { node.textContent = t("hero.meta"); return; }
  const parts = [release.tag_name];
  const apk = (release.assets || []).find((a) => a.name === "recompa.apk");
  if (apk) parts.push(`${(apk.size / 1048576).toFixed(1)} MB`);
  if (release.published_at) parts.push(formatDate(release.published_at));
  parts.push(t("hero.meta"));
  node.textContent = parts.join(" · ");
}

async function loadRelease() {
  try {
    const res = await fetch(`https://api.github.com/repos/${REPO}/releases/latest`);
    if (!res.ok) return;
    release = await res.json();
    renderVersion();
  } catch (e) { /* the button works without it */ }
}

// Downloads through dl.recompa.app are counted (anonymously, by the feedback Worker), which
// then sends the browser to the APK. The buttons point there straight away: asking the Worker
// first whether it was up cost a request on every visit (over 5,000 a day of its 100,000).
// Crawlers keep the direct link, so they never count as a download.
const COUNTED_URL = "https://dl.recompa.app/download?from=web";
const isCrawler = navigator.webdriver || /bot|crawl|spider|slurp|lighthouse|headless/i.test(navigator.userAgent);
let downloadUrl = isCrawler ? APK_URL : COUNTED_URL;
function useCountedDownload() {
  document.querySelectorAll(".download-link").forEach((a) => { a.href = downloadUrl; });
}

// ---------------------------------------------------------------- router

const VIEWS = { "": "home", "catalogo/": "catalog", "comprobar/": "check", "sugerir/": "suggest", "guia/": "guide", "sdk/": "sdk" };

function parseRoute(url) {
  let path = url.pathname;
  if (!path.startsWith(BASE.pathname)) return { view: "missing" };
  path = decodeURIComponent(path.slice(BASE.pathname.length)).replace(/index\.html$/, "");
  if (path && !path.endsWith("/")) path += "/";
  const port = /^port\/([^/]+)\/$/.exec(path);
  if (port) return { view: "port", id: port[1] };
  return { view: VIEWS[path] ?? "missing" };
}

function navigate(href, { replace = false } = {}) {
  const url = new URL(href, BASE);
  if (url.origin !== location.origin) { location.href = url.href; return; }
  const same = url.pathname === location.pathname && url.search === location.search;
  history[replace ? "replaceState" : "pushState"](null, "", url.href);
  render({ keepScroll: same && !url.hash });
}

function setMeta(title, desc) {
  document.title = title;
  document.querySelector('meta[name="description"]')?.setAttribute("content", desc);
}

function render({ keepScroll = false } = {}) {
  const previous = route;
  route = parseRoute(location);
  document.querySelectorAll(".view").forEach((v) => { v.hidden = v.dataset.view !== route.view; });
  document.querySelectorAll("[data-nav]").forEach((a) => {
    if (a.dataset.nav === route.view) a.setAttribute("aria-current", "page"); else a.removeAttribute("aria-current");
  });
  document.body.dataset.view = route.view;
  const defaultTitle = "Recompa · " + (lang === "es" ? "Ports nativos de juegos para Android" : "Native game ports for Android");
  switch (route.view) {
    case "home": setMeta(defaultTitle, t("hero.lead")); renderHome(); break;
    case "catalog": setMeta(`${t("catalog.title")} · Recompa`, t("catalog.sub")); renderCatalogPage(previous.view !== "catalog"); break;
    case "port": renderPortPage(); break;
    case "check": setMeta(`${t("check.title")} · Recompa`, t("check.sub")); renderCheck(); break;
    case "suggest": setMeta(`${t("suggest.title")} · Recompa`, t("suggest.sub")); renderSuggest(); break;
    case "guide": setMeta(`${t("guide.title")} · Recompa`, t("guide.sub")); break;
    case "sdk": setMeta(`${t("sdk.title")} · Recompa`, t("sdk.sub")); renderSdk(); break;
    default: setMeta(`${t("missing.title")} · Recompa`, t("missing.d"));
  }
  if (keepScroll) return;
  if (location.hash) {
    const target = document.getElementById(decodeURIComponent(location.hash.slice(1)));
    if (target) { target.scrollIntoView(); return; }
  }
  if (previous.view !== route.view || previous.id !== route.id) window.scrollTo(0, 0);
}

function setupRouter() {
  document.addEventListener("click", (e) => {
    const a = e.target.closest("a[data-link]");
    if (!a || e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
    if (a.target && a.target !== "_self") return;
    e.preventDefault();
    navigate(a.getAttribute("href"));
  });
  window.addEventListener("popstate", () => render());
  // Old links to the catalog section of the home page.
  if (parseRoute(location).view === "home" && location.hash === "#catalog") {
    history.replaceState(null, "", new URL("catalogo/", BASE).href);
  }
}

// ---------------------------------------------------------------- search box in the header

function setupSearch() {
  const form = document.getElementById("top-search");
  const input = document.getElementById("top-q");
  const go = () => {
    const q = input.value.trim();
    if (route.view === "catalog") {
      document.getElementById("search").value = q;
      catalogChanged();
    } else {
      navigate(`catalogo/${q ? `?q=${encodeURIComponent(q)}` : ""}`);
    }
  };
  form.addEventListener("submit", (e) => { e.preventDefault(); go(); });
  let timer;
  input.addEventListener("input", () => { clearTimeout(timer); timer = setTimeout(() => { if (input.value.trim() || route.view === "catalog") go(); }, 250); });
  document.addEventListener("keydown", (e) => {
    if (e.key !== "/" || e.ctrlKey || e.metaKey || e.altKey) return;
    if (/^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement?.tagName)) return;
    e.preventDefault();
    const box = route.view === "catalog" ? document.getElementById("search") : input;
    if (getComputedStyle(form).display === "none") { navigate("catalogo/?buscar=1"); return; }
    box.focus();
  });
}

// ---------------------------------------------------------------- home: the app's styles

// "More than N ports": the catalog rounded down to the hundred. Before it loads, the number
// build.py wrote into the Spanish page.
function portsRounded() {
  if (ports.length) return ports.length >= 100 ? Math.floor(ports.length / 100) * 100 : Math.floor(ports.length / 10) * 10;
  return (document.querySelector("[data-count]")?.textContent.match(/\d+/) || ["800"])[0];
}

// The screenshots are of the app in Spanish or in English; the other languages show English.
const shotDir = () => `img/${lang === "es" ? "es" : "en"}/`;
let stackTimer = null;
let shownStyle = "classic";

function showStyle(id) {
  shownStyle = id;
  document.getElementById("style-img").src = `${shotDir()}${id}.jpg`;
  document.getElementById("style-img").alt = t(`style.${id}`);
  document.getElementById("style-desc").textContent = t(`style.${id}.d`);
  document.querySelectorAll("#style-tabs [role=tab]").forEach((b) => b.setAttribute("aria-selected", String(b.dataset.style === id)));
}

function showcaseLang() {
  document.querySelectorAll("#stack img").forEach((img) => { img.src = `${shotDir()}${img.dataset.style}.jpg`; });
  document.getElementById("hub-img").src = `${shotDir()}hub.jpg`;
  showStyle(shownStyle);
  const front = document.querySelector("#stack img:last-of-type");
  document.getElementById("stack-label").textContent = front ? t(`style.${front.dataset.style}`) : "";
}

function setupShowcase() {
  document.querySelectorAll("#style-tabs [role=tab]").forEach((b) => b.addEventListener("click", () => showStyle(b.dataset.style)));
  const stack = document.getElementById("stack");
  // Every few seconds the front screenshot goes to the back of the pile.
  const cycle = () => {
    const front = stack.querySelector("img:last-of-type");
    stack.prepend(front);
    const next = stack.querySelector("img:last-of-type");
    document.getElementById("stack-label").textContent = t(`style.${next.dataset.style}`);
  };
  stack.addEventListener("click", cycle);
  if (!window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
    stackTimer = setInterval(() => { if (route.view === "home" && !document.hidden) cycle(); }, 3500);
  }
  showcaseLang();
}

// ---------------------------------------------------------------- home: featured carousel and shelves

let carouselTimer = null;
let homeRenderedFor = "";

function featuredPorts() {
  const withHero = ports.filter((p) => heroImage(p) && description(p));
  const picks = [];
  const add = (list, n) => { for (const p of list) { if (n <= 0) break; if (!picks.includes(p)) { picks.push(p); n -= 1; } } };
  add(sorted(withHero, "downloads"), 3);
  add(sorted(withHero, "added"), 3);
  add(sorted(withHero.filter((p) => reportTotals(p.reports).total >= 3), "rating"), 2);
  return picks;
}

function renderHome() {
  if (!catalogReady()) { catalogError(document.getElementById("shelves")); return; }
  const key = `${lang}:${ports.length}`;
  if (homeRenderedFor === key) return;
  homeRenderedFor = key;
  renderCarousel();
  renderShelves();
}

function renderCarousel() {
  const section = document.getElementById("featured");
  const box = document.getElementById("carousel");
  const list = featuredPorts();
  section.hidden = !list.length;
  clearInterval(carouselTimer);
  if (!list.length) return;
  const track = el("div", { class: "slides" });
  list.forEach((p, i) => {
    const logo = p.art?.logo
      ? el("img", { class: "logo", src: p.art.logo, alt: p.name, referrerpolicy: "no-referrer", onerror: (e) => e.target.replaceWith(el("h2", { text: p.name })) })
      : el("h2", { text: p.name });
    const bg = el("img", { class: "bg", src: heroImage(p), alt: "", loading: i ? "lazy" : "eager", referrerpolicy: "no-referrer" });
    const fallbacks = [p.art?.screenshots?.[0]].filter((s) => s && s !== bg.src);
    bg.addEventListener("error", () => { const next = fallbacks.shift(); if (next) bg.src = next; else bg.remove(); });
    track.append(el("article", { class: "slide", "aria-roledescription": "diapositiva", "aria-label": `${i + 1} / ${list.length}` },
      bg,
      el("div", { class: "slide-body" },
        el("div", { class: "tags" },
          el("span", { class: "tag", text: platformLabel(p) }),
          el("span", { class: "tag", text: t(`type.${p.type}`) }),
          isNew(p) ? el("span", { class: "tag new", text: t("badge.new") }) : null),
        logo,
        el("p", { text: description(p) }),
        el("a", { class: "btn primary", href: portHref(p), "data-link": true }, el("span", { text: t("featured.open") }), svg(ICON.right)))));
  });
  const dots = el("div", { class: "dots" });
  list.forEach((_, i) => dots.append(el("button", { type: "button", "aria-label": t("featured.go", { n: i + 1 }), onclick: () => go(i) })));
  const prev = el("button", { type: "button", class: "arrow prev", "aria-label": t("featured.prev"), onclick: () => go(current - 1) }, svg(ICON.left));
  const next = el("button", { type: "button", class: "arrow next", "aria-label": t("featured.next"), onclick: () => go(current + 1) }, svg(ICON.right));
  box.replaceChildren(track, prev, next, dots);
  let current = 0;
  const mark = () => [...dots.children].forEach((d, i) => d.setAttribute("aria-current", String(i === current)));
  function go(i) {
    current = (i + list.length) % list.length;
    track.scrollTo({ left: current * track.clientWidth, behavior: "smooth" });
    mark();
  }
  track.addEventListener("scroll", () => {
    const i = Math.round(track.scrollLeft / Math.max(1, track.clientWidth));
    if (i !== current) { current = i; mark(); }
  }, { passive: true });
  mark();
  const reduced = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  let paused = false;
  box.addEventListener("pointerenter", () => { paused = true; });
  box.addEventListener("pointerleave", () => { paused = false; });
  box.addEventListener("focusin", () => { paused = true; });
  box.addEventListener("focusout", () => { paused = false; });
  if (!reduced) {
    carouselTimer = setInterval(() => {
      if (!paused && route.view === "home" && !document.hidden) go(current + 1);
    }, 7000);
  }
}

function shelf(title, list, moreHref) {
  const row = el("div", { class: "shelf-row" }, list.map(portCard));
  const scroll = (dir) => row.scrollBy({ left: dir * row.clientWidth * 0.85, behavior: "smooth" });
  return el("section", { class: "shelf" },
    el("div", { class: "shelf-head" },
      el("h2", { text: title }),
      el("div", { class: "shelf-tools" },
        moreHref ? el("a", { href: moreHref, "data-link": true, text: t("shelf.all") }) : null,
        el("button", { type: "button", class: "arrow", "aria-label": t("shelf.prev"), onclick: () => scroll(-1) }, svg(ICON.left)),
        el("button", { type: "button", class: "arrow", "aria-label": t("shelf.next"), onclick: () => scroll(1) }, svg(ICON.right)))),
    row);
}

function renderShelves() {
  const box = document.getElementById("shelves");
  const N = 18;
  const rated = ports.filter((p) => reportTotals(p.reports).total >= 2);
  box.replaceChildren(
    shelf(t("shelf.new"), sorted(ports, "added").slice(0, N), "catalogo/?orden=added"),
    shelf(t("shelf.downloads"), sorted(ports, "downloads").slice(0, N), "catalogo/?orden=downloads"),
    rated.length >= 6 ? shelf(t("shelf.rating"), sorted(rated, "rating").slice(0, N), "catalogo/?orden=rating") : null,
  );
}

// ---------------------------------------------------------------- full catalog

const filters = { q: "", platform: "", genre: "", type: "", sort: "name", works: false };

function readFilters() {
  const s = new URLSearchParams(location.search);
  filters.q = s.get("q") || "";
  filters.platform = s.get("plataforma") || "";
  filters.genre = s.get("genero") || "";
  filters.type = s.get("tipo") || "";
  filters.sort = SORTS.includes(s.get("orden")) ? s.get("orden") : "name";
  filters.works = s.get("funcionan") === "1";
}

function writeFilters() {
  const s = new URLSearchParams();
  if (filters.q) s.set("q", filters.q);
  if (filters.platform) s.set("plataforma", filters.platform);
  if (filters.genre) s.set("genero", filters.genre);
  if (filters.type) s.set("tipo", filters.type);
  if (filters.sort !== "name") s.set("orden", filters.sort);
  if (filters.works) s.set("funcionan", "1");
  const query = s.toString();
  history.replaceState(null, "", new URL(`catalogo/${query ? `?${query}` : ""}`, BASE).href);
}

function fillSelect(select, options, value) {
  select.replaceChildren(...options.map(([v, label]) => el("option", { value: v, text: label })));
  select.value = value;
}

function filteredPorts({ ignorePlatform = false } = {}) {
  const q = filters.q.trim().toLowerCase().normalize("NFD").replace(/\p{M}+/gu, "");
  return ports.filter((p) =>
    (ignorePlatform || !filters.platform || platformsOf(p).includes(filters.platform)) &&
    (!filters.genre || (p.genres || []).includes(filters.genre)) &&
    (!filters.type || p.type === filters.type) &&
    (!filters.works || worksWell(p)) &&
    (!q || `${p.name} ${p.game} ${(p.forks || []).map((f) => f.repo).join(" ")} ${(p.games || []).map((g) => g.name).join(" ")}`.toLowerCase().normalize("NFD").replace(/\p{M}+/gu, "").includes(q)));
}

function renderChips() {
  const counts = {};
  const shown = filteredPorts({ ignorePlatform: true });
  shown.forEach((p) => platformsOf(p).forEach((c) => { counts[c] = (counts[c] || 0) + 1; }));
  const codes = Object.keys(counts).sort((a, b) => counts[b] - counts[a]);
  if (filters.platform && !codes.includes(filters.platform)) codes.push(filters.platform);
  // A game on several platforms counts once in "All".
  const total = shown.length;
  const chip = (code, label) => el("button", {
    type: "button", class: "chip", "aria-pressed": String(filters.platform === code), text: label,
    onclick: () => { filters.platform = code; catalogChanged(); },
  });
  document.getElementById("chips").replaceChildren(
    chip("", `${t("catalog.all")} · ${total}`),
    ...codes.map((c) => chip(c, `${platformName(c)} · ${counts[c] || 0}`)));
}

let catalogWired = false;
function renderCatalogPage(entering) {
  const box = document.getElementById("ports");
  if (entering) { readFilters(); catalogShown = PAGE; }
  if (!catalogWired) {
    catalogWired = true;
    const search = document.getElementById("search");
    search.addEventListener("input", () => { filters.q = search.value; catalogShown = PAGE; catalogChanged(); });
    document.getElementById("f-genre").addEventListener("change", (e) => { filters.genre = e.target.value; catalogChanged(); });
    document.getElementById("f-type").addEventListener("change", (e) => { filters.type = e.target.value; catalogChanged(); });
    document.getElementById("f-sort").addEventListener("change", (e) => { filters.sort = e.target.value; catalogChanged(); });
    document.getElementById("f-works").addEventListener("change", (e) => { filters.works = e.target.checked; catalogChanged(); });
  }
  const search = document.getElementById("search");
  if (document.activeElement !== search) search.value = filters.q;
  fillSelect(document.getElementById("f-genre"), [["", t("filter.allGenres")], ...GENRES.map((g) => [g, t(`genre.${g}`)])], filters.genre);
  fillSelect(document.getElementById("f-type"), [["", t("filter.allTypes")], ...TYPES.map((x) => [x, t(`type.${x}`)])], filters.type);
  fillSelect(document.getElementById("f-sort"), SORTS.map((x) => [x, t(`sort.${x}`)]), filters.sort);
  document.getElementById("f-works").checked = filters.works;
  if (entering && new URLSearchParams(location.search).get("buscar") === "1") setTimeout(() => search.focus(), 0);
  if (!catalogReady()) { catalogError(box); return; }
  renderChips();
  renderCatalogList();
}

function catalogChanged() {
  catalogShown = PAGE;
  writeFilters();
  renderChips();
  renderCatalogList();
}

function renderCatalogList() {
  const box = document.getElementById("ports");
  const list = sorted(filteredPorts(), filters.sort);
  document.getElementById("count").textContent = list.length === 1 ? t("catalog.count1") : t("catalog.count", { n: formatNumber(list.length) });
  box.replaceChildren(...list.slice(0, catalogShown).map(portCard));
  if (!list.length) box.append(el("p", { class: "empty", text: t("catalog.none") }));
  document.querySelector(".catalog .more")?.remove();
  if (list.length > catalogShown) {
    box.after(el("div", { class: "more" }, el("button", {
      type: "button", class: "btn", text: t("catalog.more", { n: list.length - catalogShown }),
      onclick: () => { catalogShown += PAGE * 2; renderCatalogList(); },
    })));
  }
}

// ---------------------------------------------------------------- a port's page

function assetText(p, a, prefix = "") {
  const es = lang !== "en" ? p.i18n?.[lang]?.assets?.[prefix + a.id] : null;
  return {
    label: es?.label || a.label,
    instructions: es?.instructions_md || a.instructions_md || "",
    accepted: (a.accepted || []).map((v, i) => ({ ...v, label: es?.accepted?.[i] || v.label })),
  };
}

function reportBar(s) {
  const bar = el("div", { class: "bar", role: "img", "aria-label": `${t("report.great")}: ${s.great}, ${t("report.playable")}: ${s.playable}, ${t("report.broken")}: ${s.broken}` });
  for (const k of ["great", "playable", "broken"]) {
    if (s[k]) bar.append(el("span", { class: k, style: `flex:${s[k]}` }));
  }
  return bar;
}

function reportLegend(s) {
  return el("ul", { class: "legend" },
    ["great", "playable", "broken"].map((k) => el("li", { class: k }, el("i"), `${t(`report.${k}`)}: ${s[k]}`)));
}

/** A known issue of [f] in the page's language (the index keeps the English text, Spanish in i18n). */
function knownIssueText(p, f, issue) {
  const es = lang !== "en" ? p.i18n?.[lang]?.known_issues?.[f.repo]?.[issue.id] : null;
  return es || issue.text;
}

function knownIssuesBox(p, f) {
  return el("div", { class: "known" },
    el("strong", { text: t("known.title") }),
    el("ul", {}, (f.known_issues || []).map((issue) => el("li", { text: knownIssueText(p, f, issue) }))));
}

function forkWarning(f) {
  if (!f.signature || !f.former_lines?.length) return null;
  const since = f.signature.since_tag || f.release?.tag || "";
  const until = f.former_lines[0].until_tag || f.former_lines[0].release?.tag || "";
  const text = t((f.signature.kind || "").includes("package") ? "port.package" : "port.signature", { since, until });
  const notes = f.signature.notes_url
    ? el("a", { href: f.signature.notes_url, rel: "noopener", text: t("port.signature.notes", { since }) })
    : null;
  return el("div", { class: "fork-warning" },
    el("p", { text }),
    notes ? el("p", { class: "fork-warning-link" }, notes) : null,
    f.signature.unstable ? el("p", { class: "fork-warning-unstable", text: t("port.signature.unstable") }) : null);
}

function forkCard(p, f) {
  const owner = f.repo.split("/")[0];
  const s = reportTotals(f.reports);
  const rel = f.release;
  const badges = [];
  if (f.channel === "beta" || rel?.prerelease) badges.push(el("span", { class: "tag", text: f.channel === "beta" ? "Beta" : t("port.prerelease") }));
  if (f.official) badges.push(el("span", { class: "tag", text: lang === "es" ? "Oficial" : "Official" }));
  if (f.verified && f.tested_on?.length) badges.push(el("span", { class: "tag ok", text: (lang === "es" ? "Probado en " : "Tested on ") + f.tested_on.join(", ") }));
  if (f.type && f.type !== p.type) badges.push(el("span", { class: "tag", text: t(`type.${f.type}`) }));
  if (f.original_platform && f.original_platform !== p.original_platform) badges.push(el("span", { class: "tag", text: platformName(f.original_platform) }));
  const facts = [];
  if (rel) {
    facts.push(t("port.release", { tag: rel.tag }));
    if (rel.published_at) facts.push(t("port.released", { date: formatDate(rel.published_at) }));
    if (rel.asset?.size) facts.push(t("port.size", { size: formatSize(rel.asset.size) }));
    if (rel.variants?.length) {
      const abis = [...new Set([...(rel.asset?.abis || []), ...rel.variants.flatMap((v) => v.abis || [])])];
      if (abis.length) facts.push(t("port.abis", { abis: abis.join(", ") }));
    }
  } else {
    facts.push(t("port.noRelease"));
  }
  if (f.downloads) facts.push(t("port.downloads", { n: formatNumber(f.downloads) }));
  return el("article", { class: "fork" },
    f.repo_url ? null : el("img", { class: "avatar", src: `https://github.com/${owner}.png?size=80`, alt: "", loading: "lazy", width: 40, height: 40, onerror: (e) => e.target.remove() }),
    el("div", { class: "fork-body" },
      el("div", { class: "fork-title" }, el("strong", { text: f.name || p.name }), ...badges),
      el("a", { class: "repo", href: forkWeb(f), rel: "noopener" }, svg(f.repo_url ? ICON.link : ICON.github), f.repo),
      el("p", { class: "facts", text: facts.join(" · ") }),
      rel?.notes_url ? el("a", { class: "fork-notes", href: rel.notes_url, rel: "noopener", text: t("port.signature.notes", { since: rel.tag }) }) : null,
      forkWarning(f),
      f.rating && f.rating.n >= 3 ? el("p", { class: "fork-stars", text: `★ ${starAvg(f.rating)} (${f.rating.n})` }) : null,
      f.known_issues?.length ? knownIssuesBox(p, f) : null,
      s.total ? el("div", { class: "fork-reports" }, reportBar(s), el("span", { text: s.total === 1 ? t("port.reports.summary1") : t("port.reports.summary", { n: s.total }) })) : null));
}

function assetCard(p, a, prefix = "") {
  const text = assetText(p, a, prefix);
  const notes = [];
  if (a.manual) notes.push(t("port.files.manual"));
  else if (a.delivery?.mode === "shared_folder" && a.delivery.path) notes.push(t("port.files.folder", { path: a.delivery.path }));
  else if (a.delivery?.mode === "in_app_picker") notes.push(t("port.files.picker"));
  if (a.zip_ok) notes.push(t("port.files.zip"));
  if (a.convert_from?.length) notes.push(t("port.files.convert", { f: a.convert_from.map((x) => `.${x}`).join(", ") }));
  const accepted = text.accepted.length
    ? el("div", { class: "accepted" },
      el("span", { text: t("port.files.accepted") }),
      el("ul", {}, text.accepted.map((v) => el("li", {}, el("strong", { text: v.label }), v.format ? ` · .${v.format}` : "", el("code", { class: "sha", title: "SHA-1", text: v.sha1.slice(0, 12) + "…" })))))
    : el("p", { class: "muted", text: t("port.files.any") });
  return el("article", { class: "asset" },
    el("h3", { text: text.label }, a.optional ? el("span", { class: "tag soft", text: t("collection.optional") }) : null),
    accepted,
    notes.length ? el("p", { class: "muted", text: notes.join(" ") }) : null,
    text.instructions ? el("div", { class: "md", html: markdown(text.instructions) }) : null,
    text.accepted.length ? el("a", { class: "btn small", href: `comprobar/?port=${encodeURIComponent(p.id)}&archivo=${encodeURIComponent(a.id)}`, "data-link": true }, svg(ICON.check), t("port.files.check")) : null);
}

/** The stars of the port: average, accessible stars, histogram and a link to rate it in the app. */
function ratingBlock(p) {
  const r = p.rating;
  const box = el("section", { class: "block side rating" }, el("h2", { text: t("rating.title") }));
  if (!r || !r.n) {
    box.append(el("p", { class: "muted", text: t("rating.none") }));
    return box;
  }
  if (r.n < 3) {
    box.append(el("p", { class: "muted", text: r.n === 1 ? t("rating.count1") : t("rating.count", { n: r.n }) }));
  } else {
    const avg = starAvg(r);
    const filled = Math.round(r.avg || 0);
    box.append(el("p", { class: "rating-big" }, el("strong", { text: avg }), el("span", { text: " ★" })));
    box.append(el("div", {
      class: "rating-stars", role: "img", "aria-label": t("rating.aria", { avg, n: r.n }),
      text: "★".repeat(filled) + "☆".repeat(5 - filled),
    }));
    box.append(el("p", { class: "muted", text: r.n === 1 ? t("rating.count1") : t("rating.count", { n: r.n }) }));
    const hist = r.hist || [];
    const max = Math.max(1, ...hist);
    const bars = el("div", { class: "rating-hist" });
    for (let stars = 5; stars >= 1; stars--) {
      const count = hist[stars - 1] || 0;
      bars.append(el("div", { class: "hist-row" },
        el("span", { class: "hist-star", text: `${stars}★` }),
        el("div", { class: "hist-track" }, el("span", { class: "hist-fill", style: `width:${(100 * count / max).toFixed(1)}%` })),
        el("span", { class: "hist-n", text: String(count) })));
    }
    box.append(bars);
  }
  box.append(el("a", { class: "btn small download-link", href: APK_URL, text: t("rating.cta") }));
  return box;
}

function gallery(p) {
  const shots = (p.art?.screenshots || []).slice(0, 8);
  if (!shots.length) return null;
  const dialog = el("dialog", { class: "lightbox" });
  const big = el("img", { alt: "", referrerpolicy: "no-referrer" });
  let i = 0;
  const show = (n) => { i = (n + shots.length) % shots.length; big.src = shots[i]; };
  dialog.append(big,
    el("button", { type: "button", class: "arrow prev", "aria-label": t("shelf.prev"), onclick: () => show(i - 1) }, svg(ICON.left)),
    el("button", { type: "button", class: "arrow next", "aria-label": t("shelf.next"), onclick: () => show(i + 1) }, svg(ICON.right)),
    el("button", { type: "button", class: "close", "aria-label": "×", text: "×", onclick: () => dialog.close() }));
  dialog.addEventListener("click", (e) => { if (e.target === dialog) dialog.close(); });
  dialog.addEventListener("keydown", (e) => { if (e.key === "ArrowLeft") show(i - 1); if (e.key === "ArrowRight") show(i + 1); });
  const row = el("div", { class: "thumbs" }, shots.map((src, n) => el("button", { type: "button", onclick: () => { show(n); dialog.showModal(); } },
    el("img", { src, alt: "", loading: "lazy", referrerpolicy: "no-referrer", onerror: (e) => { const sec = e.target.closest("section"); e.target.closest("button").remove(); if (sec && !sec.querySelector(".thumbs button")) sec.remove(); } }))));
  return el("section", { class: "block" }, el("h2", { text: t("port.gallery") }), row, dialog);
}

function isAndroid() {
  return /android/i.test(navigator.userAgent);
}

/** On a game's own page: the collections that play it (one app with several games). */
function collectionsBox(p) {
  const found = (p.collections || []).map((c) => ({ c, coll: byId.get(c.id) })).filter((x) => x.coll && x.coll.id === x.c.id);
  if (!found.length) return null;
  return el("div", { class: "also-in" },
    found.map(({ c, coll }) => {
      const game = (coll.games || []).find((g) => g.id === c.game);
      const s = reportTotals(game?.reports);
      return el("p", {},
        t(p.forks.length ? "collection.alsoIn" : "collection.onlyIn"), " ",
        el("a", { href: portHref(coll), "data-link": true, text: coll.name }),
        s.total ? el("span", { class: "muted", text: ` · ${t("collection.reports", { good: s.great + s.playable, broken: s.broken })}` }) : null);
    }));
}

/** A known issue of a collection's [game] in the page's language. */
function gameIssueText(p, game, issue) {
  return (lang !== "en" ? p.i18n?.[lang]?.known_issues?.[`games/${game.id}`]?.[issue.id] : null) || issue.text;
}

/** «Games included»: a card per game of a collection, with its cover, files and reports. */
function gamesBlock(p) {
  return el("section", { class: "block", id: "archivos" },
    el("h2", { text: t("collection.games") }),
    el("p", { class: "muted", text: t("collection.games.d", { n: p.games.length }) }),
    p.assets?.length ? el("div", { class: "assets" }, p.assets.map((a) => assetCard(p, a))) : null,
    el("div", { class: "games" }, p.games.map((g) => {
      const s = reportTotals(g.reports);
      const cover = g.cover
        ? el("img", { class: "game-cover", src: g.cover, alt: "", loading: "lazy", referrerpolicy: "no-referrer", onerror: (e) => e.target.remove() })
        : el("div", { class: "game-cover empty", text: g.name });
      const own = g.port && byId.get(g.port);
      return el("article", { class: "game" },
        cover,
        el("div", { class: "game-body" },
          el("h3", {}, own ? el("a", { href: portHref(own), "data-link": true, text: g.name }) : g.name),
          g.original_platform && g.original_platform !== p.original_platform ? el("span", { class: "tag", text: platformName(g.original_platform) }) : null,
          g.dual_screen ? el("span", { class: "tag soft", text: t("collection.dual") }) : null,
          s.total ? el("div", { class: "fork-reports" }, reportBar(s), el("span", { text: t("collection.reports", { good: s.great + s.playable, broken: s.broken }) }))
            : el("p", { class: "muted", text: t("port.reports.none") }),
          (g.known_issues || []).length ? el("div", { class: "known" }, el("strong", { text: t("known.title") }),
            el("ul", {}, g.known_issues.map((issue) => el("li", { text: gameIssueText(p, g, issue) })))) : null,
          g.assets?.length
            ? el("details", { class: "game-files" },
              el("summary", { text: t("collection.files", { files: g.assets.filter((a) => !a.optional).map((a) => assetText(p, a, `${g.id}/`).label).join(" · ") || "—" }) }),
              el("div", { class: "assets" }, g.assets.map((a) => assetCard(p, a, `${g.id}/`))))
            : el("p", { class: "muted", text: t("port.files.nothing") })));
    })));
}

function renderPortPage() {
  const box = document.getElementById("port-page");
  if (!catalogReady()) { box.replaceChildren(el("section", { class: "page" }, el("p", { class: "empty", text: index ? t("catalog.error") : t("catalog.loading") }))); return; }
  const p = byId.get(route.id);
  if (!p) {
    setMeta(`${t("missing.port")} · Recompa`, t("missing.d"));
    box.replaceChildren(el("section", { class: "page narrow" },
      el("h1", { text: t("missing.port") }), el("p", { class: "sub", text: t("missing.d") }),
      el("p", { style: "margin-top:24px" }, el("a", { class: "btn", href: "catalogo/", "data-link": true, text: t("hero.browse") }))));
    return;
  }
  if (p.id !== route.id) { history.replaceState(null, "", new URL(portHref(p), BASE).href); route.id = p.id; }
  setMeta(`${p.name} · Recompa`, description(p));

  const hero = heroImage(p);
  const backdrop = el("div", { class: "backdrop" });
  if (hero) backdrop.append(el("img", { src: hero, alt: "", referrerpolicy: "no-referrer", onerror: (e) => e.target.remove() }));

  const tags = el("div", { class: "tags" },
    ...platformsOf(p).map((c) => el("a", { class: "tag", href: `catalogo/?plataforma=${encodeURIComponent(c)}`, "data-link": true, text: platformName(c) })),
    el("a", { class: "tag", href: `catalogo/?tipo=${encodeURIComponent(p.type)}`, "data-link": true, text: t(`type.${p.type}`) }),
    ...(p.genres || []).map((g) => el("a", { class: "tag soft", href: `catalogo/?genero=${encodeURIComponent(g)}`, "data-link": true, text: t(`genre.${g}`) })),
    isNew(p) ? el("span", { class: "tag new", text: t("badge.new") }) : null);

  const shareBtn = el("button", { type: "button", class: "btn", onclick: async (e) => {
    const url = new URL(portHref(p), BASE).href;
    try {
      if (navigator.share && isAndroid()) await navigator.share({ title: p.name, url });
      else { await navigator.clipboard.writeText(url); e.currentTarget.querySelector("span").textContent = t("port.copied"); }
    } catch (err) { /* cancelled */ }
  } }, svg(ICON.link), el("span", { text: t("port.share") }));

  const actions = el("div", { class: "cta" },
    el("a", { class: "btn primary download-link", href: downloadUrl }, svg(ICON.download), el("span", { text: t("port.getApp") })),
    isAndroid() ? el("a", { class: "btn", href: `recompa://port/${encodeURIComponent(p.id)}` }, svg(ICON.open), el("span", { text: t("port.openApp") })) : null,
    shareBtn);

  const stats = [];
  if (p.downloads) stats.push(t("port.downloads", { n: formatNumber(p.downloads) }));
  if (p.added_at) stats.push(t("port.added", { date: formatDate(p.added_at) }));

  const head = el("section", { class: "port-head" },
    coverImage(p, "cover big"),
    el("div", { class: "port-info" },
      tags,
      el("h1", { text: p.name }),
      p.game && p.game !== p.name ? el("p", { class: "game", text: p.game }) : null,
      el("p", { class: "lead", text: description(p) }),
      actions,
      stats.length ? el("p", { class: "meta", text: stats.join(" · ") }) : null));

  const forks = el("section", { class: "block" },
    el("h2", { text: t("port.versions") }),
    p.forks.length > 1 ? el("p", { class: "muted", text: t("port.versions.d") }) : null,
    el("div", { class: "forks" }, p.forks.filter((f) => f.release).map((f) => forkCard(p, f))),
    collectionsBox(p));

  const files = p.games?.length ? gamesBlock(p) : el("section", { class: "block", id: "archivos" },
    el("h2", { text: t("port.files") }),
    p.assets?.length ? el("div", { class: "assets" }, p.assets.map((a) => assetCard(p, a)))
      : Array.isArray(p.assets) ? el("p", { class: "muted", text: t("port.files.nothing") })
      : el("p", { class: "muted" }, t("port.files.none"), " ", el("a", { href: `${forkWeb(p.forks.find((f) => f.release) || p.forks[0])}#readme`, rel: "noopener", text: (p.forks.find((f) => f.release) || p.forks[0]).repo })));

  const req = p.requirements || {};
  const reqs = el("section", { class: "block side" },
    el("h2", { text: t("port.reqs") }),
    el("ul", { class: "plain" },
      req.min_sdk ? el("li", { text: t("port.req.android", { v: ANDROID[req.min_sdk] || `API ${req.min_sdk}` }) }) : null,
      req.abi?.length ? el("li", { text: t("port.req.abi", { abi: req.abi.join(", ") }) }) : null,
      req.vulkan ? el("li", { text: t("port.req.vulkan") }) : null));

  const s = reportTotals(p.reports);
  const devices = [...(p.reports || [])].sort((a, b) => (b.great + b.playable + b.broken) - (a.great + a.playable + a.broken)).slice(0, 12);
  const reports = el("section", { class: "block side" },
    el("h2", { text: t("port.reports") }),
    s.total
      ? [el("p", { class: "muted", text: s.total === 1 ? t("port.reports.summary1") : t("port.reports.summary", { n: s.total }) }),
        reportBar(s), reportLegend(s),
        el("table", { class: "devices" },
          el("thead", {}, el("tr", {}, el("th", { text: t("port.device") }), el("th", { title: t("report.great"), class: "great" }, el("i")), el("th", { title: t("report.playable"), class: "playable" }, el("i")), el("th", { title: t("report.broken"), class: "broken" }, el("i")))),
          el("tbody", {}, devices.map((d) => el("tr", {}, el("td", { text: d.device }), el("td", { text: d.great }), el("td", { text: d.playable }), el("td", { text: d.broken })))))]
      : el("p", { class: "muted", text: t("port.reports.none") }));

  const links = el("section", { class: "block side" },
    el("ul", { class: "plain links" },
      p.upstream ? el("li", {}, el("a", { href: p.upstream, rel: "noopener" }, svg(ICON.open), t("port.upstream"))) : null));

  const related = sorted(ports.filter((x) => x !== p && platformsOf(x).includes(p.original_platform)), "downloads").slice(0, 18);

  box.replaceChildren(
    backdrop,
    el("div", { class: "port-page" },
      el("a", { class: "back", href: "catalogo/", "data-link": true, onclick: (e) => { if (history.length > 1 && document.referrer.startsWith(location.origin)) { e.preventDefault(); e.stopPropagation(); history.back(); } } }, svg(ICON.left), t("port.back")),
      head,
      el("div", { class: "port-grid" },
        el("div", { class: "main-col" }, p.forks.length || !p.collections?.length ? forks : collectionsBox(p), files, gallery(p)),
        el("aside", { class: "side-col" }, reqs, ratingBlock(p), reports, p.upstream ? links : null)),
      related.length ? shelf(t("port.related", { p: platformName(p.original_platform) }), related, `catalogo/?plataforma=${encodeURIComponent(p.original_platform)}`) : null));
}

// ---------------------------------------------------------------- ROM checker

/** SHA-1 that takes the data in pieces, so files of any size are hashed without loading them whole. */
class Sha1 {
  constructor() {
    this.h = new Uint32Array([0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0]);
    this.block = new Uint8Array(64);
    this.used = 0;
    this.length = 0;
    this.w = new Uint32Array(80);
  }
  update(data) {
    let i = 0;
    this.length += data.length;
    if (this.used) {
      const take = Math.min(64 - this.used, data.length);
      this.block.set(data.subarray(0, take), this.used);
      this.used += take; i = take;
      if (this.used < 64) return;
      this.compress(this.block, 0); this.used = 0;
    }
    for (; i + 64 <= data.length; i += 64) this.compress(data, i);
    if (i < data.length) { this.block.set(data.subarray(i), 0); this.used = data.length - i; }
  }
  compress(b, o) {
    const w = this.w;
    for (let j = 0; j < 16; j++) w[j] = (b[o + j * 4] << 24) | (b[o + j * 4 + 1] << 16) | (b[o + j * 4 + 2] << 8) | b[o + j * 4 + 3];
    for (let j = 16; j < 80; j++) { const x = w[j - 3] ^ w[j - 8] ^ w[j - 14] ^ w[j - 16]; w[j] = (x << 1) | (x >>> 31); }
    let [a, bb, c, d, e] = this.h;
    for (let j = 0; j < 80; j++) {
      let f, k;
      if (j < 20) { f = (bb & c) | (~bb & d); k = 0x5A827999; }
      else if (j < 40) { f = bb ^ c ^ d; k = 0x6ED9EBA1; }
      else if (j < 60) { f = (bb & c) | (bb & d) | (c & d); k = 0x8F1BBCDC; }
      else { f = bb ^ c ^ d; k = 0xCA62C1D6; }
      const tmp = (((a << 5) | (a >>> 27)) + f + e + k + w[j]) >>> 0;
      e = d; d = c; c = (bb << 30) | (bb >>> 2); bb = a; a = tmp;
    }
    this.h[0] += a; this.h[1] += bb; this.h[2] += c; this.h[3] += d; this.h[4] += e;
  }
  hex() {
    const bits = this.length * 8;
    const pad = new Uint8Array(((this.used < 56 ? 56 : 120) - this.used) + 8);
    pad[0] = 0x80;
    const view = new DataView(pad.buffer);
    view.setUint32(pad.length - 8, Math.floor(bits / 0x100000000));
    view.setUint32(pad.length - 4, bits >>> 0);
    const length = this.length;
    this.update(pad);
    this.length = length;
    return [...this.h].map((x) => x.toString(16).padStart(8, "0")).join("");
  }
}

const N64_MAGIC = { z64: [0x80, 0x37, 0x12, 0x40], v64: [0x37, 0x80, 0x40, 0x12], n64: [0x40, 0x12, 0x37, 0x80] };

/** Hashes a stream three ways at once: as is, as .z64 (for .v64/.n64 ROMs), and without a SNES copier header. */
async function hashStream(stream, size, onProgress) {
  const raw = new Sha1();
  let format = null;
  let swapped = null;
  let carry = new Uint8Array(0);
  const stripped = size % 1024 === 512 ? new Sha1() : null;
  let offset = 0;
  const reader = stream.getReader();
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    if (offset === 0 && value.length >= 4) {
      const head = [...value.subarray(0, 4)];
      format = Object.keys(N64_MAGIC).find((k) => N64_MAGIC[k].every((b, i) => b === head[i])) || null;
      if (format === "v64" || format === "n64") swapped = new Sha1();
    }
    raw.update(value);
    if (stripped) {
      const skip = Math.max(0, 512 - offset);
      if (skip < value.length) stripped.update(value.subarray(skip));
    }
    if (swapped) {
      const data = new Uint8Array(carry.length + value.length);
      data.set(carry); data.set(value, carry.length);
      const whole = data.length - (data.length % 4);
      const out = new Uint8Array(whole);
      for (let i = 0; i < whole; i += 4) {
        if (format === "v64") { out[i] = data[i + 1]; out[i + 1] = data[i]; out[i + 2] = data[i + 3]; out[i + 3] = data[i + 2]; }
        else { out[i] = data[i + 3]; out[i + 1] = data[i + 2]; out[i + 2] = data[i + 1]; out[i + 3] = data[i]; }
      }
      swapped.update(out);
      carry = data.slice(whole);
    }
    offset += value.length;
    onProgress?.(offset);
  }
  return { raw: raw.hex(), swapped: swapped?.hex() || null, stripped: stripped?.hex() || null, format };
}

/** The files inside a ZIP (no ZIP64), read from its central directory. */
async function zipEntries(file) {
  const tailSize = Math.min(file.size, 65557);
  const tail = new DataView(await file.slice(file.size - tailSize).arrayBuffer());
  let eocd = -1;
  for (let i = tailSize - 22; i >= 0; i--) if (tail.getUint32(i, true) === 0x06054b50) { eocd = i; break; }
  if (eocd < 0) throw new Error("zip");
  const count = tail.getUint16(eocd + 10, true);
  const cdSize = tail.getUint32(eocd + 12, true);
  const cdOffset = tail.getUint32(eocd + 16, true);
  if (cdOffset === 0xFFFFFFFF) throw new Error("zip64");
  const cd = new DataView(await file.slice(cdOffset, cdOffset + cdSize).arrayBuffer());
  const entries = [];
  let p = 0;
  for (let n = 0; n < count && p + 46 <= cd.byteLength; n++) {
    if (cd.getUint32(p, true) !== 0x02014b50) break;
    const method = cd.getUint16(p + 10, true);
    const compressed = cd.getUint32(p + 20, true);
    const size = cd.getUint32(p + 24, true);
    const nameLen = cd.getUint16(p + 28, true);
    const extraLen = cd.getUint16(p + 30, true);
    const commentLen = cd.getUint16(p + 32, true);
    const local = cd.getUint32(p + 42, true);
    const name = new TextDecoder().decode(new Uint8Array(cd.buffer, cd.byteOffset + p + 46, nameLen));
    if (!name.endsWith("/") && !name.startsWith("__MACOSX/") && (method === 0 || method === 8)) entries.push({ name, method, compressed, size, local });
    p += 46 + nameLen + extraLen + commentLen;
  }
  return entries;
}

async function zipStream(file, entry) {
  const head = new DataView(await file.slice(entry.local, entry.local + 30).arrayBuffer());
  const start = entry.local + 30 + head.getUint16(26, true) + head.getUint16(28, true);
  const data = file.slice(start, start + entry.compressed).stream();
  return entry.method === 8 ? data.pipeThrough(new DecompressionStream("deflate-raw")) : data;
}

/** sha1 -> what accepts it: [{ port, asset, version }]. */
function acceptedHashes() {
  const map = new Map();
  for (const p of ports) {
    for (const a of p.assets || []) {
      const text = assetText(p, a);
      (a.accepted || []).forEach((v, i) => {
        const key = v.sha1.toLowerCase();
        if (!map.has(key)) map.set(key, []);
        map.get(key).push({ port: p, asset: a, label: text.label, version: text.accepted[i].label, format: v.format });
      });
    }
  }
  return map;
}

let checkWired = false;
function renderCheck() {
  const result = document.getElementById("check-result");
  const params = new URLSearchParams(location.search);
  const target = byId.get(params.get("port") || "");
  const targetAsset = target?.assets?.find((a) => a.id === params.get("archivo")) || target?.assets?.[0];
  if (!checkWired) {
    checkWired = true;
    const input = document.getElementById("rom-file");
    const drop = document.getElementById("drop");
    input.addEventListener("change", () => { if (input.files[0]) checkFile(input.files[0]); input.value = ""; });
    ["dragenter", "dragover"].forEach((ev) => drop.addEventListener(ev, (e) => { e.preventDefault(); drop.classList.add("over"); }));
    ["dragleave", "drop"].forEach((ev) => drop.addEventListener(ev, (e) => { e.preventDefault(); drop.classList.remove("over"); }));
    drop.addEventListener("drop", (e) => { const f = e.dataTransfer?.files?.[0]; if (f) checkFile(f); });
  }
  if (!result.dataset.busy && !result.dataset.done) {
    result.replaceChildren(target && targetAsset
      ? el("p", { class: "for" }, svg(ICON.check), t("check.for", { label: `${assetText(target, targetAsset).label} · ${target.name}` }))
      : "");
  }
}

async function checkFile(file) {
  const result = document.getElementById("check-result");
  result.dataset.busy = "1";
  delete result.dataset.done;
  const status = el("p", { class: "status", text: t("check.reading", { name: file.name }) });
  const progress = el("progress", { max: 100, value: 0 });
  result.replaceChildren(status, progress);
  try {
    while (!index) await new Promise((r) => setTimeout(r, 200));
    if (!catalogReady()) throw new Error("catalog");
    const map = acceptedHashes();
    let candidates = [{ name: file.name, size: file.size, open: async () => file.stream(), zipped: false }];
    const head = new Uint8Array(await file.slice(0, 4).arrayBuffer());
    if (head[0] === 0x50 && head[1] === 0x4b && head[2] === 0x03 && head[3] === 0x04) {
      let entries;
      try { entries = await zipEntries(file); } catch (e) { throw new Error("zip"); }
      if (!entries.length || typeof DecompressionStream === "undefined") throw new Error("zip");
      candidates = entries.slice(0, 8).map((en) => ({ name: en.name, size: en.size, open: () => zipStream(file, en), zipped: true }));
    }
    const found = [];
    const notes = [];
    const total = candidates.reduce((s, c) => s + c.size, 0) || 1;
    let before = 0;
    for (const c of candidates) {
      status.textContent = t("check.hashing");
      const h = await hashStream(await c.open(), c.size, (n) => { progress.value = Math.min(100, ((before + n) / total) * 100); });
      before += c.size;
      const add = (sha, check, note) => {
        for (const m of map.get(sha) || []) {
          if (c.zipped && !m.asset.zip_ok) continue;
          if (check && !check(m)) continue;
          if (!found.some((x) => x.port === m.port && x.asset === m.asset)) found.push({ ...m, file: c.name, sha });
          if (note && !notes.includes(note)) notes.push(note);
          if (c.zipped) { const z = t("check.zip", { name: c.name }); if (!notes.includes(z)) notes.push(z); }
        }
      };
      add(h.raw);
      if (h.swapped) add(h.swapped, (m) => (m.asset.convert_from || []).includes(h.format), t("check.converted", { from: `.${h.format}` }));
      if (h.stripped) add(h.stripped, (m) => m.asset.strip_copier_header, t("check.header"));
      if (!found.length && candidates.length === 1) notes.push(`SHA-1: ${h.swapped || h.raw}`);
    }
    result.dataset.done = "1";
    const again = el("label", { class: "btn small", for: "rom-file" }, t("check.another"));
    if (found.length) {
      result.replaceChildren(el("div", { class: "verdict ok" },
        el("h2", { text: t("check.match") }),
        el("p", { text: t("check.match.d") }),
        el("ul", { class: "matches" }, found.map((m) => el("li", {},
          coverImage(m.port, "cover tiny"),
          el("div", {},
            el("a", { href: portHref(m.port), "data-link": true, text: m.port.name }),
            el("span", { text: `${m.label} · ${t("check.version", { label: m.version })}` }))))),
        notes.map((n) => el("p", { class: "muted", text: n })),
        again));
    } else {
      result.replaceChildren(el("div", { class: "verdict bad" },
        el("h2", { text: t("check.nomatch") }),
        el("p", { text: t("check.nomatch.d") }),
        notes.map((n) => el("p", { class: "muted mono", text: n })),
        again));
    }
  } catch (e) {
    result.dataset.done = "1";
    result.replaceChildren(el("div", { class: "verdict bad" }, el("p", { text: e.message === "zip" || e.message === "zip64" ? t("check.zip.error") : e.message === "catalog" ? t("catalog.error") : t("check.error") })));
  } finally {
    delete result.dataset.busy;
  }
}

// ---------------------------------------------------------------- suggest a port

const REPO_RE = /^(?:https?:\/\/)?(?:www\.)?github\.com\/([A-Za-z0-9-]+)\/([A-Za-z0-9._-]+?)(?:\.git)?(?:[/?#].*)?$/i;
const SHORT_RE = /^([A-Za-z0-9-]+)\/([A-Za-z0-9._-]+)$/;
// Another forge: https://host/owner/name (Codeberg, Forgejo, Gitea) or https://gitlab.com/group/sub/project.
const FORGE_RE = /^(?:https?:\/\/)?((?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z]{2,})\/([\w.-]+(?:\/[\w.-]+)+)$/i;
const GITLAB_HOSTS = new Set(["gitlab.com"]);
// The catalog's name for a repository link: owner/name on GitHub, host/path anywhere else.
function repoOf(text) {
  const m = REPO_RE.exec(text.trim()) || SHORT_RE.exec(text.trim());
  if (m) return `${m[1]}/${m[2]}`;
  const clean = text.trim().replace(/[?#].*$/, "").replace(/\/-\/.*$/, "").replace(/\/+$/, "").replace(/\.git$/i, "");
  const f = FORGE_RE.exec(clean);
  if (!f) return null;
  const host = f[1].toLowerCase();
  const parts = f[2].split("/");
  if (host === "github.com" || host === "www.github.com") return null;
  if (!GITLAB_HOSTS.has(host) && parts.length > 2) return null;
  return `${host}/${parts.join("/")}`;
}
// A repository's page: GitHub for owner/name, the forge for host/path (the catalog gives it as repo_url).
const onGitHub = (repo) => repo.split("/").length === 2;
const repoWeb = (repo) => (onGitHub(repo) ? `https://github.com/${repo}` : `https://${repo}`);
const forkWeb = (f) => f.repo_url || repoWeb(f.repo);
function catalogPortFor(repo) {
  const r = repo.toLowerCase();
  return ports.find((p) => p.forks.some((f) => f.repo.toLowerCase() === r));
}

let suggestWired = false;
let previewFor = "";
const repoInfo = new Map();
function renderSuggest() {
  if (suggestWired) { updatePreview(); return; }
  suggestWired = true;
  const form = document.getElementById("suggest-form");
  const repoInput = document.getElementById("sg-repo");
  const game = document.getElementById("sg-game");
  let timer;
  repoInput.addEventListener("input", () => { clearTimeout(timer); timer = setTimeout(updatePreview, 450); });
  game.addEventListener("input", () => updatePreview());
  form.addEventListener("submit", sendSuggestion);
  updatePreview();
}

async function fetchRepoInfo(repo) {
  if (repoInfo.has(repo)) return repoInfo.get(repo);
  const info = { repo };
  // Only GitHub is asked from the browser: other forges don't all allow it (CORS).
  if (!onGitHub(repo)) { repoInfo.set(repo, info); return info; }
  try {
    const res = await fetch(`https://api.github.com/repos/${repo}`);
    if (res.status === 404) info.missing = true;
    else if (res.ok) {
      const data = await res.json();
      Object.assign(info, { name: data.full_name, description: data.description, stars: data.stargazers_count, avatar: data.owner?.avatar_url });
      const rel = await fetch(`https://api.github.com/repos/${repo}/releases/latest`);
      if (rel.status === 404) info.release = "none";
      else if (rel.ok) {
        const r = await rel.json();
        info.release = (r.assets || []).some((a) => /\.(apk|zip)$/i.test(a.name)) ? "apk" : "noapk";
        info.tag = r.tag_name;
      }
    }
  } catch (e) { /* offline or rate limited: the preview just says less */ }
  repoInfo.set(repo, info);
  return info;
}

async function updatePreview() {
  const box = document.getElementById("sg-preview");
  const text = document.getElementById("sg-repo").value;
  const game = document.getElementById("sg-game").value.trim();
  const repo = repoOf(text);
  const card = (cover, title, sub, extra) => el("div", { class: "preview-card" },
    el("div", { class: "port" }, el("div", { class: "cover" }, cover), el("div", { class: "name", text: title }), el("div", { class: "plat", text: sub })),
    el("div", { class: "preview-info" }, extra));
  if (!repo) {
    box.replaceChildren(card(el("span", { text: game || "?" }), game || "—", "", el("p", { class: "muted", text: text.trim() ? t("suggest.bad") : t("suggest.preview.empty") })));
    return;
  }
  const existing = catalogReady() ? catalogPortFor(repo) : null;
  if (existing) {
    box.replaceChildren(el("div", { class: "preview-card" }, portCard(existing),
      el("div", { class: "preview-info" }, el("p", { text: t("suggest.exists") }), el("a", { href: portHref(existing), "data-link": true, text: existing.name }))));
    return;
  }
  previewFor = repo;
  if (!repoInfo.has(repo)) box.replaceChildren(card(el("span", { text: game || repo }), game || repo, repo, el("p", { class: "muted", text: t("suggest.preview.loading") })));
  const info = await fetchRepoInfo(repo);
  if (previewFor !== repo) return;
  if (info.missing) {
    box.replaceChildren(card(el("span", { text: game || repo }), game || repo, repo, el("p", { class: "warn", text: t("suggest.preview.missing") })));
    return;
  }
  const cover = info.avatar ? el("img", { src: info.avatar, alt: "" }) : el("span", { text: game || repo });
  const releaseText = info.release === "apk" ? t("suggest.preview.apk", { tag: info.tag })
    : info.release === "noapk" ? t("suggest.preview.noapk")
      : info.release === "none" ? t("suggest.preview.norelease") : t("suggest.preview.unknown");
  box.replaceChildren(card(cover, game || info.name || repo, info.name || repo,
    [el("a", { class: "repo", href: repoWeb(repo), rel: "noopener" }, svg(onGitHub(repo) ? ICON.github : ICON.link), info.name || repo),
      info.description ? el("p", { text: info.description }) : null,
      info.stars != null ? el("p", { class: "muted", text: t("suggest.preview.stars", { n: formatNumber(info.stars) }) }) : null,
      el("p", { class: info.release === "apk" ? "ok" : "warn", text: releaseText })]));
}

async function sendSuggestion(e) {
  e.preventDefault();
  const msg = document.getElementById("sg-msg");
  const button = document.getElementById("sg-send");
  const repo = repoOf(document.getElementById("sg-repo").value);
  const game = document.getElementById("sg-game").value.trim();
  const notes = document.getElementById("sg-notes").value.trim();
  msg.className = "form-msg";
  if (!repo) { msg.textContent = t("suggest.bad"); msg.classList.add("warn"); return; }
  const existing = catalogReady() ? catalogPortFor(repo) : null;
  if (existing) {
    msg.replaceChildren(t("suggest.exists"), " ", el("a", { href: portHref(existing), "data-link": true, text: existing.name }));
    return;
  }
  button.disabled = true;
  msg.textContent = t("suggest.sending");
  try {
    const res = await fetch(`${(index && index.feedback_url) || FEEDBACK_URL}/suggestion`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ repo: repoWeb(repo), game, notes, app: "web" }),
      signal: AbortSignal.timeout(15000),
    });
    const data = await res.json().catch(() => ({}));
    if (res.ok) {
      msg.classList.add("ok");
      msg.replaceChildren(t("suggest.sent"), " ", data.url ? el("a", { href: data.url, rel: "noopener", text: t("suggest.sent.link") }) : "");
      document.getElementById("suggest-form").reset();
      updatePreview();
    } else if (res.status === 422) {
      msg.classList.add("warn");
      msg.textContent = t("suggest.err.repo");
    } else if (res.status === 429) {
      msg.classList.add("warn");
      msg.textContent = t("suggest.err.many");
    } else {
      throw new Error(String(res.status));
    }
  } catch (err) {
    msg.classList.add("warn");
    msg.textContent = t("suggest.err.other");
  } finally {
    button.disabled = false;
  }
}

// ---------------------------------------------------------------- for port developers (sdk/)

// Always in English: it is pasted into the developer's AI agent.
const SDK_PROMPT = "I want to get this Android port into the Recompa catalog (https://recompa.app). " +
  "Read the guide at https://recompa.app/recompa-agent.md (or the attached recompa-agent.md) and follow its " +
  "\"Your task\" section: write recompa.json for this repository, validate it against the schema, make our " +
  "releases publish it, and tell me what I have to do on GitHub. Ask me for anything you can't find in the " +
  "repository, especially the SHA-1 of every game dump the port accepts. Never invent a hash.";
const SDK_FIELDS = ["$schema", "format", "kind", "name", "game", "sort_name", "original_platform", "type", "upstream",
  "license", "description", "genres", "dual_screen", "asset_pattern", "assets", "systems", "developer", "games"];
const SDK_KINDS = ["port", "collection", "emulator", "port-builder"];
const SDK_TOOLS = ["emulator", "port-builder"];
const SDK_FORBIDDEN = ["id", "package", "signer_sha256", "abi", "min_sdk", "verified", "official", "hidden", "channel", "repo"];
const SDK_TYPES = ["recomp", "decomp", "source-port", "emulator"];
const SDK_DELIVERY = ["in_app_picker", "shared_folder", "intent"];
const SDK_GENRES = ["action", "adventure", "platform", "shooter", "rpg", "fighting", "racing", "sports", "strategy",
  "simulation", "puzzle", "horror", "arcade", "music"];
const SHA1_RE = /^[0-9a-f]{40}$/;
let sdkReady = false;
let sdkPlatformsFilled = false;
const sdkHashes = [];   // [{ sha1, label, format }]

async function copyText(text, button) {
  try { await navigator.clipboard.writeText(text); } catch (e) { return; }
  const span = button.querySelector("span") || button;
  const before = span.textContent;
  span.textContent = t("sdk.copied");
  setTimeout(() => { span.textContent = before; }, 1600);
}

function downloadText(name, text) {
  const url = URL.createObjectURL(new Blob([text], { type: "application/json" }));
  const a = el("a", { href: url, download: name });
  document.body.append(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function sdkPlatformIds() {
  return catalogReady() ? (index.platforms || []).map((p) => p.id) : null;
}

/** recompa.json from the generator's form, and what is still missing. */
function sdkBuild() {
  const f = document.getElementById("sdk-form").elements;
  const v = (name) => f[name].value.trim();
  const out = { $schema: "https://recompa.app/schema/recompa.json", format: 1 };
  const tool = SDK_TOOLS.includes(f.kind.value);
  if (tool) out.kind = f.kind.value;
  if (v("name")) out.name = v("name");
  const problems = [];
  if (tool) {
    out.systems = [f.original_platform.value || "n64"];
    if (!out.name) problems.push(t("sdk.p.name"));
  } else {
    out.game = v("game");
    out.original_platform = f.original_platform.value || "n64";
    out.type = f.type.value;
    if (!out.game) problems.push(t("sdk.p.game"));
  }
  if (v("upstream")) out.upstream = v("upstream");
  if (v("description")) out.description = v("description");
  if (!tool && f.dual_screen.checked) out.dual_screen = true;
  if (!out.description) problems.push(t("sdk.p.description"));
  if (!tool && f.has_asset.checked) {
    const delivery = { mode: f.delivery.value };
    if (delivery.mode === "shared_folder" && v("path")) delivery.path = v("path");
    const asset = { id: out.original_platform === "pc" ? "data" : "rom", label: v("asset_label") || t("sdk.gen.assetDefault"),
      accepted: sdkHashes.filter((h) => SHA1_RE.test(h.sha1)).map((h) => ({ sha1: h.sha1, ...(h.label ? { label: h.label } : {}), ...(h.format ? { format: h.format } : {}) })) };
    if (out.original_platform === "n64" && sdkHashes.some((h) => h.convert)) asset.convert_from = ["v64", "n64"];
    asset.delivery = delivery;
    out.assets = [asset];
    if (!v("asset_label")) problems.push(t("sdk.p.label"));
    if (!asset.accepted.length) problems.push(t("sdk.p.hash"));
    if (sdkHashes.some((h) => h.sha1 && !SHA1_RE.test(h.sha1))) problems.push(t("sdk.p.badHash"));
    if (delivery.mode === "shared_folder" && !delivery.path) problems.push(t("sdk.p.path"));
  }
  return { json: JSON.stringify(out, null, 2) + "\n", problems };
}

function sdkRenderOutput() {
  const { json, problems } = sdkBuild();
  document.getElementById("sdk-json").textContent = json;
  const list = document.getElementById("sdk-gen-problems");
  list.replaceChildren(...(problems.length ? problems.map((p) => el("li", { class: "warn", text: p }))
    : [el("li", { class: "ok", text: t("sdk.p.ok") })]));
  const f = document.getElementById("sdk-form").elements;
  const tool = SDK_TOOLS.includes(f.kind.value);
  document.querySelectorAll("#sdk-form .port-only").forEach((n) => { n.hidden = tool; });
  document.querySelectorAll("#sdk-form .tool-only").forEach((n) => { n.hidden = !tool; });
  f.game.required = !tool;
  document.querySelector("#sdk-form .asset-fields").hidden = !f.has_asset.checked;
  document.querySelector("#sdk-form .folder-only").hidden = f.delivery.value !== "shared_folder";
}

function sdkRenderHashes() {
  const box = document.getElementById("sdk-hashes");
  box.replaceChildren(...sdkHashes.map((h, i) => {
    const sha = el("input", { value: h.sha1, placeholder: "SHA-1", "aria-label": "SHA-1", class: "mono", spellcheck: "false" });
    sha.addEventListener("input", () => { h.sha1 = sha.value.trim().toLowerCase(); sdkRenderOutput(); });
    const label = el("input", { value: h.label, placeholder: t("sdk.gen.version"), "aria-label": t("sdk.gen.version") });
    label.addEventListener("input", () => { h.label = label.value.trim(); sdkRenderOutput(); });
    const remove = el("button", { type: "button", class: "icon-x", "aria-label": t("sdk.gen.remove"), text: "×" });
    remove.addEventListener("click", () => { sdkHashes.splice(i, 1); sdkRenderHashes(); sdkRenderOutput(); });
    return el("div", { class: "hash-row" + (h.busy ? " busy" : "") }, sha, label, remove,
      h.note ? el("small", { class: "muted", text: h.note }) : null);
  }));
}

async function sdkHashFiles(files) {
  for (const file of files) {
    const ext = (file.name.split(".").pop() || "").toLowerCase();
    const row = { sha1: "", label: "", format: ext.length <= 5 ? ext : "", busy: true, note: `${file.name} · ${t("sdk.gen.hashing")}` };
    sdkHashes.push(row);
    sdkRenderHashes();
    try {
      const h = await hashStream(file.stream(), file.size);
      if (h.swapped) {
        // A .v64/.n64 ROM: the port reads .z64, which is what Recompa converts it to.
        row.sha1 = h.swapped; row.format = "z64"; row.convert = true;
        row.note = `${file.name} · ${t("sdk.gen.converted")}`;
      } else {
        row.sha1 = h.raw;
        row.note = file.name;
      }
    } catch (e) {
      row.note = `${file.name} · ${t("sdk.gen.hashError")}`;
    }
    row.busy = false;
    sdkRenderHashes();
    sdkRenderOutput();
  }
}

/** What Recompa would make of a recompa.json: [{ level: ok|warn|error, text }]. */
function sdkCheck(text) {
  const out = [];
  const err = (s) => out.push({ level: "error", text: s });
  const warn = (s) => out.push({ level: "warn", text: s });
  let data;
  try { data = JSON.parse(text); } catch (e) { return [{ level: "error", text: t("sdk.c.json", { e: e.message }) }]; }
  if (!data || typeof data !== "object" || Array.isArray(data)) return [{ level: "error", text: t("sdk.c.object") }];
  const ignored = SDK_FORBIDDEN.filter((k) => k in data);
  if (ignored.length) warn(t("sdk.c.ignored", { f: ignored.join(", ") }));
  const unknown = Object.keys(data).filter((k) => !SDK_FIELDS.includes(k) && !SDK_FORBIDDEN.includes(k));
  if (unknown.length) err(t("sdk.c.unknown", { f: unknown.join(", ") }));
  if (data.format !== 1) err(t("sdk.c.format"));
  const kind = data.kind ?? "port";
  if (!SDK_KINDS.includes(kind)) err(t("sdk.c.kind", { v: kind }));
  const needed = SDK_TOOLS.includes(kind) ? ["systems"] : kind === "collection" ? ["games", "type"] : ["game", "original_platform", "type"];
  for (const k of needed) {
    const value = data[k];
    if (!(Array.isArray(value) ? value.length : typeof value === "string" && value)) err(t("sdk.c.required", { f: k }));
  }
  if (kind === "collection" && Array.isArray(data.games) && data.games.length < 2) err(t("sdk.c.games"));
  if (data.type && !SDK_TYPES.includes(data.type)) err(t("sdk.c.type", { v: data.type }));
  const platforms = sdkPlatformIds();
  const used = [data.original_platform, ...(Array.isArray(data.systems) ? data.systems : []),
    ...(Array.isArray(data.games) ? data.games.map((g) => g?.original_platform) : [])].filter(Boolean);
  if (platforms) for (const p of new Set(used)) if (!platforms.includes(p)) warn(t("sdk.c.platform", { v: p }));
  if (SDK_TOOLS.includes(kind) && data.game) warn(t("sdk.c.toolGame"));
  if (data.genres && (!Array.isArray(data.genres) || data.genres.some((g) => !SDK_GENRES.includes(g)))) err(t("sdk.c.genres"));
  if (data.asset_pattern) { try { new RegExp(data.asset_pattern.replace(/^\(\?i\)/, "")); } catch (e) { err(t("sdk.c.pattern")); } }
  if (!data.description) warn(t("sdk.c.noDescription"));
  if (data.assets !== undefined) {
    if (!Array.isArray(data.assets)) err(t("sdk.c.assets"));
    else data.assets.forEach((a, i) => {
      const where = a && a.id ? a.id : `#${i + 1}`;
      if (!a || typeof a !== "object") { err(t("sdk.c.assets")); return; }
      if (!/^[a-z0-9_-]+$/.test(a.id || "")) err(t("sdk.c.assetId", { a: where }));
      if (!a.label) err(t("sdk.c.assetLabel", { a: where }));
      if (!Array.isArray(a.accepted) || a.accepted.some((x) => !SHA1_RE.test(x?.sha1 || ""))) err(t("sdk.c.assetSha", { a: where }));
      else if (!a.accepted.length && !a.manual) warn(t("sdk.c.assetEmpty", { a: where }));
      if (!a.delivery || !SDK_DELIVERY.includes(a.delivery.mode)) err(t("sdk.c.assetDelivery", { a: where }));
    });
  }
  if (!out.some((o) => o.level === "error")) {
    const n = Array.isArray(data.assets) ? data.assets.length : 0;
    out.unshift({ level: "ok", text: t("sdk.c.ok", { n }) });
  }
  return out;
}

function sdkRenderCheck() {
  const text = document.getElementById("sdk-check-input").value.trim();
  const list = document.getElementById("sdk-check-result");
  list.replaceChildren(...(text ? sdkCheck(text).map((o) => el("li", { class: o.level, text: o.text })) : []));
}

function sdkRenderBadge() {
  const id = document.getElementById("sdk-badge-id").value.trim().toLowerCase() || "your-port";
  const es = document.getElementById("sdk-badge-lang").value === "es";
  const file = es ? "badge.svg" : "badge-en.svg";
  const alt = es ? "Disponible en Recompa" : "Available on Recompa";
  const img = document.getElementById("sdk-badge-img");
  img.src = file; img.alt = alt; img.width = es ? 186 : 180;
  document.getElementById("sdk-badge-link").href = `port/${encodeURIComponent(id)}/`;
  document.getElementById("sdk-badge-md").textContent = `[![${alt}](https://recompa.app/${file})](https://recompa.app/port/${id}/)`;
}

function setupSdk() {
  sdkReady = true;
  document.getElementById("sdk-prompt").textContent = SDK_PROMPT;
  document.getElementById("sdk-copy-prompt").addEventListener("click", (e) => copyText(SDK_PROMPT, e.currentTarget));
  const form = document.getElementById("sdk-form");
  form.addEventListener("input", sdkRenderOutput);
  form.addEventListener("change", sdkRenderOutput);
  form.addEventListener("submit", (e) => e.preventDefault());
  document.getElementById("sdk-copy-json").addEventListener("click", (e) => copyText(sdkBuild().json, e.currentTarget));
  document.getElementById("sdk-download-json").addEventListener("click", () => downloadText("recompa.json", sdkBuild().json));
  document.getElementById("sdk-add-hash").addEventListener("click", () => {
    sdkHashes.push({ sha1: "", label: "", format: "" }); sdkRenderHashes(); sdkRenderOutput();
  });
  const drop = document.getElementById("sdk-drop");
  const input = document.getElementById("sdk-file");
  drop.addEventListener("click", () => input.click());
  drop.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); input.click(); } });
  input.addEventListener("change", () => { sdkHashFiles([...input.files]); input.value = ""; });
  drop.addEventListener("dragover", (e) => { e.preventDefault(); drop.classList.add("over"); });
  drop.addEventListener("dragleave", () => drop.classList.remove("over"));
  drop.addEventListener("drop", (e) => { e.preventDefault(); drop.classList.remove("over"); sdkHashFiles([...e.dataTransfer.files]); });
  const check = document.getElementById("sdk-check-input");
  check.addEventListener("input", sdkRenderCheck);
  check.addEventListener("dragover", (e) => e.preventDefault());
  check.addEventListener("drop", async (e) => {
    const file = e.dataTransfer.files[0];
    if (!file) return;
    e.preventDefault();
    check.value = await file.text();
    sdkRenderCheck();
  });
  document.getElementById("sdk-badge-id").addEventListener("input", sdkRenderBadge);
  document.getElementById("sdk-badge-lang").addEventListener("change", sdkRenderBadge);
  document.getElementById("sdk-badge-lang").value = lang === "es" ? "es" : "en";
  document.getElementById("sdk-copy-badge").addEventListener("click", (e) =>
    copyText(document.getElementById("sdk-badge-md").textContent, e.currentTarget));
}

function renderSdk() {
  if (!sdkReady) setupSdk();
  if (catalogReady() && !sdkPlatformsFilled) {
    sdkPlatformsFilled = true;
    const select = document.getElementById("sdk-platforms");
    const current = select.value;
    select.replaceChildren(...(index.platforms || []).map((p) => el("option", { value: p.id, text: p.name })));
    select.value = current || "n64";
    document.getElementById("sdk-port-ids").replaceChildren(...ports.map((p) => el("option", { value: p.id, text: p.name })));
  } else if (!sdkPlatformsFilled && !document.getElementById("sdk-platforms").options.length) {
    document.getElementById("sdk-platforms").append(el("option", { value: "n64", text: "Nintendo 64" }));
  }
  sdkRenderOutput();
  sdkRenderCheck();
  sdkRenderBadge();
}

// ---------------------------------------------------------------- start

setupLang();
setupShowcase();
setupRouter();
setupSearch();
render();
loadRelease();
useCountedDownload();
loadCatalog();
