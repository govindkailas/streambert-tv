// Fork-only (streambert-tv): adapts the Electron renderer to the Capacitor
// Android WebView. Kept in one file so upstream merges rarely conflict; the
// only upstream hook is the import in src/main.jsx.
import {
  confirmGamepadFocus,
  dismissActiveOverlay,
  ensureInitialFocus,
  getGamepadFocus,
  moveGamepadFocus,
  setGamepadFocus,
} from "../utils/gamepadSpatialNav";
import {
  GAMEPAD_EXIT_CHECK_JS,
  GAMEPAD_EXIT_RESET_JS,
} from "../utils/playerGamepadScript";

function postNative(msg) {
  try {
    window.StreambertNative?.postMessage(JSON.stringify(msg));
  } catch {}
}

const isCapacitorNative =
  typeof window !== "undefined" &&
  !window.electron &&
  !!window.Capacitor?.isNativePlatform?.();

let lastFocusedTitle = null; // see focusPlayOnNewTitle()

if (isCapacitorNative) {
  document.documentElement.dataset.platform = "android";
  disableDesktopUpdateCheck();
  shimWebviewAsIframe();
  handleAndroidBack();
  routeRemoteKeysToSpatialNav();
  showPlayerFullscreen();
  handleNativePlayer();
}

// MainActivity plays captured streams natively (the WebView cannot draw
// iframe video on Fire OS). It tells us when it opens and closes.
function handleNativePlayer() {
  window.addEventListener("streambert:native-player-open", () => {
    const frame = activePlayerFrame();
    if (!frame) return;
    frame._tvEmbedUrl = frame.getAttribute("src");
    frame._tvRawSetAttribute("src", "about:blank"); // stop web audio
  });
  window.addEventListener("streambert:android-menu", () => {
    const frame = activePlayerFrame();
    if (frame) openSourcePicker(frame);
  });
  window.addEventListener("streambert:native-player-progress", (e) => {
    const frame = activePlayerFrame();
    if (frame) recordProgress(frame, e.detail);
  });
  window.addEventListener("streambert:native-player-closed", (e) => {
    const frame = activePlayerFrame();
    if (!frame) return;
    const detail = e.detail || {};
    if (!detail.error) recordProgress(frame, detail);
    // "Source" pressed, or the stream failed: let the user pick another.
    if (detail.changeSource || detail.error) {
      openSourcePicker(frame);
      return;
    }
    closePlayer();
  });
  // Picking the source that is already active changes nothing in the page,
  // so reload it here; a different one sets a new src (and re-arms).
  window.addEventListener(
    "click",
    (e) => {
      if (!e.target.closest?.(".source-dropdown__item")) return;
      const frame = activePlayerFrame();
      if (!frame?._tvPicking) return;
      frame._tvPicking = false;
      setTimeout(() => {
        if (frame.isConnected && frame.getAttribute("src") === "about:blank" && frame._tvEmbedUrl) {
          frame.setAttribute("src", frame._tvEmbedUrl);
        }
      }, 300);
    },
    true,
  );
}

// Open the page's own source menu over the (blank) player and focus it.
function openSourcePicker(frame) {
  const button = frame
    .closest(".player-wrap")
    ?.querySelector(".player-overlay-group .player-overlay-btn");
  if (!button) {
    closePlayer();
    return;
  }
  // A source still loading (or failing) in the page: stop it first.
  const src = frame.getAttribute("src");
  if (src && src !== "about:blank") {
    postNative({ type: "disarm-stream-capture" });
    frame._tvEmbedUrl = src;
    frame._tvRawSetAttribute("src", "about:blank");
  }
  frame._tvPicking = true;
  if (!document.querySelector(".source-dropdown")) button.click();
  setTimeout(() => {
    const item =
      document.querySelector(".source-dropdown__item--active") ||
      document.querySelector(".source-dropdown__item");
    if (item) setGamepadFocus(item, { scroll: false });
  }, 100);
}

// The pages track watch progress by polling the player's <video> (see the
// executeJavaScript shim). Native playback stands in for it, and the resume
// point is stored where the pages keep it ("dlTime_<progressKey>", seconds).
function recordProgress(frame, { positionMs, durationMs } = {}) {
  if (!(durationMs > 0) || !(positionMs >= 0)) return;
  const secs = positionMs / 1000;
  frame._tvProgress = {
    currentTime: secs,
    duration: durationMs / 1000,
    // Marks the position as user-chosen, so the pages' "quality change
    // reset" guard never tries to seek the (absent) web video.
    recentUserSeek: true,
    lastUserSeekTo: secs,
  };
  const key = progressKeyFor(frame._tvEmbedUrl || frame.getAttribute("src"));
  if (key) localStorage.setItem(RESUME_PREFIX + key, JSON.stringify(Math.floor(secs)));
}

const RESUME_PREFIX = "streambert_dlTime_";

// The pages' progress key from an embed URL: movie_<id> or tv_<id>_s<S>e<E>.
// Sources addressed by TMDB id use /movie/<id>, /tv/<id>/<s>/<e> or
// tmdb-movie-<id> style paths; others simply don't resume.
function progressKeyFor(src) {
  let path;
  try {
    path = new URL(src).pathname;
  } catch {
    return null;
  }
  let m = path.match(/(?:^|[/-])tv[/-](\d+)\/(\d+)\/(\d+)/);
  if (m) return `tv_${m[1]}_s${m[2]}e${m[3]}`;
  m = path.match(/(?:^|[/-])movie[/-](\d+)(?:[/?]|$)/);
  return m ? `movie_${m[1]}` : null;
}

function resumeMsFor(src) {
  const key = progressKeyFor(src);
  if (!key) return 0;
  try {
    const secs = JSON.parse(localStorage.getItem(RESUME_PREFIX + key));
    return secs > 0 ? secs * 1000 : 0;
  } catch {
    return 0;
  }
}

// Close the open player the way the app's gamepad "leave player" does
// (the pages poll executeJavaScript(GAMEPAD_EXIT_CHECK_JS)); fall back to
// going back a page if that poll isn't running.
function closePlayer() {
  const frame = activePlayerFrame();
  if (!frame) return;
  postNative({ type: "disarm-stream-capture" });
  frame._tvExit = true;
  setTimeout(() => {
    if (activePlayerFrame() === frame) {
      window.dispatchEvent(
        new KeyboardEvent("keydown", { key: "z", ctrlKey: true, bubbles: true }),
      );
    }
  }, 800);
}

// On desktop the player sits inline under the details and the user scrolls
// to it; on a TV it must take over the screen. The "overlay" class makes the
// app's spatial navigation scope itself to the player while it is open.
const PLAYER_OVERLAY_CLASS = "tv-player-overlay";
function showPlayerFullscreen() {
  const style = document.createElement("style");
  style.textContent = `
    html[data-platform="android"] .player-wrap {
      position: fixed !important;
      inset: 0 !important;
      z-index: 9000;
      margin: 0 !important;
      border: none !important;
      border-radius: 0 !important;
    }
    html[data-platform="android"] .player-wrap::before { display: none; }
    html[data-platform="android"] .player-wrap { background: #000; }
    html[data-platform="android"] .player-wrap iframe[src="about:blank"] { visibility: hidden !important; }
    html[data-platform="android"] .player-wrap iframe.gamepad-focused {
      outline: 4px solid var(--accent, #e50914);
      outline-offset: -4px;
    }
  `;
  document.head.appendChild(style);

  let hadPlayer = false;
  const tag = () => {
    const wraps = document.querySelectorAll(".player-wrap");
    if (hadPlayer && wraps.length === 0) {
      postNative({ type: "disarm-stream-capture" });
      lastFocusedTitle = null; // player closed: back onto Play
    }
    hadPlayer = wraps.length > 0;
    for (const el of wraps) {
      if (el.classList.contains(PLAYER_OVERLAY_CLASS)) continue;
      el.classList.add(PLAYER_OVERLAY_CLASS);
      // Newly opened player: focus it so one Select enters the player.
      const frame = el.querySelector("iframe");
      if (frame) setGamepadFocus(frame, { scroll: false });
    }
    if (!hadPlayer) focusPlayOnNewTitle();
  };
  new MutationObserver(tag).observe(document.body, {
    childList: true,
    subtree: true,
  });
  tag();
}

// Opening a movie puts the remote on its Play button, so one Select plays it.
// Once per title, so it never pulls focus back while the user looks around.
function focusPlayOnNewTitle() {
  const title = document.querySelector(".detail-hero .detail-title")?.textContent;
  if (!title) {
    lastFocusedTitle = null;
    return;
  }
  if (title === lastFocusedTitle) return;
  const play = document.querySelector(
    ".detail-hero .detail-actions .btn-primary:not([disabled])",
  );
  if (!play) return;
  lastFocusedTitle = title;
  setGamepadFocus(play, { scroll: false });
}

function activePlayerFrame() {
  return document.querySelector(`.${PLAYER_OVERLAY_CLASS} iframe`);
}

// The Fire TV remote is a keyboard/D-pad device, not a Gamepad, so the app's
// gamepad-driven navigation never sees it, and the WebView's own spatial
// navigation only reaches real buttons (cards are clickable divs). Send the
// D-pad through the app's navigator instead.
function routeRemoteKeysToSpatialNav() {
  const DIRECTIONS = {
    ArrowUp: "up",
    ArrowDown: "down",
    ArrowLeft: "left",
    ArrowRight: "right",
  };
  window.addEventListener(
    "keydown",
    (e) => {
      if (e.altKey || e.ctrlKey || e.metaKey) return;
      const dir = DIRECTIONS[e.key];
      if (dir) {
        e.preventDefault();
        e.stopPropagation();
        moveGamepadFocus(dir);
        return;
      }
      if (e.key !== "Enter") return;
      const el = getGamepadFocus();
      if (!el) {
        e.preventDefault();
        ensureInitialFocus();
        return;
      }
      if (el.tagName === "IFRAME") {
        // Hand the remote to the embedded player; Back takes it back.
        e.preventDefault();
        e.stopPropagation();
        el.focus();
        return;
      }
      if (isTextField(el)) {
        // Enter sent by the on-screen keyboard (submit): let the app see it.
        if (el === e.target && el.dataset.tvKeyboard) return;
        // First press: a key press is a user gesture, so focusing now lets
        // the WebView open the Fire TV keyboard for this field.
        e.preventDefault();
        el.blur(); // re-focus below so the WebView treats it as a new edit
        el.dataset.tvKeyboard = "1";
        el.addEventListener("blur", () => delete el.dataset.tvKeyboard, {
          once: true,
        });
        el.focus();
        el.click();
        return;
      }
      e.preventDefault();
      e.stopPropagation();
      confirmGamepadFocus();
    },
    true,
  );
}

function isTextField(el) {
  if (!(el instanceof HTMLElement)) return false;
  if (el.isContentEditable || el.tagName === "TEXTAREA") return true;
  if (el.tagName !== "INPUT") return false;
  const type = (el.getAttribute("type") || "text").toLowerCase();
  return !["button", "checkbox", "radio", "range", "submit", "reset", "color", "file"].includes(type);
}

// The updater compares against upstream's desktop releases, which are not
// installable here. Users can still turn it on again in Settings.
function disableDesktopUpdateCheck() {
  const KEY = "streambert_autoCheckUpdates";
  const FLAG = "streambert_tv_updateCheckDefaulted";
  if (!localStorage.getItem(FLAG)) {
    localStorage.setItem(KEY, "false");
    localStorage.setItem(FLAG, "1");
  }
}

// Pages render Electron's <webview>, which is an inert element in a normal
// WebView. React creates host elements with document.createElement, so hand
// it an <iframe> instead and emulate the parts of the webview API the pages use.
function shimWebviewAsIframe() {
  const createElement = Document.prototype.createElement;
  Document.prototype.createElement = function (tagName, options) {
    if (typeof tagName === "string" && tagName.toLowerCase() === "webview") {
      return makeIframeWebview(createElement.call(this, "iframe"));
    }
    return createElement.call(this, tagName, options);
  };
}

function makeIframeWebview(frame) {
  frame.setAttribute(
    "allow",
    "autoplay; fullscreen; encrypted-media; picture-in-picture",
  );
  frame.setAttribute("allowfullscreen", "");
  frame.setAttribute("referrerpolicy", "origin");
  // Reachable by the app's spatial navigation ([tabindex] is a candidate).
  frame.setAttribute("tabindex", "0");

  // Electron-only attributes are meaningless on an iframe; drop them.
  const IGNORED = new Set(["partition", "useragent", "allowpopups", "preload"]);
  const setAttribute = frame.setAttribute;
  frame._tvRawSetAttribute = (name, value) => setAttribute.call(frame, name, value);
  frame.setAttribute = function (name, value) {
    const attr = String(name).toLowerCase();
    if (IGNORED.has(attr)) return;
    setAttribute.call(this, name, value);
    if (attr === "src") armStreamCapture(frame, String(value));
  };

  // The pages hide the player until these fire.
  frame.addEventListener("load", () => {
    frame.dispatchEvent(new Event("dom-ready"));
    frame.dispatchEvent(new Event("did-finish-load"));
  });
  frame.addEventListener("error", () => {
    frame.dispatchEvent(new Event("did-fail-load"));
  });

  // Cross-origin frames cannot be scripted. Callers already handle rejection.
  // The pages' "leave player" poll is answered here (see closePlayer()).
  frame.executeJavaScript = (code) => {
    if (code === GAMEPAD_EXIT_CHECK_JS) return Promise.resolve(!!frame._tvExit);
    if (code === GAMEPAD_EXIT_RESET_JS) {
      frame._tvExit = false;
      return Promise.resolve();
    }
    // The pages' progress poll reads the <video>; answer with native playback.
    if (code.includes("duration: v.duration")) return Promise.resolve(frame._tvProgress ?? null);
    return Promise.reject(new Error("executeJavaScript is not available on Android"));
  };
  frame.insertCSS = () => Promise.resolve("");
  frame.getWebContentsId = () => -1;
  frame.getURL = () => frame.src;
  frame.loadURL = (url) => {
    frame.src = url;
    return Promise.resolve();
  };
  frame.reload = () => {
    const src = frame.src;
    frame.src = "about:blank";
    frame.src = src;
  };
  frame.isLoading = () => false;
  frame.setAudioMuted = () => {};
  frame.stop = () => {};
  return frame;
}

// A player frame loading a stream page: let MainActivity catch its playlist.
function armStreamCapture(frame, src) {
  setTimeout(() => {
    if (!frame.isConnected || !frame.closest(".player-wrap")) return;
    if (!/^https?:/i.test(src)) return;
    frame._tvProgress = null;
    postNative({ type: "arm-stream-capture", embedUrl: src, startMs: resumeMsFor(src) });
  }, 0);
}

// MainActivity forwards the remote's Back key as this event instead of
// closing the app. Order: leave fullscreen, close an overlay, go back a page.
function handleAndroidBack() {
  window.addEventListener("streambert:android-back", () => {
    if (document.fullscreenElement) {
      document.exitFullscreen?.().catch(() => {});
      return;
    }
    // Player open: close it in one press, wherever the remote's focus is
    // (focus inside a cross-origin frame can't be pulled back with blur()).
    if (activePlayerFrame()) {
      closePlayer();
      return;
    }
    // Search and the shortcuts sheet close on Escape.
    window.dispatchEvent(
      new KeyboardEvent("keydown", { key: "Escape", bubbles: true }),
    );
    if (dismissActiveOverlay()) return;
    // App maps Ctrl+Z to navigateBack(), which is a no-op at the root page.
    window.dispatchEvent(
      new KeyboardEvent("keydown", { key: "z", ctrlKey: true, bubbles: true }),
    );
  });
}
