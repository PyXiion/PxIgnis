#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
workspace="$work/examples"

mkdir -p "$workspace/lib"
cp template/lua-package/init.lua "$workspace/"
cp template/lua-package/lib/util.lua "$workspace/lib/"
cp tools/pxdev-fixture/panel.lua "$workspace/"
luac5.2 -p "$workspace/init.lua" "$workspace/lib/util.lua" "$workspace/panel.lua"

ln -s "$PWD/lua-types" "$work/lua-types"
cat > "$workspace/.luarc.json" <<'JSON'
{
  "runtime.version": "Lua 5.2",
  "runtime.builtin": { "io": "disable", "os": "disable", "debug": "disable" },
  "workspace.library": ["../lua-types"]
}
JSON

"${LUALS:-lua-language-server}" --check="$workspace" --checklevel=Hint --logpath="$workspace/log"
