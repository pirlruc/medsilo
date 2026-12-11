#!/usr/bin/env bash
# CUI-TEST-002 device flows. GitHub Actions skips this, and so does a host with no device.
# Maestro stays in the android-maestro image; do not install it on the host.
# Only the synthetic fixtures under fixtures/synthetic/ are pushed to the device.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
IMAGE="ghcr.io/pirlruc/android-maestro@sha256:aba49b8d5f8d87c291a6e6c59b9163d071ade024f85de61e87be1c9869b030da"
APP="com.pirlruc.medsilo"
FIXTURES=(
	"fixtures/synthetic/records/synthetic-lab-report.pdf"
	"fixtures/synthetic/labs/synthetic-lab-report.png"
	"fixtures/synthetic/readings/meter-no-unit.csv"
)
DEVICE_DIR="/sdcard/Download"

if [[ -n "${GITHUB_ACTIONS:-}" ]]; then
	echo "maestro: skipped on GitHub Actions"
	exit 0
fi

sdk="${ANDROID_HOME:-$HOME/Android/Sdk}"
if ! command -v adb >/dev/null 2>&1; then
	PATH="$sdk/platform-tools:$PATH"
fi
if ! command -v adb >/dev/null 2>&1; then
	echo "maestro: skipped, adb is not on PATH"
	exit 0
fi

if ! adb devices | awk 'NR > 1 && $2 == "device" { found = 1 } END { exit !found }'; then
	echo "maestro: skipped, no device"
	exit 0
fi

export JAVA_HOME="${JAVA_HOME:-/opt/android-studio/jbr}"
export ANDROID_HOME="$sdk"
(cd "$ROOT" && ./gradlew :app:installDebug --no-daemon)

# The picker flows open the fixtures from Download; the media scan makes them show up there.
for fixture in "${FIXTURES[@]}"; do
	adb push "$ROOT/$fixture" "$DEVICE_DIR/" >/dev/null
done
adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null 2>&1 || true

os="$(docker info --format '{{.OperatingSystem}}' 2>/dev/null || true)"
args=(--rm)
if [[ "$os" == *"Docker Desktop"* ]]; then
	# The container reaches the host adb server over the Docker Desktop gateway, so it must listen on all interfaces.
	adb kill-server >/dev/null 2>&1 || true
	adb -a start-server >/dev/null 2>&1
	adb wait-for-device
	args+=(--add-host=host.docker.internal:host-gateway)
	args+=(-e "ADB_SERVER_SOCKET=tcp:host.docker.internal:5037")
else
	args+=(--network host)
fi

status=0
docker run "${args[@]}" \
	-v "$sdk/platform-tools:/opt/platform-tools:ro" \
	-e PATH="/opt/platform-tools:/opt/maestro/bin:/opt/java/openjdk/bin:/usr/bin" \
	-v "$ROOT:/workspace" \
	-w /workspace \
	"$IMAGE" \
	maestro test .maestro || status=$?

for fixture in "${FIXTURES[@]}"; do
	adb shell rm -f "$DEVICE_DIR/$(basename "$fixture")" >/dev/null 2>&1 || true
done
adb shell pm clear "$APP" >/dev/null 2>&1 || true
exit "$status"
