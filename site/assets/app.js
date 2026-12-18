(function () {
  const root = document.documentElement;
  const themeBtn = document.getElementById("theme-toggle");

  function applyTheme(next) {
    root.setAttribute("data-theme", next);
    try { localStorage.setItem("relais-theme", next); } catch (_) {}
  }

  if (themeBtn) {
    themeBtn.addEventListener("click", () => {
      const current = root.getAttribute("data-theme") === "light" ? "light" : "dark";
      applyTheme(current === "dark" ? "light" : "dark");
    });
  }

  // Mobile menu toggle
  const menuBtn = document.getElementById("mobile-menu-btn");
  const navLinks = document.getElementById("nav-links");
  if (menuBtn && navLinks) {
    menuBtn.addEventListener("click", () => {
      const open = navLinks.classList.toggle("is-open");
      menuBtn.setAttribute("aria-expanded", String(open));
    });
    navLinks.querySelectorAll("a").forEach((link) => {
      link.addEventListener("click", () => {
        navLinks.classList.remove("is-open");
        menuBtn.setAttribute("aria-expanded", "false");
      });
    });
  }

  // Device showcase mode switcher (Desktop | Mobile)
  const deviceSwitchBtns = document.querySelectorAll("[data-device-switch]");
  function syncDeviceButtons(mode) {
    deviceSwitchBtns.forEach((btn) => {
      const active = btn.getAttribute("data-device-switch") === mode;
      btn.setAttribute("aria-pressed", String(active));
    });
  }
  const initialDevice = root.getAttribute("data-device") === "mobile" ? "mobile" : "desktop";
  syncDeviceButtons(initialDevice);
  deviceSwitchBtns.forEach((btn) => {
    btn.addEventListener("click", () => {
      const next = btn.getAttribute("data-device-switch") === "mobile" ? "mobile" : "desktop";
      root.setAttribute("data-device", next);
      syncDeviceButtons(next);
    });
  });

  // Showcase screen switcher (scoped per Desktop / Mobile panel)
  document.querySelectorAll(".showcase-panel").forEach((panel) => {
    const screenImg = panel.querySelector(".showcase-img");
    const screenTabs = panel.querySelectorAll("[data-screen-src]");
    screenTabs.forEach((btn) => {
      btn.addEventListener("click", () => {
        if (!screenImg) return;
        screenTabs.forEach((b) => b.setAttribute("aria-selected", "false"));
        btn.setAttribute("aria-selected", "true");
        const nextSrcset = btn.getAttribute("data-screen-srcset");
        if (nextSrcset) screenImg.srcset = nextSrcset;
        else screenImg.removeAttribute("srcset");
        screenImg.src = btn.getAttribute("data-screen-src");
        screenImg.alt = btn.getAttribute("data-screen-alt") || screenImg.alt;
      });
    });
  });

  // Open & scroll to unsigned install notes disclosure when clicking card anchor links
  document.querySelectorAll("[data-open-install-notes]").forEach((link) => {
    link.addEventListener("click", (e) => {
      const target = document.getElementById("install-notes");
      if (target) {
        e.preventDefault();
        target.open = true;
        target.scrollIntoView({ behavior: "smooth", block: "center" });
      }
    });
  });

  // OS detection for hero CTA + download card highlight
  function detectOs() {
    const ua = (navigator.userAgent || "").toLowerCase();
    if (/iphone|ipad|ipod/.test(ua)) return "ios";
    if (ua.includes("android")) return "android";
    if (ua.includes("mac os") || ua.includes("macintosh")) return "macos";
    if (ua.includes("windows")) return "windows";
    return "linux";
  }

  const detectedOs = detectOs();
  document.querySelectorAll("[data-os-card]").forEach((card) => {
    if (card.getAttribute("data-os-card") === detectedOs) {
      card.classList.add("is-detected");
    }
  });

  const heroDlBtn = document.getElementById("hero-primary-dl");
  const matchingCard = document.querySelector(`[data-os-card="${detectedOs}"] a[data-dl-primary]`);
  if (heroDlBtn && matchingCard) {
    const label = heroDlBtn.getAttribute("data-label-" + detectedOs);
    if (label) {
      const span = heroDlBtn.querySelector("[data-hero-dl-label]");
      if (span) span.textContent = label;
    }
    heroDlBtn.setAttribute("href", matchingCard.getAttribute("href"));
  }

  // Interactive Reticulum mesh transport switcher
  const meshTabs = document.querySelectorAll("[data-mesh-tab]");
  const meshRange = document.getElementById("mesh-spec-range");
  const meshBitrate = document.getElementById("mesh-spec-bitrate");
  const meshOffline = document.getElementById("mesh-spec-offline");
  const meshDesc = document.getElementById("mesh-spec-desc");
  const meshPaths = document.querySelectorAll("[data-mesh-path]");

  meshTabs.forEach((tab) => {
    tab.addEventListener("click", () => {
      const id = tab.getAttribute("data-mesh-tab");
      meshTabs.forEach((t) => t.setAttribute("aria-selected", "false"));
      tab.setAttribute("aria-selected", "true");
      if (meshRange) meshRange.textContent = tab.getAttribute("data-range") || "";
      if (meshBitrate) meshBitrate.textContent = tab.getAttribute("data-bitrate") || "";
      if (meshOffline) meshOffline.textContent = tab.getAttribute("data-offline") || "";
      if (meshDesc) meshDesc.textContent = tab.getAttribute("data-desc") || "";
      meshPaths.forEach((p) => {
        const active = p.getAttribute("data-mesh-path") === id;
        p.setAttribute("stroke", active ? "#2de0a7" : "#25494d");
        p.setAttribute("stroke-width", active ? "3.2" : "1.6");
        p.setAttribute("stroke-opacity", active ? "1" : "0.45");
      });
    });
  });

  // One-click clipboard copy
  document.querySelectorAll("[data-copy-text]").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const text = btn.getAttribute("data-copy-text") || "";
      const copiedLabel = btn.getAttribute("data-copied-label") || "Copied!";
      const orig = btn.textContent;
      try {
        await navigator.clipboard.writeText(text);
        btn.textContent = copiedLabel;
        setTimeout(() => { btn.textContent = orig; }, 1600);
      } catch (_) {}
    });
  });

  // Command Palette (Ctrl+K / Cmd+K)
  const backdrop = document.getElementById("cmdk-backdrop");
  const input = document.getElementById("cmdk-input");
  const items = Array.from(document.querySelectorAll("[data-cmdk-action]"));
  const openBtn = document.getElementById("cmdk-open-btn");

  function openPalette() {
    if (!backdrop) return;
    backdrop.hidden = false;
    if (input) { input.value = ""; filterItems(""); input.focus(); }
  }
  function closePalette() {
    if (backdrop) backdrop.hidden = true;
  }
  function filterItems(q) {
    const query = q.trim().toLowerCase();
    items.forEach((el) => {
      const hay = (el.textContent || "").toLowerCase();
      el.hidden = query.length > 0 && !hay.includes(query);
    });
  }

  if (openBtn) openBtn.addEventListener("click", openPalette);
  if (backdrop) {
    backdrop.addEventListener("click", (e) => {
      if (e.target === backdrop) closePalette();
    });
  }
  if (input) {
    input.addEventListener("input", () => filterItems(input.value));
  }
  document.addEventListener("keydown", (e) => {
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
      e.preventDefault();
      if (backdrop && !backdrop.hidden) closePalette(); else openPalette();
    } else if (e.key === "Escape" && backdrop && !backdrop.hidden) {
      closePalette();
    }
  });
  items.forEach((el) => {
    el.addEventListener("click", () => {
      const act = el.getAttribute("data-cmdk-action");
      closePalette();
      if (act === "toggle-theme" && themeBtn) themeBtn.click();
      else if (act === "download-os") {
        if (heroDlBtn) heroDlBtn.click();
        else window.location.href = document.body.getAttribute("data-dl-href") || "/#download";
      }
      else if (act && act.startsWith("http")) window.open(act, "_blank", "noopener");
      else if (act) window.location.href = act;
    });
  });
})();
