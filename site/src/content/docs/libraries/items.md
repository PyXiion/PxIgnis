---
title: items
description: Define custom items with scripted callbacks and CustomModelData.
---

`core:items` defines reusable item templates backed by `custom_model_data` and event callbacks.

```lua
local items = require "core:items"

local wand = items.define {
    id = "stick",
    modelData = 1001,
    name = "&5Magic Wand",
    lore = { "&7Right-click to cast" },
    unbreakable = true,
    onUse = function(player, hand, item, template)
        player:sendMessage("&5*whoosh*")
    end,
}

register {
    "wand",
    run = function(ctx)
        ctx.player:give(wand:make(1))
    end,
}
```

Items match by `id` and `modelData`. If `modelData` is omitted, every item with that base `id` triggers the template's callbacks. IDs without a namespace default to `minecraft:`.

`core:items` registers its listeners once on `require`, so all templates share one listener per event. Give players a [resource pack](https://minecraft.wiki/w/Resource_pack) overriding `custom_model_data` on the base item to render custom textures.

## Reference

### `items.define(opts)`

Registers an item template and returns it.

| Field | Type | Description |
|---|---|---|
| `id` | `string` | Required base item ID (e.g. `"stick"`) |
| `modelData` | `number?` | `custom_model_data` integer |
| `key` | `string?` | Internal identifier (auto-generated if omitted) |
| `name` | `string?` | Display name (`&` color codes supported) |
| `lore` | `string[]?` | Lore lines |
| `unbreakable` | `boolean?` | Unbreakable flag |

Returning `false` from a cancellable callback cancels the underlying event:

| Callback | Signature | Cancellable |
|---|---|:---:|
| `onUse` | `fn(player, hand, item, template)` | Yes |
| `onAttack` | `fn(player, target, item, template)` | Yes |
| `onConsume` | `fn(player, item, template)` | Yes |
| `onPickup` | `fn(player, item, count, template)` | Yes |
| `onInteractEntity` | `fn(player, entity, hand, item, template)` | Yes |
| `onTick` | `fn(player, item, hand, template)` (`hand` is `"main"\|"off"`) | No |
| `onInventoryTick` | `fn(player, item, slot, template)` (`slot` is 1-based) | No |

### `template:make(count?)`

Creates an [`ItemStack`](/reference/itemstack-api) from the template.

### `template:matches(item)`

Returns `true` if `item` matches the template.

### `template:has(player)`

Returns `true` if `player` has a matching item in their inventory.

### `items.is(item, template)`

Returns `true` if `item` matches `template`.

### `items.find(item)`

Returns the matching template for `item`, or `nil`.

### `items.has(player, template)`

Returns `true` if `player` has a matching item in their inventory.
