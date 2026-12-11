---
title: Storage
description: Persistent JSON key-value storage via mc.data and player.data.
---

PxIgnis provides persistent JSON key-value storage for global and per-player data.

| Scope | File |
|---|---|
| Global (`mc.data`) | `config/ignis/storage/global.json` |
| Per-player (`player.data`) | `config/ignis/storage/players/<uuid>.json` |

```lua
mc.data.welcomeMessage = "Welcome!"
ctx.player.data.coins = (ctx.player.data.coins or 0) + 100
```

Data tables behave like ordinary Lua tables and support nested writes (`data.stats.kills = 5`). Assign `nil` to delete a key.

In [`player.connect`](/reference/events#event-reference), `e.connection.data` opens the same persistent data by UUID
before world entry. Use it during the connection event and its dialog callbacks.

## Saving

Data is written to disk automatically on:

- Server stop
- Player disconnect (per-player data only)
- The configuration dialog flow ends (the connecting player's data)
- `/ignis reload`
- Every 5 minutes (only modified tables)
- `player:saveData()` (writes that player's table immediately if modified)

Per-player data is unloaded from memory on disconnect while remaining on disk.

## Validation and JSON mapping

Values are validated when saved, not when assigned. Invalid values cause that table's save to fail with the offending path (for example `data.shop.items[3]: function`) while other tables still save.

- **Disallowed**: functions, userdata, coroutines, cyclic references, `NaN`/`Infinity`, and keys that are neither strings nor integers.
- **Lists vs objects**: tables with contiguous keys `1..n` serialize as JSON arrays; all other tables (including `{}`) serialize as JSON objects.
- **Integer keys**: object keys that are integers serialize as strings (`{[1001] = 1}` becomes `{"1001": 1}`) and parse back as integers, so string keys containing only digits (`"1001"`) become numbers after reload.
- **Numbers**: whole numbers within 64-bit integer range serialize as integers; all other numbers serialize as doubles.

If a JSON file cannot be parsed on load, PxIgnis renames it to `<name>.corrupt-<timestamp>` and starts with an empty table.
