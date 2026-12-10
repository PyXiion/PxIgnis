# Writing docs

Read this before you write or edit any doc. Write for a script author who wants to finish a task, not for someone reading a spec.

## Page shape

- Open with one or two plain sentences that say what the page is for.
- Show a short runnable example before any explanation.
- Explain only what the example does not show.
- End with the reference entries.

## Examples

- Show one idea per example, using a realistic case: hp, balance, sidebar.
- Make each example run as written, show its result in a trailing comment, and keep setup short.
- Check runnable Lua snippets with `lua5.2 -e 'assert(loadfile("snippet.lua"))'`. For API snippets, also run
  `lua-language-server --check <workspace>` with `runtime.version` set to `Lua 5.2` and `workspace.library`
  pointing to the repository's `lua-types/` directory in `.luarc.json`.

```lua
local ref = require "core:ref"

local hp = ref.new(20)
hp:dec(5)
print("HP is " .. hp:get())  -- prints "HP is 15"
```

## Prose

- Use plain sentences in active voice, addressed to "you".
- Keep paragraphs to three sentences or fewer.
- Do not stack qualifiers. Bad: "This can, in some cases, possibly fail." Good: "This fails."
- Do not use parenthetical asides or semicolon chains. Split the sentence.
- Cut "Note that", "It is important", "simply", "basically" and "just".

## Lists and tables

- Use a bullet list only for parallel facts of one line each, such as rules or edge cases.
- Never use a list in place of an explanation.
- Use a table only for lookup, with short cells and no prose.
- Check that the separator row has as many cells as the header.

## Reference

- Make the heading the signature: `### r:watch(fn)`.
- Write one sentence that says what it does and what it returns.
- Add an example only when the use is not obvious.
- Do not repeat the arguments in the sentence.

## Content

- Cut vanilla facts, obvious consequences, marketing and filler.
- Do not repeat a section that exists elsewhere. Link to it.
- Link the first use of a concept to the page that owns it.
- Describe the current state only. The wording rules are in `AGENTS.md` under "Writing docs (mandatory)".

## Terms

- Use one name per concept: `ref`, `watcher`, `effect`, `computed`. Never alias them.
- Bad: "a listener on hp". Good: "a watcher on hp".
- Write code identifiers in backticks: `ref.new`, `hp:watch`.
- Follow the API's own verbs: `watch` returns `disconnect`, while effects and computed refs use `dispose`. Do not unify them, and name example variables to match.

## Self-check

Answer yes to all five before you hand in a doc.

1. Does the page open with one or two sentences on what it is for?
2. Does the first example run as written and show its result in a trailing comment?
3. Do all paragraphs have three sentences or fewer, in active voice?
4. Is every list a set of one-line parallel facts, and every table a lookup?
5. Does every Lua snippet load, and does every concept use its one name?
