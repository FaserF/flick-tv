#!/bin/sh
# Frontend dependency installer with zero-token fallback to public FaserF/repo-template.
set -eu

log_msg() {
  level="$1"
  shift
  printf '[%s] %s\n' "$level" "$*"
}

if [ "$#" -lt 1 ]; then
  log_msg "ERROR" "Usage: $0 <frontend_dir> [node_auth_token]"
  exit 1
fi

frontend_dir="$1"
token="${2:-${NODE_AUTH_TOKEN:-}}"
rt_ref="${REPO_TEMPLATE_REF:-main}"

if [ ! -d "$frontend_dir" ]; then
  log_msg "ERROR" "Frontend directory not found: ${frontend_dir}"
  exit 1
fi

# 1. Try authenticated GitHub Packages install when a token is provided.
if [ -n "$token" ]; then
  log_msg "INFO" "Installing frontend dependencies using provided GitHub token..."
  if NODE_AUTH_TOKEN="$token" npm --prefix "$frontend_dir" install --no-audit --no-fund --legacy-peer-deps; then
    exit 0
  fi
  log_msg "WARN" "Authenticated npm install failed. Falling back to FaserF/repo-template@${rt_ref}..."
else
  log_msg "INFO" "No NODE_AUTH_TOKEN configured. Using public FaserF/repo-template@${rt_ref} fallback for @faserf/* packages..."
fi

# 2. Zero-token fallback: build & pack @faserf/* packages from public FaserF/repo-template.
rt_tmp="$(mktemp -d)"
pkg_backup="${rt_tmp}/package.json.orig"
lock_backup="${rt_tmp}/package-lock.json.orig"
npmrc_backup="${rt_tmp}/.npmrc.orig"
had_lock=0
had_npmrc=0

cp "${frontend_dir}/package.json" "$pkg_backup"
if [ -f "${frontend_dir}/package-lock.json" ]; then
  cp "${frontend_dir}/package-lock.json" "$lock_backup"
  had_lock=1
fi
if [ -f "${frontend_dir}/.npmrc" ]; then
  cp "${frontend_dir}/.npmrc" "$npmrc_backup"
  had_npmrc=1
fi

restore_and_cleanup() {
  cp "$pkg_backup" "${frontend_dir}/package.json" 2>/dev/null || true
  if [ "$had_lock" -eq 1 ]; then
    cp "$lock_backup" "${frontend_dir}/package-lock.json" 2>/dev/null || true
  else
    rm -f "${frontend_dir}/package-lock.json" 2>/dev/null || true
  fi
  if [ "$had_npmrc" -eq 1 ]; then
    cp "$npmrc_backup" "${frontend_dir}/.npmrc" 2>/dev/null || true
  else
    rm -f "${frontend_dir}/.npmrc" 2>/dev/null || true
  fi
  rm -rf "$rt_tmp"
}

rt_url="https://codeload.github.com/FaserF/repo-template/tar.gz/${rt_ref}"
rt_src="${rt_tmp}/src"
packs_dir="${rt_tmp}/packs"
mkdir -p "$rt_src" "$packs_dir"

log_msg "INFO" "Fetching ${rt_url}..."
if ! RT_URL="$rt_url" RT_OUT="${rt_tmp}/rt.tar.gz" node -e '
const fs = require("node:fs");
(async () => {
  const res = await fetch(process.env.RT_URL, { redirect: "follow" });
  if (!res.ok) throw new Error("HTTP " + res.status);
  const buf = Buffer.from(await res.arrayBuffer());
  fs.writeFileSync(process.env.RT_OUT, buf);
})().catch((err) => { console.error(err); process.exit(1); });
'; then
  log_msg "ERROR" "Failed to download FaserF/repo-template@${rt_ref}"
  restore_and_cleanup
  exit 1
fi

if ! tar -xzf "${rt_tmp}/rt.tar.gz" -C "$rt_src"; then
  log_msg "ERROR" "Failed to extract FaserF/repo-template@${rt_ref}"
  restore_and_cleanup
  exit 1
fi

rt_ft="$(find "$rt_src" -maxdepth 2 -type d -name frontend-template | head -n 1)"
if [ -z "$rt_ft" ] || [ ! -d "$rt_ft" ]; then
  log_msg "ERROR" "frontend-template directory missing in FaserF/repo-template@${rt_ref}"
  restore_and_cleanup
  exit 1
fi

rm -f "${rt_ft}/.npmrc"
if ! npm --prefix "$rt_ft" install --no-audit --no-fund --legacy-peer-deps; then
  log_msg "ERROR" "Failed to install repo-template frontend workspace dependencies"
  restore_and_cleanup
  exit 1
fi

for ws in update-client notifications ui-core pwa-core addon-ui toolchain; do
  if [ -d "${rt_ft}/${ws}" ]; then
    log_msg "INFO" "Building @faserf workspace: ${ws}..."
    if ! npm --prefix "$rt_ft" --workspace="$ws" run build; then
      log_msg "ERROR" "Failed to build @faserf workspace: ${ws}"
      restore_and_cleanup
      exit 1
    fi
  fi
done

for pkg_dir in shared-tokens update-client notifications ui-core pwa-core addon-ui toolchain; do
  if [ -d "${rt_ft}/${pkg_dir}" ]; then
    if ! npm pack "${rt_ft}/${pkg_dir}" --pack-destination "$packs_dir" >/dev/null; then
      log_msg "ERROR" "Failed to pack @faserf package: ${pkg_dir}"
      restore_and_cleanup
      exit 1
    fi
  fi
done

rm -f "${frontend_dir}/.npmrc" "${frontend_dir}/package-lock.json"
if ! FRONTEND_DIR="$frontend_dir" PACKS_DIR="$packs_dir" node -e '
const fs = require("node:fs");
const path = require("node:path");
const frontendDir = process.env.FRONTEND_DIR;
const packsDir = process.env.PACKS_DIR;
const pkgPath = path.join(frontendDir, "package.json");
const pkg = JSON.parse(fs.readFileSync(pkgPath, "utf8"));
const map = {};
for (const file of fs.readdirSync(packsDir)) {
  if (!file.endsWith(".tgz")) continue;
  if (file.startsWith("faserf-tokens-")) map["@faserf/tokens"] = "file:" + path.join(packsDir, file);
  else if (file.startsWith("faserf-update-client-")) map["@faserf/update-client"] = "file:" + path.join(packsDir, file);
  else if (file.startsWith("faserf-ui-core-")) map["@faserf/ui-core"] = "file:" + path.join(packsDir, file);
  else if (file.startsWith("faserf-pwa-core-")) map["@faserf/pwa-core"] = "file:" + path.join(packsDir, file);
  else if (file.startsWith("faserf-addon-ui-")) map["@faserf/addon-ui"] = "file:" + path.join(packsDir, file);
  else if (file.startsWith("faserf-notifications-")) map["@faserf/notifications"] = "file:" + path.join(packsDir, file);
  else if (file.startsWith("faserf-toolchain-")) map["@faserf/toolchain"] = "file:" + path.join(packsDir, file);
}
for (const section of ["dependencies", "devDependencies"]) {
  if (!pkg[section]) continue;
  for (const [name, ref] of Object.entries(map)) {
    if (Object.prototype.hasOwnProperty.call(pkg[section], name)) {
      pkg[section][name] = ref;
    }
  }
}
pkg.dependencies = pkg.dependencies || {};
for (const [name, ref] of Object.entries(map)) {
  if (!pkg.dependencies[name] && !(pkg.devDependencies && pkg.devDependencies[name])) {
    pkg.dependencies[name] = ref;
  }
}
pkg.overrides = Object.assign({}, pkg.overrides || {}, map);
fs.writeFileSync(pkgPath, JSON.stringify(pkg, null, 2) + "\n");
'; then
  log_msg "ERROR" "Failed to rewrite ephemeral package.json overrides"
  restore_and_cleanup
  exit 1
fi

install_rc=0
if ! npm --prefix "$frontend_dir" install --no-audit --no-fund --legacy-peer-deps; then
  log_msg "ERROR" "Frontend npm install failed even with repo-template@${rt_ref} fallback"
  install_rc=1
fi

restore_and_cleanup
exit "$install_rc"
