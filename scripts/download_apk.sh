#!/usr/bin/env bash
set -euo pipefail

package="${PACKAGE:?PACKAGE is required}"
out="${OUT_DIR:-/tmp/apk_analy}"
tools="${TOOLS_DIR:-$out/tools}"
rm -rf "$out/dl" "$out/splits" "$out/dex" "$out/base.apk"
mkdir -p "$out/dl" "$out/splits" "$out/dex" "$tools"

if [[ ! -x "$tools/apkeep" ]]; then
  gh release download --repo EFForg/apkeep \
    --pattern 'apkeep-x86_64-unknown-linux-gnu' -D "$tools" --clobber
  mv "$tools/apkeep-x86_64-unknown-linux-gnu" "$tools/apkeep"
  chmod +x "$tools/apkeep"
fi

if [[ ! -x "$tools/jadx/bin/jadx" ]]; then
  rm -rf "$tools/jadx" "$tools"/jadx-*.zip
  gh release download --repo skylot/jadx --pattern 'jadx-[0-9]*.zip' -D "$tools" --clobber
  mkdir -p "$tools/jadx"
  unzip -q "$tools"/jadx-[0-9]*.zip -d "$tools/jadx"
fi

umask 077
apkeep_ini="$tools/apkeep.ini"
trap 'rm -f "$apkeep_ini"' EXIT
aas_token="${GPLAY_AAS_TOKEN:-}"
if [[ "$aas_token" == Aas_et/* ]]; then
  aas_token="aas_et/${aas_token#Aas_et/}"
fi
cat > "$apkeep_ini" <<EOF
[google]
email = ${GPLAY_EMAIL:?GPLAY_EMAIL is required}
aas_token = ${aas_token}
EOF

"$tools/apkeep" \
  -a "$package" \
  -d google-play \
  -i "$apkeep_ini" \
  --accept-tos \
  -o split_apk=true,locale=ja_JP,timezone=Asia/Tokyo \
  "$out/dl"
rm -f "$apkeep_ini"

while IFS= read -r -d '' bundle; do
  unzip -q -o "$bundle" -d "$out/dl/unpacked"
done < <(find "$out/dl" -maxdepth 2 \( -name '*.apks' -o -name '*.xapk' \) -print0)

all_apks=()
while IFS= read -r -d '' candidate; do
  all_apks+=("$candidate")
done < <(find "$out/dl" -type f -name '*.apk' -print0 | sort -z)

base_apk=""
base_size=0
for candidate in "${all_apks[@]}"; do
  base_name="$(basename "$candidate")"
  if [[ "$base_name" == "base.apk" || "$base_name" == "${package}.apk" ]] \
      && unzip -l "$candidate" | grep -q ' classes\.dex$'; then
    base_apk="$candidate"
    break
  fi
  if unzip -l "$candidate" | grep -q ' classes\.dex$'; then
    size=$(stat -c %s "$candidate")
    if (( size > base_size )); then
      base_apk="$candidate"
      base_size="$size"
    fi
  fi
done

if [[ -z "$base_apk" ]]; then
  echo "::error::Failed to locate base APK containing classes.dex for $package" >&2
  find "$out/dl" -maxdepth 3 -type f -printf '%p %s bytes\n' >&2 || true
  exit 1
fi

cp "$base_apk" "$out/base.apk"
split_idx=0
for candidate in "${all_apks[@]}"; do
  if [[ "$candidate" == "$base_apk" ]]; then
    continue
  fi
  dest="$out/splits/$(basename "$candidate")"
  if [[ -e "$dest" ]]; then
    split_idx=$((split_idx + 1))
    dest="$out/splits/${split_idx}_$(basename "$candidate")"
  fi
  cp "$candidate" "$dest"
done

unzip -q -o -j "$out/base.apk" 'classes*.dex' -d "$out/dex"

rm -rf "$out/jadx"
mkdir -p "$out/jadx"
"$tools/jadx/bin/jadx" --no-res -d "$out/jadx" "$out/base.apk" >"$out/jadx.log" 2>&1 || true
chmod -R a+rX "$out"

echo "Downloaded and decompiled $package -> $out/base.apk"
find "$out/dex" -maxdepth 1 -name 'classes*.dex' -printf '  %f %s bytes\n' | sort
find "$out/splits" -maxdepth 1 -name '*.apk' -printf '  split: %f %s bytes\n' | sort || true
