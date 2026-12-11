#!/usr/bin/env bash
# Reproducible local build of the Paper 26.3 build 273 experiment; no network.
set -euo pipefail
if [[ $# != 6 && $# != 7 ]]; then
  echo "Usage: build.sh <unpacked-paper-dir> <gradle-9.8.2-lib> <pxluanova-core.jar> <pxluanova-jse.jar> <bcel-6.8.2.jar> <fabric-loader.jar> [out-dir]" >&2
  exit 2
fi
: "${JAVA_HOME:?Set JAVA_HOME to a Java 25 JDK}"
paper=$(realpath "$1"); compiler=$(realpath "$2"); core=$(realpath "$3"); jse=$(realpath "$4")
bcel=$(realpath "$5"); version_parser=$(realpath "$6")
out=$(realpath -m "${7:-build/paper-26.3-273}")
mkdir -p "$out"
cd "$(dirname "$0")/../.."
server="$paper/versions/26.3/paper-26.3.jar"
printf '%s  %s\n' 8f7a7e5bcf7c0554866b8786aa91255355f4e2f51c7b37dfb04c28a4b6488de8 "$server" | sha256sum -c -
stdlib="$compiler/kotlin-stdlib-2.4.10.jar"
coroutines="$compiler/kotlinx-coroutines-core-jvm-1.10.2.jar"
asm="$paper/libraries/org/ow2/asm/asm/9.11.1/asm-9.11.1.jar"
asm_tree="$paper/libraries/org/ow2/asm/asm-tree/9.11.1/asm-tree-9.11.1.jar"
runtime=("$core" "$jse" "$bcel" "$stdlib" "$coroutines" "$version_parser")
for file in "${runtime[@]}" "$asm" "$asm_tree"; do [[ -f "$file" ]] || { echo "Missing $file" >&2; exit 2; }; done
mapfile -d '' libs < <(find "$paper/libraries" -type f -name '*.jar' -print0 | sort -z)
cp=$(printf ':%s' "$server" "${runtime[@]}" "$compiler/annotations-24.0.1.jar" "${libs[@]}")
cp=${cp#:}
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/classes" "$work/agent"
mapfile -d '' kt < <(find src/main/java src/version-26.3/kotlin src/paper/kotlin -name '*.kt' \
  ! -name FabricPlatform.kt ! -name FabricIgnis.kt ! -name WorldBackend.kt -print0 | sort -z)
mapfile -d '' java < <(find src/main/java -name '*.java' ! -path '*/mixins/*' -print0 | sort -z)
"$JAVA_HOME/bin/java" -Xmx1800m -cp "$compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -jvm-target 25 -no-stdlib -no-reflect -classpath "$cp" -d "$work/classes" "${kt[@]}" "${java[@]}"
if (( ${#java[@]} )); then
  "$JAVA_HOME/bin/javac" -proc:none -cp "$cp:$work/classes" -d "$work/classes" "${java[@]}"
fi
mapfile -d '' agent < <(find src/paperHook/java -name '*.java' -print0 | sort -z)
"$JAVA_HOME/bin/javac" -proc:none -cp "$asm:$asm_tree" -d "$work/agent" "${agent[@]}"
python3 tools/paper/package.py "$out" "$work" "$asm" "$asm_tree" "${runtime[@]}"
