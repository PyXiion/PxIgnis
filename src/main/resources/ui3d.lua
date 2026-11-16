-- core:ui3d — flat UI panels in the world built from virtual displays. 1 unit = 1 block.
--
--   local ref = require "core:ref"
--   local ui  = require "core:ui3d"
--   local score = ref.new(0)
--   local p = ui.panel { at = pos, facing = "north", width = 3 } {
--     ui.col { gap = 0.05, pad = 0.1,
--       ui.text(function() return "Score: " .. score:get() end),
--       ui.button { "+1", onClick = function(player) score:inc() end },
--     },
--   }
--   p:remove()
--
-- Trees are descriptors (plain tables); a panel instantiates them: layout engine, one set of displays per widget,
-- bindings for Ref/function props. Hover comes from a per-tick ray vs panel-plane test, clicks from one interaction
-- display ("shield") over the panel plus the same ray test.
--
-- The parts are internal modules in `ui3d/`: `geometry` (frames, ray mapping, layout, hit-test), `theme` (styles and
-- icon resolution), `widgets` (widget kinds and their displays), `nodes` (instantiation, bindings, `ui.each` and
-- `ui.list` children), `scroll` (list windows, clamping, scrollbar parts, wheel steps), `dsl` (descriptor constructors)
-- and `panel` (panels, instances, hover, clicks, the hotbar wheel, sounds).
local geometry = require "core:ui3d.geometry"
local styles = require "core:ui3d.theme"
local widgets = require "core:ui3d.widgets"
local dsl = require "core:ui3d.dsl"
local panel = require "core:ui3d.panel"

return {
    frame = geometry.frame, offset = geometry.offset, project = geometry.project, flat = geometry.flat,
    layout = geometry.layout, hit = geometry.hit,
    theme = styles.theme, resolveStyle = styles.resolveStyle, itemSprite = styles.itemSprite,
    resolveIcon = styles.resolveIcon, iconComponent = styles.iconComponent,
    partsWidth = widgets.partsWidth, wrapText = widgets.wrapText,
    col = dsl.col, row = dsl.row, stack = dsl.stack, text = dsl.text, button = dsl.button, icon = dsl.icon,
    item = dsl.item, head = dsl.head, bar = dsl.bar, toggle = dsl.toggle, box = dsl.box, show = dsl.show,
    each = dsl.each, list = dsl.list, scrollbar = dsl.scrollbar,
    panel = panel.panel,
}
