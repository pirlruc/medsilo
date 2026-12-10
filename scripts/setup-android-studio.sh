#!/usr/bin/env bash
# One-time setup so Android Studio can sync, build and run medsilo.
#
# Kover 0.9.11 calls Configuration.setVisible, which Gradle 9.8+ reports as a
# deprecation, and org.gradle.warning.mode=fail (KT-BUILD-005) stops the build.
# ./gradlew attaches gradle/kover-visibility/kover-visibility-agent.jar to drop
# that call. Android Studio does not run the gradlew script, and the daemon
# cannot load an agent by relative path, so this script:
#   1. compiles the agent with the JDK in JAVA_HOME (default: Android Studio's jbr),
#   2. copies it to $GRADLE_USER_HOME/kover-visibility/,
#   3. sets org.gradle.jvmargs in $GRADLE_USER_HOME/gradle.properties to the
#      project's jvmargs plus that absolute -javaagent path.
#
# The user-level jvmargs apply to every Gradle build on this machine that does not
# pass -Dorg.gradle.jvmargs (./gradlew always passes it). The agent only drops the
# Kover setVisible call. Re-run after `git pull` changes the agent. Remove the
# line from gradle.properties to undo.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
GRADLE_HOME_DIR="${GRADLE_USER_HOME:-$HOME/.gradle}"
PROPS="$GRADLE_HOME_DIR/gradle.properties"
DEST_DIR="$GRADLE_HOME_DIR/kover-visibility"
DEST="$DEST_DIR/kover-visibility-agent.jar"

if [ -z "${JAVA_HOME:-}" ]; then
	for candidate in /opt/android-studio/jbr "$HOME/android-studio/jbr" \
		"/Applications/Android Studio.app/Contents/jbr/Contents/Home"; do
		if [ -x "$candidate/bin/javac" ]; then
			JAVA_HOME="$candidate"
			break
		fi
	done
fi
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
	echo "error: set JAVA_HOME to a JDK 17+ (Android Studio: <install>/jbr)" >&2
	exit 1
fi
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

bash "$ROOT/gradle/kover-visibility/install.sh"
mkdir -p "$DEST_DIR"
cp "$ROOT/gradle/kover-visibility/kover-visibility-agent.jar" "$DEST"

project_args=$(sed -n 's/^org\.gradle\.jvmargs=//p' "$ROOT/gradle.properties" | tail -n 1)
if [ -z "$project_args" ]; then
	echo "error: org.gradle.jvmargs is missing from $ROOT/gradle.properties" >&2
	exit 1
fi

mkdir -p "$GRADLE_HOME_DIR"
touch "$PROPS"
python3 - "$PROPS" "$project_args" "$DEST" <<'PY'
import re
import sys
from pathlib import Path

props, project_args, agent = Path(sys.argv[1]), sys.argv[2], sys.argv[3]
lines = props.read_text().splitlines()
agent_arg = f"-javaagent:{agent}"
out, replaced = [], False
for line in lines:
    if line.startswith("org.gradle.jvmargs="):
        value = line.split("=", 1)[1]
        value = re.sub(r"\s*-javaagent:\S*kover-visibility-agent\.jar", "", value).strip()
        out.append(f"org.gradle.jvmargs={value} {agent_arg}".replace("= ", "="))
        replaced = True
    else:
        out.append(line)
if not replaced:
    out.append(f"org.gradle.jvmargs={project_args} {agent_arg}")
props.write_text("\n".join(out) + "\n")
PY

echo "Agent: $DEST"
echo "Updated: $PROPS"
grep '^org.gradle.jvmargs=' "$PROPS"
echo "Stop running daemons so the new JVM args apply: ./gradlew --stop"
