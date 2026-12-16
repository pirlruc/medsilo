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
# The calendar flows need one synthetic LOCAL calendar owned by the device, never a real account.
CAL_NAME="MedSilo Test"
CAL_ACCOUNT="synthetic"
CAL_BASE="content://com.android.calendar"
CAL_SYNC="caller_is_syncadapter=true&account_name=$CAL_ACCOUNT&account_type=LOCAL"
CAL_PERMISSIONS=(android.permission.READ_CALENDAR android.permission.WRITE_CALENDAR)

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

# Ids of every calendar this fixture owns, one per line (empty when there is none).
calendar_ids() {
	adb shell "content query --uri $CAL_BASE/calendars --projection _id --where \"account_name='$CAL_ACCOUNT' AND account_type='LOCAL'\"" 2>/dev/null |
		tr -d '\r' | sed -n 's/.*_id=\([0-9][0-9]*\).*/\1/p'
}

calendar_teardown() {
	local id
	while read -r id; do
		[[ -n "$id" ]] || continue
		adb shell "content delete --uri '$CAL_BASE/events?$CAL_SYNC' --where 'calendar_id=$id'" >/dev/null 2>&1 || true
		adb shell "content delete --uri '$CAL_BASE/calendars/$id?$CAL_SYNC'" >/dev/null 2>&1 || true
	done < <(calendar_ids)
	local permission
	for permission in "${CAL_PERMISSIONS[@]}"; do
		adb shell pm revoke "$APP" "$permission" >/dev/null 2>&1 || true
	done
}

calendar_setup() {
	calendar_teardown
	adb shell "content insert --uri '$CAL_BASE/calendars?$CAL_SYNC' \
		--bind account_name:s:$CAL_ACCOUNT --bind account_type:s:LOCAL \
		--bind name:s:medsilo-test --bind 'calendar_displayName:s:$CAL_NAME' \
		--bind calendar_color:i:-16776961 --bind calendar_access_level:i:700 \
		--bind visible:i:1 --bind sync_events:i:1 \
		--bind ownerAccount:s:$CAL_ACCOUNT --bind calendar_timezone:s:UTC" >/dev/null
	if [[ -z "$(calendar_ids)" ]]; then
		echo "maestro: could not create the synthetic calendar" >&2
		return 1
	fi
}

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

trap calendar_teardown EXIT
calendar_setup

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
