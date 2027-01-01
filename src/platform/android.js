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
  window.addEventListener("streambert:native-player-closed", (e) => {
    const frame = activePlayerFrame();
    if (!frame) return;
    if (e.detail?.error && frame._tvEmbedUrl) {
      // Stream failed: bring the embed back (without re-capturing) so another
      // source can be picked from the player's source menu.
      frame._tvRawSetAttribute("src", frame._tvEmbedUrl);
      return;
    }
    closePlayer();
  });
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
    html[data-platform="android"] .player-wrap iframe.gamepad-focused {
      outline: 4px solid var(--accent, #e50914);
      outline-offset: -4px;
    }
  `;
  document.head.appendChild(style);

  let hadPlayer = false;
  const tag = () => {
    const wraps = document.querySelectorAll(".player-wrap");
    if (hadPlayer && wraps.length === 0) postNative({ type: "disarm-stream-capture" });
    hadPlayer = wraps.length > 0;
    for (const el of wraps) {
      if (el.classList.contains(PLAYER_OVERLAY_CLASS)) continue;
      el.classList.add(PLAYER_OVERLAY_CLASS);
      // Newly opened player: focus it so one Select enters the player.
      const frame = el.querySelector("iframe");
      if (frame) setGamepadFocus(frame, { scroll: false });
    }
  };
  new MutationObserver(tag).observe(document.body, {
    childList: true,
    subtree: true,
  });
  tag();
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
    if (/^https?:/i.test(src)) postNative({ type: "arm-stream-capture", embedUrl: src });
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
