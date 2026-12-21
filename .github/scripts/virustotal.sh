#!/usr/bin/env bash
# Uploads (or re-analyses) the latest release APK on VirusTotal and records the
# result between the scan markers of the release notes. Needs GH_TOKEN, GH_REPO, VT_API_KEY.
set -euo pipefail
API=https://www.virustotal.com/api/v3
vt() { curl -sS --fail-with-body -H "x-apikey: $VT_API_KEY" "$@"; }

TAG=$(gh release view --json tagName -q .tagName)
DIR=$(mktemp -d)
gh release download "$TAG" --pattern '*.apk' --dir "$DIR"
APK=$(ls "$DIR"/*.apk | head -1)
SHA=$(sha256sum "$APK" | cut -d' ' -f1)
echo "Scanning $(basename "$APK") ($SHA)"

# A known file is re-analysed with today's engines; a new one is uploaded.
if vt "$API/files/$SHA" -o /dev/null 2>/dev/null; then
  ANALYSIS=$(vt -X POST "$API/files/$SHA/analyse" | jq -r .data.id)
else
  ANALYSIS=$(vt -X POST "$API/files" -F "file=@$APK" | jq -r .data.id)
fi

# The free API allows four requests a minute.
for _ in $(seq 1 40); do
  sleep 30
  STATUS=$(vt "$API/analyses/$ANALYSIS" | jq -r .data.attributes.status)
  [ "$STATUS" = completed ] && break
done
[ "$STATUS" = completed ] || { echo "::error::VirusTotal analysis did not finish in time"; exit 1; }

STATS=$(vt "$API/files/$SHA" | jq -c .data.attributes.last_analysis_stats)
FLAGGED=$(jq '.malicious + .suspicious' <<< "$STATS")
TOTAL=$(jq '.malicious + .suspicious + .undetected + .harmless' <<< "$STATS")
DAY=$(date -u +%Y-%m-%d)
echo "Result: $FLAGGED of $TOTAL engines flagged the APK"

LINE="**VirusTotal:** $FLAGGED of $TOTAL engines flagged \`$(basename "$APK")\` on $DAY. [Full report](https://www.virustotal.com/gui/file/$SHA). SHA-256 \`$SHA\`."
gh release view "$TAG" --json body -q .body > "$DIR/notes.md"
python3 - "$DIR/notes.md" "$LINE" <<'PY'
import re, sys
path, line = sys.argv[1], sys.argv[2]
body = open(path).read()
block = "<!-- scan -->\n" + line + "\n<!-- /scan -->"
if "<!-- scan -->" in body:
    body = re.sub(r"<!-- scan -->.*?<!-- /scan -->", lambda _: block, body, flags=re.S)
else:
    body = body.rstrip() + "\n\n" + block + "\n"
open(path, "w").write(body)
PY
gh release edit "$TAG" --notes-file "$DIR/notes.md"
echo "$LINE" >> "$GITHUB_STEP_SUMMARY"
