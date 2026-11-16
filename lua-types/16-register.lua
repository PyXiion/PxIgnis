---@meta

-- `register { ... }` global function. Reference: /reference/commands-api. Design: docs/commands.md.

---A completion source: a list of strings, a `core:ref` Ref yielding a list, or a function returning one.
---@alias CommandSuggestSource string[]|Ref<string[]>|fun(ctx: CommandSuggestContext): string[]?

---The `ctx` of a suggestion function: no `reply`/`fail`.
---@class CommandSuggestContext
---@field player Player? The player completing, when the sender is a player.
---@field args table Arguments parsed before the suggested one.
---@field typed string Text typed so far for this argument; `""` when nothing is typed.

---@class CommandOptions
---@field [1] string Syntax string: a literal, then `<name:type>`, `[<name:type>]` or `<name:choice=a,b>` parts; types in the reference.
---@field run? fun(ctx: CommandContext) Handler, run as a coroutine. Omitted on a handle with subcommands: generated help.
---@field description? string One line in the parent's generated help.
---@field permission? string|false Permission node; `false` is open to everyone; omitted is inherited.
---@field aliases? string[] Extra root literals of a top-level command.
---@field cooldown? number Seconds per player and handle; inherited.
---@field anySource? boolean Lets sources without a player run the command; inherited.
---@field suggest? table<string, CommandSuggestSource> Completions by argument name.

---@class CommandHandle
local CommandHandle = {}

---Adds a subcommand: same table shape, the syntax is appended to the parent's. Returns its handle. Only while scripts load.
---@param options CommandOptions
---@return CommandHandle
function CommandHandle:sub(options) end

---Registers a command and returns its handle. Only while scripts load. Registration errors: /reference/commands-api#registration-errors.
---@param options CommandOptions
---@return CommandHandle
function register(options) end

---Command context passed to `run` and to suggestion functions.
---@class CommandContext
---@field player Player The player who ran the command; nil only with `anySource = true`.
---@field args table Parsed arguments by name; an omitted optional is nil. Lua types: /reference/commands-api#argument-types.
local CommandContext = {}

---Sends `text` to the command source. Dropped when a player who ran the command has left.
---@param text string
function CommandContext:reply(text) end

---Ends the handler with a red message and command result 0; refunds the cooldown. Not a script error. Not available in suggestion functions.
---@param text string
function CommandContext:fail(text) end
