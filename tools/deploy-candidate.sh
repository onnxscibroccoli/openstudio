#!/usr/bin/env bash
# Run on the SIM handset in Termux. No root; Android role approval remains interactive.
set -euo pipefail
sha=${1:?Usage: bash tools/deploy-candidate.sh FULL_BUILD_SHA ACTIONS_RUN_ID}
run=${2:?Missing Actions run ID}
[[ "$sha" =~ ^[0-9a-f]{40}$ && "$run" =~ ^[0-9]+$ ]] || exit 2
repo=onnxscibroccoli/openstudio
pkg=dev.openstudio.candidate
tag="candidate-${sha:0:12}"
[[ "$(gh run view "$run" --repo "$repo" --json headSha,status,conclusion --jq '[.headSha,.status,.conclusion]|join(" ")')" == "$sha completed success" ]] || {
    echo "DEPLOY BLOCKED: exact CI run has not completed successfully." >&2
    exit 3
}
command -v rish >/dev/null
rish -c 'id' | grep -q 'uid=2000(shell)'
dir=$(mktemp -d /sdcard/Download/OpenStudio-verify.XXXXXX)
trap 'rm -rf -- "$dir"' EXIT
gh release download "$tag" --repo "$repo" --dir "$dir" --pattern OpenStudio-candidate.apk --pattern SHA256SUMS --pattern BUILD_COMMIT.txt
[[ "$(tr -d '\r\n' < "$dir/BUILD_COMMIT.txt")" == "$sha" ]]
expected=$(awk '$2=="OpenStudio-candidate.apk"{print $1}' "$dir/SHA256SUMS")
[[ "$expected" =~ ^[0-9a-f]{64}$ ]]
apk="$dir/OpenStudio-candidate.apk"
[[ "$(sha256sum "$apk" | cut -d' ' -f1)" == "$expected" ]]
size=$(stat -c %s "$apk")
echo "Verified APK $expected"
# Stream the verified APK from the shell-readable shared folder. Never uninstall on failure.
result=$(rish -c "pm install -r -S $size < '$apk'")
printf '%s\n' "$result"
grep -qx 'Success' <<< "$result"
installed=$(pm path "$pkg" | sed -n '1s/^package://p')
[[ -n "$installed" && "$(sha256sum "$installed" | cut -d' ' -f1)" == "$expected" ]]
for form in bare tel; do
    if [[ "$form" == bare ]]; then
        result=$(rish -c 'cmd package query-activities --user 0 --brief -a android.intent.action.DIAL -c android.intent.category.DEFAULT')
    else
        result=$(rish -c 'cmd package query-activities --user 0 --brief -a android.intent.action.DIAL -c android.intent.category.DEFAULT -d tel:5550100')
    fi
    grep -F "$pkg/" <<< "$result" || { echo "FAIL: $form ACTION_DIAL" >&2; exit 4; }
done
# Open the dial UI without placing a call.
rish -c "am start -W --user 0 -a android.intent.action.DIAL -p $pkg"
rish -c "dumpsys package $pkg | grep -E 'versionCode=|versionName='"
rish -c "dumpsys role | grep -A5 -E 'android.app.role.(DIALER|CALL_SCREENING)'"
echo "PASS: signed update installed, installed digest matched, both dial intents resolve."
echo "User must approve role prompts in Set up OpenStudio; live cellular media not tested."

