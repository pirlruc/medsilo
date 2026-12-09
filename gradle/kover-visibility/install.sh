#!/bin/sh
# Compile the visibility agent and keep the Gradle wrapper attached to it.
# `./gradlew wrapper` rewrites gradlew; the wrapper task runs this again.
set -eu
cd "$(dirname "$0")/../.."
src=gradle/kover-visibility/KoverVisibilityAgent.java
jar=gradle/kover-visibility/kover-visibility-agent.jar
if [ ! -f "$jar" ] || [ "$src" -nt "$jar" ]; then
    classes=$(mktemp -d)
    javac --release 17 -d "$classes" "$src"
    manifest=$(mktemp)
    printf '%s\n' \
        'Premain-Class: com.pirlruc.medsilo.gradle.KoverVisibilityAgent' \
        'Can-Redefine-Classes: true' \
        >"$manifest"
    jar --create --file "$jar" --manifest "$manifest" -C "$classes" .
    rm -rf "$classes" "$manifest"
fi
python3 - <<'PY'
from pathlib import Path
path = Path("gradlew")
text = path.read_text()
marker = "kover-visibility-agent.jar"
if marker in text:
    raise SystemExit(0)
needle = '# Add default JVM options here.'
block = '''# Kover 0.9.11 still assigns Configuration.isVisible. Gradle 9.8 reports that
# as a deprecation, and warning.mode=fail stops the build. The agent drops
# those invokes. The daemon is not started in this directory, so the path
# has to be absolute. A caller -Dorg.gradle.jvmargs replaces the properties
# file, so the agent is appended there too.
AGENT="$APP_HOME/gradle/kover-visibility/kover-visibility-agent.jar"
SRC="$APP_HOME/gradle/kover-visibility/KoverVisibilityAgent.java"
# The jar is gitignored. A fresh checkout, including CI, has to compile it
# before the JVM is asked to load the agent.
if [ ! -f "$AGENT" ] || [ "$SRC" -nt "$AGENT" ]; then
    classes=$(mktemp -d)
    javac --release 17 -d "$classes" "$SRC"
    manifest=$(mktemp)
    printf '%s\n' \
        'Premain-Class: com.pirlruc.medsilo.gradle.KoverVisibilityAgent' \
        'Can-Redefine-Classes: true' \
        >"$manifest"
    jar --create --file "$AGENT" --manifest "$manifest" -C "$classes" .
    rm -rf "$classes" "$manifest"
fi
found_jvmargs=0
for arg in "$@"; do
    case $arg in
        -Dorg.gradle.jvmargs=*)
            found_jvmargs=1
            value=${arg#-Dorg.gradle.jvmargs=}
            case $value in
                *kover-visibility-agent.jar*)
                    set -- "$@" "$arg"
                    ;;
                *)
                    set -- "$@" "-Dorg.gradle.jvmargs=$value -javaagent:$AGENT"
                    ;;
            esac
            ;;
        *)
            set -- "$@" "$arg"
            ;;
    esac
    shift
done
if [ "$found_jvmargs" -eq 0 ]; then
    set -- "$@" "-Dorg.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8 -javaagent:$AGENT"
fi

'''
if needle not in text:
    raise SystemExit("gradlew has no JVM options marker")
path.write_text(text.replace(needle, block + needle, 1))
PY
