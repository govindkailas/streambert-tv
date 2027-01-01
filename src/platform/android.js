// Fork-only (streambert-tv): adapts the Electron renderer to the Capacitor
// Android WebView. Kept in one file so upstream merges rarely conflict; the
// only upstream hook is the import in src/main.jsx.
import {
  confirmGamepadFocus,
  dismissActiveOverlay,
  ensureInitialFocus,
  getGamepadFocus,
  moveGamepadFocus,
} from "../utils/gamepadSpatialNav";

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

  // Electron-only attributes are meaningless on an iframe; drop them.
  const IGNORED = new Set(["partition", "useragent", "allowpopups", "preload"]);
  const setAttribute = frame.setAttribute;
  frame.setAttribute = function (name, value) {
    if (IGNORED.has(String(name).toLowerCase())) return;
    return setAttribute.call(this, name, value);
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
  frame.executeJavaScript = () =>
    Promise.reject(new Error("executeJavaScript is not available on Android"));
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

// MainActivity forwards the remote's Back key as this event instead of
// closing the app. Order: leave fullscreen, close an overlay, go back a page.
function handleAndroidBack() {
  window.addEventListener("streambert:android-back", () => {
    if (document.fullscreenElement) {
      document.exitFullscreen?.().catch(() => {});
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
