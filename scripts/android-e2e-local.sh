#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [[ -z "$sdk" && -f local.properties ]]; then
    sdk=$(sed -n 's/^sdk.dir=//p' local.properties)
fi
: "${sdk:?Set ANDROID_HOME to your Android SDK}"
export ANDROID_HOME="$sdk"
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
mkdir -p "$ANDROID_AVD_HOME"
if sdkmanager=$(command -v sdkmanager) && [[ -x "${sdkmanager%/*}/avdmanager" ]]; then
    sdk_tools="${sdkmanager%/*}"
else
    sdk_tools="$sdk/cmdline-tools/latest/bin"
fi
if [[ ! -x "$sdk_tools/sdkmanager" ]]; then
    sdk_tools="$sdk/cmdline-tools/bin"
fi
if [[ ! -x "$sdk_tools/sdkmanager" || ! -x "$sdk_tools/avdmanager" ]]; then
    echo "Install Android SDK Command-Line Tools or point ANDROID_HOME to a complete SDK." >&2
    exit 1
fi

mkdir -p build/e2e
sdk_install=("$sdk_tools/sdkmanager" --sdk_root="$sdk")
if [[ -x "$sdk_tools/android" ]]; then
    sdk_install=("$sdk_tools/android" --sdk "$sdk" sdk install)
fi

install_sdk_package() {
    local package=$1
    local log attempt
    for attempt in 1 2 3; do
        log="build/e2e/sdk-${package//;/_}-attempt-$attempt.log"
        if "${sdk_install[@]}" "$package" 2>&1 | tee "$log"; then
            return 0
        fi
        if (( attempt == 3 )) || ! tail -c 65536 "$log" | grep -Eiq 'Error reading Zip|Failed to download|timed out|connection reset|unexpected end|HTTP (502|503|504)'; then
            return 1
        fi
        echo "Retrying the Android SDK download for $package."
        sleep "$((attempt * 5))"
    done
}

if [[ "${E2E_INSTALL_EMULATOR:-}" == true ]]; then
    install_sdk_package platform-tools
    install_sdk_package emulator
fi

selection=${1:-all}
mode=${2:-all}
if [[ -z "${E2E_APK:-}" ]]; then
    ./gradlew :app:assembleE2e
fi
apk=${E2E_APK:-app/build/outputs/apk/e2e/app-e2e.apk}
if [[ ! -f "$apk" ]]; then
    echo "E2E APK not found: $apk" >&2
    exit 1
fi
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
failed=0
while read -r api image target arch; do
    package="system-images;android-$image;$target;$arch"
    name="quickmemo_e2e_api_${image//./_}"
    if [[ "$arch" != x86_64 ]]; then
        name="${name}_$arch"
    fi
    port=$((5556 + (api - 24) * 2))
    # Older Goldfish kernels can panic when the guest has 4 GiB of RAM.
    memory=2048
    if (( api >= 36 )); then
        memory=4096
    fi
    serial="emulator-$port"
    if "$sdk/platform-tools/adb" devices | grep -q "^$serial[[:space:]]"; then
        echo "Emulator port occupied: $serial" >&2
        failed=1
        continue
    fi
    if [[ ! -f "$sdk/system-images/android-$image/$target/$arch/package.xml" ]] && ! install_sdk_package "$package"; then
        failed=1
        continue
    fi
    if ! "$sdk/emulator/emulator" -list-avds | grep -Fxq "$name"; then
        if ! "$sdk_tools/avdmanager" create avd --name "$name" --package "$package" --device pixel_6 <<<no; then
            failed=1
            continue
        fi
        if ! "$sdk/emulator/emulator" -list-avds | grep -Fxq "$name"; then
            echo "AVD $name was not registered in $ANDROID_AVD_HOME." >&2
            failed=1
            continue
        fi
    fi
    for attempt in 1 2; do
        log="build/e2e/api-$image-attempt-$attempt"
        "$sdk/emulator/emulator" -avd "$name" -port "$port" -no-window -no-snapshot -no-audio \
            -no-boot-anim -cores 2 -memory "$memory" -skin 1080x2400 -gpu swiftshader \
            -partition-size 8192 -show-kernel > "$log-emulator.log" 2>&1 &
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
        retry=false
        if [[ "$booted" == true ]]; then
            result=0
            ANDROID_SERIAL="$serial" node scripts/android-e2e.mjs "$apk" "$mode" 2>&1 | tee "$log.log" || result=$?
            if (( result == 0 )); then
                cleanup
                break
            fi
            if (( result == 75 )); then
                retry=true
            fi
        fi
        state=$(timeout 5 "$sdk/platform-tools/adb" -s "$serial" get-state 2>/dev/null || true)
        timeout 10 "$sdk/platform-tools/adb" -s "$serial" logcat -b all -d -t 2500 > "$log-android.log" 2>&1 || true
        cleanup
        if (( attempt == 1 )) && [[ "$retry" == true || "$booted" != true || "$state" != device ]]; then
            echo "API $image reported an emulator startup or connection failure. Restarting once." >&2
            continue
        fi
        failed=1
        break
    done
done <<<"$rows"
exit "$failed"
