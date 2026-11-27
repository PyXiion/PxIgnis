---
title: Async API
description: Non-blocking delays, HTTP requests, tasks, promises, and parallel workers.
---

Lua scripts run on the Minecraft server thread. `async` lets coroutines yield for ticks, HTTP requests, or other tasks without freezing the server, and `async.parallel` offloads heavy CPU work to worker threads.

```lua
local async = require "async"

local res = async.fetch("https://api.example.com/status")
if res.ok then
    print(res.text)
end
```

## Choosing a primitive

| Goal | Use |
|---|---|
| Pause for server ticks | `async.sleep(ticks)` |
| Send an HTTP request | `async.fetch(urlOrOpts)` |
| Start a background coroutine | `async.task(fn, ...)` |
| Run a coroutine and wait for its result | `async.run(fn, ...)` |
| Wait for multiple tasks or promises | `async.all(...)` |
| Settle a result manually | `async.promise()` |
| Run CPU-heavy code off the main thread | `async.parallel(fn)` |

## Tasks

### `async.task(fn, ...)`

Starts `fn(...)` in a new coroutine on the next server tick and returns a `Task`.

```lua
local task = async.task(function(x)
    async.sleep(20)
    return x * 2
end, 21)

print(task:wait()) -- prints 42
```

| Member | Description |
|---|---|
| `task:wait()` | Yields until settled and returns the result values; re-throws errors |
| `task:wait(true)` | Protected wait: returns `true, ...` on success or `false, err` on failure |
| `task.done` | `true` once resolved or rejected |
| `task.state` | `"pending"`, `"resolved"`, or `"rejected"` |
| `task.type` | `"task"` for tasks, `"promise"` for promises |

### `async.run(fn, ...)`

Runs `fn(...)` as a task and waits for its return values. Must be called inside a coroutine.

### `async.all(...)`

Waits for all given tasks or promises. Accepts varargs or a single array table.

- With varargs or without options, `async.all` throws the first error after all inputs settle and returns an array of each task's first return value.
- With `{ settled = true }` (array form only), `async.all` never throws and returns `{ { ok = true, value = ... } | { ok = false, error = ... } }`.

```lua
local results = async.all({ task1, task2 }, { settled = true })
for i, r in ipairs(results) do
    if r.ok then
        print(i, r.value)
    else
        print(i, "failed: " .. r.error)
    end
end
```

## Promises

### `async.promise()`

Creates an awaitable handle settled manually from callbacks or events. The first settlement wins.

```lua
local p = async.promise()
mc.schedule(20, function() p:resolve("done") end)
print(p:wait()) -- prints "done"
```

| Method | Description |
|---|---|
| `p:resolve(...)` | Resolves the promise; returns `true` if it was pending |
| `p:error(message)` | Rejects the promise; returns `true` if it was pending |
| `p:wait(protected?)` | Same as `task:wait(protected?)` |

## Delays and HTTP

### `async.sleep(ticks)`

Suspends the current coroutine for `ticks` server ticks (20 ticks = 1 second). Do not call `coroutine.resume()` manually on suspended async coroutines.

### `async.fetch(url)` / `async.fetch(opts)`

Sends an HTTP request off the server thread and resumes the coroutine with the response.

```lua
local res = async.fetch {
    url = "https://api.example.com/data",
    method = "POST",
    headers = { Authorization = "Bearer token" },
    json = { key = "value" },
    timeout = 10,
}
```

| Option | Type | Default | Description |
|---|---|---|---|
| `url` | `string` | required | Request URL with scheme and host |
| `method` | `string` | `"GET"` | HTTP method |
| `headers` | `table` | `{}` | Request headers |
| `body` | `string?` | `nil` | Raw body (mutually exclusive with `json`) |
| `json` | `table?` | `nil` | JSON body; sets `Content-Type` if absent |
| `timeout` | `number` | `10` | Timeout in seconds (> 0) |

| Response field | Type | Description |
|---|---|---|
| `ok` | `boolean` | `true` for 2xx status codes |
| `status` | `number?` | HTTP status code, if received |
| `text` | `string?` | Response body |
| `headers` | `table?` | Response headers |
| `json` | `table?` | Lazily parsed JSON (same rules as [Storage](/reference/storage)) |
| `error` | `string?` | Transport or request error |

## Parallel workers

### `async.parallel(fn)`

Wraps `fn` so calling it executes `fn` on a worker thread pool (`min(4, cores - 1)` threads, max 256 queued calls) and yields the calling coroutine until the result returns.

```lua
local sum = async.parallel(function(n)
    local s = 0
    for i = 1, n do s = s + i end
    return s
end)

print(sum(100000000))
```

Workers run in isolated Lua states with only the standard library (`string`, `table`, `math`, `bit32`, `coroutine`, `require`, `vec`) plus `async.map`, `async.counter`, and `async.channel`. `mc`, `register`, events, storage, and custom globals are unavailable.

### Passing data across threads

Arguments, captured locals, and return values are copied between states; nothing mutable is shared implicitly.

| Value | Behaviour |
|---|---|
| `nil`, `boolean`, `number`, `string`, `vec` | Copied |
| Plain table (no metatable) | Deep-copied (preserves internal cycles/sharing) |
| Frozen table (`table.freeze`) | Shared by reference |
| Lua function | Copied with upvalues (cannot be returned) |
| Standard-library function or table | Mapped to the worker's own copy |
| `async.map`, `async.counter`, `async.channel` | Shared thread-safe reference |
| Other userdata, metatable tables, Java functions, coroutines | Raises an error naming the offending path |

### `table.freeze(t)` and `table.isfrozen(t)`

Freezes `t` and all reachable tables recursively and returns `t`. Writing to a frozen table raises an error. Only `nil`, booleans, numbers, strings, and plain tables may be inside `t`.

```lua
local grid = table.freeze(build_grid())
local count = async.parallel(function() return #grid end)
```

### Shared thread-safe objects

| Constructor | Methods |
|---|---|
| `async.map()` | `get(k)`, `set(k, v)`, `remove(k)`, `update(k, fn)`, `size()`, `keys()` |
| `async.counter(initial?)` | `get()`, `set(n)`, `add(n?)`, `compareAndSet(expected, new)` |
| `async.channel(capacity?)` | `send(v)`, `receive()`, `close()` |

- Map keys must be strings, numbers, or booleans. Map values and channel items must be primitives, frozen tables, or shared objects.
- `map:update(k, fn)` retries `fn(old)` atomically if another thread races; keep `fn` pure.
- `async.channel(capacity?)` defaults to capacity `16` (minimum `1`). On the server thread `send`/`receive` yield; on worker threads they block. `receive()` returns `nil` once closed and drained.

## Reloads, locks, and yield rules

- **Reloads**: `/ignis reload` cancels pending tasks, sleeping coroutines, pending `fetch` callbacks, and queued/running parallel calls.
- **Critical sections**: Code between yield points runs atomically on the server thread. Serialize yielding critical sections with a promise chain and `async.task(fn):wait(true)` so errors still release the lock.
- **C-call boundary**: `pcall` around a yielding call fails with `attempt to yield across a C-call boundary`; use `async.task(fn):wait(true)` instead. Yielding inside `table.sort` or `string.gsub` callbacks is also disallowed.
- **Context**: `sleep`, `fetch`, `wait`, `run`, `all`, `parallel` calls, and channel `send`/`receive` must run inside a command, event handler, task, or scheduled callback.
