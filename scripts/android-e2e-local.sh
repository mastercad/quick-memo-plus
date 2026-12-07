#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [[ -z "$sdk" && -f local.properties ]]; then
    sdk=$(sed -n 's/^sdk.dir=//p' local.properties)
fi
: "${sdk:?Set ANDROID_HOME to your Android SDK}"
export ANDROID_HOME="$sdk"
sdk_tools="$sdk/cmdline-tools/latest/bin"
if [[ ! -x "$sdk_tools/sdkmanager" ]]; then
    sdk_tools="$sdk/cmdline-tools/bin"
fi
if [[ ! -x "$sdk_tools/sdkmanager" || ! -x "$sdk_tools/avdmanager" ]]; then
    echo "Install Android SDK Command-Line Tools or point ANDROID_HOME to a complete SDK." >&2
    exit 1
fi

selection=${1:-all}
mode=${2:-all}
./gradlew :app:assembleE2e
matrix=$(node scripts/android-e2e-matrix.mjs)
rows=$(node -e '
    const selection = process.argv[2];
    const rows = JSON.parse(process.argv[1]).include.filter(row => selection === "all" ||
        row.image === selection || (selection === "37" && row.image === "37.0"));
    if (!rows.length) process.exit(1);
    for (const row of rows) console.log([row.api, row.image, row.target, row.arch].join(" "));
' "$matrix" "$selection")

emulator_pid=
serial=
cleanup() {
    if [[ -n "$emulator_pid" ]]; then
        timeout 10 "$sdk/platform-tools/adb" -s "$serial" emu kill >/dev/null 2>&1 || kill "$emulator_pid" 2>/dev/null || true
        wait "$emulator_pid" 2>/dev/null || true
        emulator_pid=
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
mkdir -p build/e2e
failed=0
while read -r api image target arch; do
    package="system-images;android-$image;$target;$arch"
    name="quickmemo_e2e_api_${image//./_}"
    port=$((5556 + (api - 24) * 2))
    serial="emulator-$port"
    if "$sdk/platform-tools/adb" devices | grep -q "^$serial[[:space:]]"; then
        echo "Emulator port occupied: $serial" >&2
        failed=1
        continue
    fi
    if [[ ! -f "$sdk/system-images/android-$image/$target/$arch/package.xml" ]] && ! "$sdk_tools/sdkmanager" "$package"; then
        failed=1
        continue
    fi
    if ! "$sdk/emulator/emulator" -list-avds | grep -Fxq "$name"; then
        if ! "$sdk_tools/avdmanager" create avd --name "$name" --package "$package" --device pixel_6 <<<no; then
            failed=1
            continue
        fi
    fi
    "$sdk/emulator/emulator" -avd "$name" -port "$port" -no-window -no-snapshot -no-audio \
        -skin 1080x2400 -gpu swiftshader -partition-size 8192 > "build/e2e/api-$image-emulator.log" 2>&1 &
    emulator_pid=$!
    boot_deadline=$((SECONDS + 600))
    booted=false
    while (( SECONDS < boot_deadline )); do
        if [[ $(timeout 3 "$sdk/platform-tools/adb" -s "$serial" shell getprop sys.boot_completed 2>/dev/null) == 1 ]]; then
            booted=true
            break
        fi
        kill -0 "$emulator_pid" 2>/dev/null || break
        sleep 2
    done
    if [[ "$booted" != true ]]; then
        echo "API $image did not boot. See build/e2e/api-$image-emulator.log." >&2
        failed=1
    elif ! ANDROID_SERIAL="$serial" node scripts/android-e2e.mjs app/build/outputs/apk/e2e/app-e2e.apk "$mode" 2>&1 | tee "build/e2e/api-$image.log"; then
        failed=1
    fi
    cleanup
done <<<"$rows"
exit "$failed"
