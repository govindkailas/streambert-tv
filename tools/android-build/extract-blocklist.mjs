#!/usr/bin/env node
// Extracts BLOCKED_HOSTS from the Electron main process (index.js) into a
// plain list the Android WebView filter reads, so both apps share upstream's
// ad/tracker list. Run by the Gradle preBuild step (android/app/build.gradle).
// Output lines: "<host>\t<path prefix>", where host may start with "*.".
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const out = process.argv[2] || resolve(root, "android/app/src/main/assets/blocked-hosts.txt");

const src = readFileSync(resolve(root, "index.js"), "utf8");
const block = src.match(/const BLOCKED_HOSTS = \[([\s\S]*?)\];/);
if (!block) {
  console.error("extract-blocklist: BLOCKED_HOSTS not found in index.js");
  process.exit(1);
}

const lines = [];
for (const [, pattern] of block[1].matchAll(/["'`]([^"'`]+)["'`]/g)) {
  // Electron match pattern: <scheme>://<host><path>
  const m = pattern.match(/^[^:]+:\/\/([^/]+)(\/.*)?$/);
  if (!m) continue;
  const host = m[1].toLowerCase();
  const path = (m[2] || "/*").replace(/\*$/, "");
  lines.push(`${host}\t${path || "/"}`);
}

mkdirSync(dirname(out), { recursive: true });
writeFileSync(out, lines.join("\n") + "\n");
console.log(`extract-blocklist: ${lines.length} patterns -> ${out}`);
