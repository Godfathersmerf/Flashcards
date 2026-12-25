#!/usr/bin/env bash
# Signs an APK with the private key from the SIGNING_KEYS secret: signing/sign.sh <baby|kana> <app.apk>
# With "check" instead of an APK, only opens the key and shows its fingerprint, which is not secret.
# The first keys are public (they are in this repository), so they no longer prove anything. They are still
# needed here once more: the APK carries a statement by the old key that the new one replaces it, which is
# what lets an app that is already installed accept the update. Android 9 and newer then trust only the new key.
set -euo pipefail
app=$1 apk=$2
root=$(cd "$(dirname "$0")/.." && pwd)
case $app in
  baby) old=$root/baby-feeding/android/app/baby.keystore old_pass=babyfeeding alias=baby ;;
  kana) old=$root/app/kana.keystore old_pass=kanacards alias=kana ;;
  *) echo "Unknown app $app" >&2; exit 1 ;;
esac
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT; chmod 700 "$tmp"
printf %s "$SIGNING_KEYS" | tr -d ' \r\n' | base64 -d > "$tmp/keys.json"
python3 -I - "$tmp" "$app" <<'PY'
import base64, json, sys
d, app = sys.argv[1:]
k = json.load(open(d + "/keys.json"))
open(d + "/new.p12", "wb").write(base64.b64decode(k[app]))
open(d + "/pass", "w").write(k["pass"] + "\n")
PY
if [ "$apk" = check ]; then
  keytool -list -v -keystore "$tmp/new.p12" -storepass:file "$tmp/pass" -alias "$alias" | grep "SHA256:"
  exit
fi
printf '%s\n' "$old_pass" > "$tmp/old_pass"
signer=$(command -v apksigner || ls "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -1)
"$signer" rotate --out "$tmp/lineage" \
  --old-signer --ks "$old" --ks-key-alias "$alias" --ks-pass "file:$tmp/old_pass" \
  --new-signer --ks "$tmp/new.p12" --ks-key-alias "$alias" --ks-pass "file:$tmp/pass"
"$signer" sign --lineage "$tmp/lineage" --rotation-min-sdk-version 28 \
  --ks "$old" --ks-key-alias "$alias" --ks-pass "file:$tmp/old_pass" \
  --next-signer --ks "$tmp/new.p12" --ks-key-alias "$alias" --ks-pass "file:$tmp/pass" "$apk"
rm -f "$apk.idsig"
"$signer" verify --print-certs --min-sdk-version 28 "$apk" | grep -i "SHA-256" 
