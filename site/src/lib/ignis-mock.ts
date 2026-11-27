/// <reference types="vite/client" />

import { LuaFactory, type LuaEngine, type LuaThread } from "wasmoon";
import glueWasmUrl from "wasmoon/dist/glue.wasm?url";

export type SandboxLogLevel = "sys" | "ok" | "warn" | "err";

export interface SandboxPlayer {
  name: string;
  uuid: string;
  hp: number;
  data: Record<string, unknown>;
}

export interface SandboxCommandInfo {
  syntax: string;
  name: string;
  permission?: string;
}

export interface SandboxListenerInfo {
  id: number;
  event: string;
}

export interface SandboxState {
  loaded: boolean;
  error: string | null;
  commands: SandboxCommandInfo[];
  listeners: SandboxListenerInfo[];
  player: SandboxPlayer;
  data: Record<string, unknown>;
  /** Async sleeps and detached tasks that have not finished yet. */
  pending: number;
}

export interface IgnisSandboxCallbacks {
  onLog: (msg: string, level: SandboxLogLevel) => void;
  onStateChange: (state: SandboxState) => void;
}

export interface IgnisSandbox {
  reload(luaCode: string): Promise<void>;
  runCommand(input: string): Promise<void>;
  triggerEvent(name: string, payload?: Record<string, unknown>): Promise<void>;
  getState(): SandboxState;
  destroy(): void;
}

const PLAYER_NAME = "Steve";
const PLAYER_UUID = "00000000-0000-0000-0000-000000000001";
const PLAYER_MAX_HP = 20;
/** The demo player starts wounded so heal commands have a visible effect. */
const PLAYER_START_HP = 14;
const TICK_MS = 50;
const LOAD_TIMEOUT_MS = 5_000;
const TASK_TIMEOUT_MS = 10_000;

const SUPPORTED_ARG_TYPES = new Set([
  "int",
  "double",
  "bool",
  "word",
  "string",
  "text",
  "player",
  "uuid",
]);

const PRIORITIES: Record<string, number> = {
  highest: 200,
  high: 100,
  normal: 0,
  low: -100,
  lowest: -200,
};

const CANCELLABLE_EVENTS = new Set([
  "player.login",
  "player.chat",
  "player.use_item",
  "player.attack",
  "player.interact",
  "player.consume",
  "player.pickup",
  "player.drop",
  "player.swap_hands",
  "player.held_slot",
  "player.container_click",
  "block.break",
  "block.place",
  "entity.hurt",
  "entity.death",
  "entity.drops",
]);

interface StorageSnapshot {
  global: Record<string, unknown>;
  player: Record<string, unknown>;
  hp: number;
}

interface StorageSnapshotRaw {
  global?: unknown;
  player?: unknown;
  hp?: unknown;
}

interface SyntaxArg {
  kind: "arg";
  name: string;
  type: string;
  optional: boolean;
  min?: number;
  max?: number;
  options?: string[];
}

interface SyntaxLiteral {
  kind: "literal";
  value: string;
}

type SyntaxToken = SyntaxArg | SyntaxLiteral;

interface CommandDef {
  index: number;
  name: string;
  syntax: string;
  permission?: string;
  tokens: SyntaxToken[];
}

interface Listener {
  id: number;
  event: string;
  priority: number;
  receiveCancelled: boolean;
}

interface EventRecord {
  cancelled: boolean;
  reason?: string;
}

interface PendingSleep {
  timer: ReturnType<typeof setTimeout>;
  reject: (error: Error) => void;
  generation: number;
}

/** A Lua thread's current slot on the wasmoon global stack. */
interface ThreadSlot {
  index: number;
}

class SandboxCancelledError extends Error {
  constructor() {
    super("Sandbox stopped");
    this.name = "SandboxCancelledError";
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : String(error);
}

function cloneData<T>(value: T, seen = new Map<object, unknown>()): T {
  if (Array.isArray(value)) {
    const existing = seen.get(value);
    if (existing !== undefined) return existing as T;
    const copy: unknown[] = [];
    seen.set(value, copy);
    for (const item of value) copy.push(cloneData(item, seen));
    return copy as T;
  }
  if (isRecord(value)) {
    const existing = seen.get(value);
    if (existing !== undefined) return existing as T;
    const copy: Record<string, unknown> = {};
    seen.set(value, copy);
    for (const [key, item] of Object.entries(value)) copy[key] = cloneData(item, seen);
    return copy as T;
  }
  return value;
}

function tokenizeType(rawType: string): Pick<SyntaxArg, "type" | "min" | "max" | "options"> {
  if (rawType.startsWith("choice=")) {
    const options = rawType.slice("choice=".length).split(",").filter(Boolean);
    if (options.length === 0) throw new Error(`choice argument '${rawType}' has no options`);
    return { type: "choice", options };
  }
  const match = /^([a-z_]+)(?:\(([^)]*)\))?$/.exec(rawType);
  if (!match) throw new Error(`unknown argument type '${rawType}'`);
  const type = match[1];
  if (!SUPPORTED_ARG_TYPES.has(type)) throw new Error(`unsupported argument type '${rawType}'`);
  if (match[2] === undefined) return { type };
  const bounds = match[2].split(",").map((part) => Number(part.trim()));
  if (bounds.some((bound) => !Number.isFinite(bound))) {
    throw new Error(`invalid range '${rawType}'`);
  }
  return { type, min: bounds[0], max: bounds[1] };
}

function parseSyntax(syntax: string): { name: string; tokens: SyntaxToken[] } {
  const parts = syntax.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) throw new Error("command syntax is empty");
  const name = parts[0];
  if (/[<>[\]:]/.test(name)) throw new Error(`'${name}' is not a valid command name`);
  const tokens: SyntaxToken[] = [];
  const names = new Set<string>();
  let optionalSeen = false;
  let textSeen = false;
  for (const part of parts.slice(1)) {
    if (textSeen) throw new Error(`'${part}' cannot follow a text argument in '${syntax}'`);
    const required = /^<([A-Za-z_][A-Za-z0-9_]*):(.+)>$/.exec(part);
    const optional = /^\[<([A-Za-z_][A-Za-z0-9_]*):(.+)>\]$/.exec(part);
    if (required === null && optional === null) {
      if (/[<>[\]]/.test(part)) throw new Error(`malformed argument '${part}' in '${syntax}'`);
      tokens.push({ kind: "literal", value: part });
      continue;
    }
    const isOptional = required === null;
    const match = isOptional ? optional : required;
    if (match === null) throw new Error(`malformed argument '${part}' in '${syntax}'`);
    const argName = match[1];
    if (names.has(argName)) throw new Error(`argument '${argName}' appears twice in '${syntax}'`);
    names.add(argName);
    if (!isOptional && optionalSeen) {
      throw new Error(`required argument '${argName}' follows an optional argument in '${syntax}'`);
    }
    if (isOptional) optionalSeen = true;
    const type = tokenizeType(match[2]);
    if (type.type === "text") textSeen = true;
    tokens.push({ kind: "arg", name: argName, optional: isOptional, ...type });
  }
  return { name, tokens };
}

function parseArgumentValue(
  token: SyntaxArg,
  word: string,
): { ok: true; value: unknown } | { ok: false; error: string } {
  switch (token.type) {
    case "text":
    case "word":
    case "string":
      return { ok: true, value: word };
    case "int": {
      if (!/^[+-]?\d+$/.test(word)) return { ok: false, error: `'${word}' is not an integer` };
      const value = Number(word);
      if (!Number.isSafeInteger(value)) return { ok: false, error: `'${word}' is out of range` };
      if (token.min !== undefined && value < token.min) {
        return { ok: false, error: `'${word}' must be at least ${token.min}` };
      }
      if (token.max !== undefined && value > token.max) {
        return { ok: false, error: `'${word}' must be at most ${token.max}` };
      }
      return { ok: true, value };
    }
    case "double": {
      if (!/^[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?$/.test(word)) {
        return { ok: false, error: `'${word}' is not a number` };
      }
      const value = Number(word);
      if (!Number.isFinite(value)) return { ok: false, error: `'${word}' is out of range` };
      if (token.min !== undefined && value < token.min) {
        return { ok: false, error: `'${word}' must be at least ${token.min}` };
      }
      if (token.max !== undefined && value > token.max) {
        return { ok: false, error: `'${word}' must be at most ${token.max}` };
      }
      return { ok: true, value };
    }
    case "bool":
      if (word === "true") return { ok: true, value: true };
      if (word === "false") return { ok: true, value: false };
      return { ok: false, error: `'${word}' is not true or false` };
    case "player":
      if (!/^[A-Za-z0-9_]{1,16}$/.test(word)) return { ok: false, error: `'${word}' is not a player name` };
      return { ok: true, value: { __ignis_player: word } };
    case "uuid":
      if (!/^[0-9a-fA-F-]{32,36}$/.test(word)) return { ok: false, error: `'${word}' is not a UUID` };
      return { ok: true, value: word };
    case "choice":
      if (token.options !== undefined && !token.options.includes(word)) {
        return { ok: false, error: `'${word}' must be one of ${token.options.join(", ")}` };
      }
      return { ok: true, value: word };
    default:
      return { ok: false, error: `unsupported argument type '${token.type}'` };
  }
}

function parseArguments(
  def: CommandDef,
  rest: string,
): { ok: true; args: Record<string, unknown> } | { ok: false; error: string } {
  const words = rest.trim().length > 0 ? rest.trim().split(/\s+/) : [];
  const args: Record<string, unknown> = {};
  let cursor = 0;
  for (const token of def.tokens) {
    if (token.kind === "literal") {
      if (cursor >= words.length) return { ok: false, error: `missing '${token.value}'` };
      if (words[cursor] !== token.value) return { ok: false, error: `expected '${token.value}'` };
      cursor++;
      continue;
    }
    if (token.type === "text") {
      if (cursor >= words.length) {
        if (token.optional) continue;
        return { ok: false, error: `missing <${token.name}>` };
      }
      args[token.name] = words.slice(cursor).join(" ");
      cursor = words.length;
      continue;
    }
    if (cursor >= words.length) {
      if (token.optional) continue;
      return { ok: false, error: `missing <${token.name}>` };
    }
    const parsed = parseArgumentValue(token, words[cursor]);
    if ("error" in parsed) return { ok: false, error: parsed.error };
    args[token.name] = parsed.value;
    cursor++;
  }
  if (cursor < words.length) {
    return { ok: false, error: `unexpected '${words.slice(cursor).join(" ")}'` };
  }
  return { ok: true, args };
}

export function createIgnisSandbox(callbacks: IgnisSandboxCallbacks): IgnisSandbox {
  let factory: LuaFactory | null = null;
  let engine: LuaEngine | null = null;
  let generation = 0;
  let destroyEpoch = 0;
  let loaded = false;
  let lastError: string | null = null;
  let lifecycle: Promise<void> = Promise.resolve();
  let commands: CommandDef[] = [];
  let listeners: Listener[] = [];
  const events = new Map<number, EventRecord>();
  const activeRuns = new Set<Promise<unknown>>();
  const pendingSleeps = new Set<PendingSleep>();
  const storage: StorageSnapshot = { global: {}, player: {}, hp: PLAYER_START_HP };
  let engineSlots: ThreadSlot[] = [];
  let nextListenerId = 1;
  let nextEventId = 1;

  function log(message: string, level: SandboxLogLevel): void {
    try {
      callbacks.onLog(message, level);
    } catch {
      // A broken log sink must not break the Lua sandbox.
    }
  }

  function state(): SandboxState {
    return {
      loaded,
      error: lastError,
      commands: commands.map((command) => ({
        syntax: command.syntax,
        name: command.name,
        ...(command.permission === undefined ? {} : { permission: command.permission }),
      })),
      listeners: listeners.map((listener) => ({ id: listener.id, event: listener.event })),
      player: {
        name: PLAYER_NAME,
        uuid: PLAYER_UUID,
        hp: storage.hp,
        data: cloneData(storage.player),
      },
      data: cloneData(storage.global),
      pending: pendingSleeps.size + activeRuns.size,
    };
  }

  function emitState(): void {
    try {
      callbacks.onStateChange(state());
    } catch {
      // A broken state sink must not break the Lua sandbox.
    }
  }

  function reportError(error: unknown): void {
    log(errorMessage(error), "err");
  }

  function closeEngine(target: LuaEngine): void {
    try {
      target.global.close();
    } catch {
      // Already closed.
    }
  }

  function captureStorage(): void {
    if (engine === null) return;
    try {
      const snapshot = engine.global.get("__ignis_snapshot");
      if (typeof snapshot !== "function") return;
      const raw = (snapshot as () => unknown)();
      if (!isRecord(raw)) return;
      const value = raw as StorageSnapshotRaw;
      storage.global = isRecord(value.global) ? cloneData(value.global) : {};
      storage.player = isRecord(value.player) ? cloneData(value.player) : {};
      if (typeof value.hp === "number" && Number.isFinite(value.hp)) {
        storage.hp = Math.max(0, Math.min(PLAYER_MAX_HP, value.hp));
      }
    } catch (error) {
      reportError(error);
    }
  }

  function cancelSleeps(): void {
    for (const sleep of [...pendingSleeps]) {
      clearTimeout(sleep.timer);
      pendingSleeps.delete(sleep);
      sleep.reject(new SandboxCancelledError());
    }
  }

  async function drainRuns(): Promise<void> {
    while (activeRuns.size > 0) {
      await Promise.allSettled([...activeRuns]);
    }
  }

  /**
   * `newThread()` pushes the coroutine onto the global stack. Slots are tracked
   * because concurrent runs finish out of order: removing a lower slot shifts
   * every slot above it down by one.
   */
  function openThread(current: LuaEngine, slots: ThreadSlot[]): { thread: LuaThread; slot: ThreadSlot } {
    const thread = current.global.newThread();
    const slot: ThreadSlot = { index: current.global.getTop() };
    slots.push(slot);
    return { thread, slot };
  }

  function releaseThread(current: LuaEngine, slots: ThreadSlot[], slot: ThreadSlot): void {
    const position = slots.indexOf(slot);
    if (position !== -1) slots.splice(position, 1);
    try {
      current.global.remove(slot.index);
    } catch {
      // The engine was closed while the run was unwinding.
      return;
    }
    for (const other of slots) {
      if (other.index > slot.index) other.index -= 1;
    }
  }

  async function runRaw(code: string, args: unknown[], timeout: number): Promise<void> {
    const current = engine;
    if (current === null) throw new Error("The sandbox is not running");
    const slots = engineSlots;
    const { thread, slot } = openThread(current, slots);
    const run = (async () => {
      try {
        thread.loadString(code, "=ignis");
        for (const arg of args) thread.pushValue(arg);
        await thread.run(args.length, { timeout });
      } finally {
        releaseThread(current, slots, slot);
      }
    })();
    activeRuns.add(run);
    try {
      await run;
    } finally {
      activeRuns.delete(run);
    }
  }

  function startDetachedTask(id: number): void {
    const current = engine;
    if (current === null) return;
    const taskGeneration = generation;
    const slots = engineSlots;
    const { thread, slot } = openThread(current, slots);
    const job = (async () => {
      try {
        thread.loadString("return __ignis_exec_task(...)", "=ignis task");
        thread.pushValue(id);
        await thread.run(1, { timeout: TASK_TIMEOUT_MS });
      } catch (error) {
        if (taskGeneration === generation) reportError(error);
      } finally {
        releaseThread(current, slots, slot);
        if (taskGeneration === generation) {
          captureStorage();
          emitState();
        }
      }
    })();
    activeRuns.add(job);
    void job.then(() => {
      activeRuns.delete(job);
    });
  }

  function sleepTicks(rawTicks: unknown): Promise<void> {
    const ticks = Math.max(0, Math.floor(Number(rawTicks) || 0));
    const sleepGeneration = generation;
    return new Promise<void>((resolve, reject) => {
      const sleep: PendingSleep = {
        timer: setTimeout(() => {
          pendingSleeps.delete(sleep);
          resolve();
          if (sleepGeneration === generation) emitState();
        }, ticks * TICK_MS),
        reject,
        generation: sleepGeneration,
      };
      pendingSleeps.add(sleep);
      emitState();
    });
  }

  function listenerOptions(raw: unknown): { priority: number; receiveCancelled: boolean } {
    if (!isRecord(raw)) return { priority: 0, receiveCancelled: false };
    let priority = 0;
    if (typeof raw.priority === "number" && Number.isFinite(raw.priority)) {
      priority = raw.priority;
    } else if (typeof raw.priority === "string") {
      priority = PRIORITIES[raw.priority] ?? 0;
    }
    return { priority, receiveCancelled: raw.receiveCancelled === true };
  }

  function addListener(rawName: unknown, rawOptions: unknown): number {
    const event = String(rawName);
    const options = listenerOptions(rawOptions);
    const id = nextListenerId++;
    listeners.push({ id, event, ...options });
    return id;
  }

  function removeListener(rawId: unknown): void {
    const id = Number(rawId);
    listeners = listeners.filter((listener) => listener.id !== id);
  }

  function listenersFor(rawName: unknown): number[] {
    const event = String(rawName);
    return listeners
      .filter((listener) => listener.event === event)
      .sort((a, b) => b.priority - a.priority || a.id - b.id)
      .map((listener) => listener.id);
  }

  function cancelEvent(rawId: unknown, rawReason: unknown): void {
    const record = events.get(Number(rawId));
    if (record === undefined) return;
    record.cancelled = true;
    if (rawReason !== undefined && rawReason !== null) record.reason = String(rawReason);
  }

  function isEventCancelled(rawId: unknown): boolean {
    return events.get(Number(rawId))?.cancelled === true;
  }

  function registerCommand(rawSyntax: unknown, rawPermission: unknown): number {
    const syntax = String(rawSyntax);
    const parsed = parseSyntax(syntax);
    const permission =
      typeof rawPermission === "string" && rawPermission.length > 0 ? rawPermission : undefined;
    const index = commands.length + 1;
    commands.push({ index, name: parsed.name, syntax, tokens: parsed.tokens, permission });
    return index;
  }

  function buildApi(): Record<string, (...args: unknown[]) => unknown> {
    return {
      log: (message) => log(String(message), "sys"),
      message: (message) => log(String(message), "ok"),
      broadcast: (message) => log(String(message), "ok"),
      script_error: (message) => log(String(message), "err"),
      register: (syntax, permission) => registerCommand(syntax, permission),
      add_listener: (name, options) => addListener(name, options),
      remove_listener: (id) => removeListener(id),
      listeners_for: (name) => listenersFor(name),
      event_cancel: (id, reason) => cancelEvent(id, reason),
      event_is_cancelled: (id) => isEventCancelled(id),
      sleep: (ticks) => sleepTicks(ticks),
      start_task: (id) => {
        startDetachedTask(Number(id));
      },
    };
  }

  async function installEngine(target: LuaEngine): Promise<void> {
    target.global.set("__ignisApi", buildApi());
    target.global.set("__ignis_initial_storage", {
      global: storage.global,
      playerData: storage.player,
      hp: storage.hp,
      playerName: PLAYER_NAME,
      playerUuid: PLAYER_UUID,
    });
    await runRaw(PRELUDE, [], LOAD_TIMEOUT_MS);
  }

  async function load(luaCode: string): Promise<void> {
    const loadGeneration = ++generation;
    loaded = false;
    lastError = null;
    commands = [];
    listeners = [];
    events.clear();
    nextListenerId = 1;
    nextEventId = 1;

    try {
      if (engine !== null) captureStorage();
      cancelSleeps();
      await drainRuns();
      if (loadGeneration !== generation) return;

      const previous = engine;
      engine = null;
      if (previous !== null) closeEngine(previous);

      if (factory === null) factory = new LuaFactory(glueWasmUrl);
      // Without proxy userdata, JS objects and arrays cross into Lua as real tables,
      // so ctx.args, event payloads, and mc.data behave like the server API.
      const created = await factory.createEngine({ enableProxy: false });
      if (loadGeneration !== generation) {
        closeEngine(created);
        return;
      }
      engine = created;
      engineSlots = [];
      await installEngine(created);
      if (loadGeneration !== generation) return;
      if (luaCode.trim().length > 0) {
        await runRaw(luaCode, [], LOAD_TIMEOUT_MS);
      }
      if (loadGeneration !== generation) return;
      loaded = true;
    } catch (error) {
      if (loadGeneration === generation) {
        lastError = errorMessage(error);
        log(lastError, "err");
      }
    } finally {
      if (loadGeneration === generation) {
        captureStorage();
        emitState();
      }
    }
  }

  function enqueue(task: () => Promise<void>): Promise<void> {
    const next = lifecycle.then(task, task);
    lifecycle = next.then(
      () => undefined,
      () => undefined,
    );
    return next;
  }

  async function runCommand(input: string): Promise<void> {
    if (engine === null || !loaded) {
      log("No script is loaded. Run a lesson first.", "warn");
      return;
    }
    const commandGeneration = generation;
    const line = input.trim().replace(/^\//, "");
    if (line.length === 0) {
      log("Type a command, for example /heal 6.", "warn");
      return;
    }
    const space = line.indexOf(" ");
    const name = space === -1 ? line : line.slice(0, space);
    const rest = space === -1 ? "" : line.slice(space + 1);
    const candidates = commands.filter((command) => command.name === name);
    if (candidates.length === 0) {
      log(`Unknown command: /${name}`, "warn");
      return;
    }
    let failure = "Invalid arguments";
    let matched: { def: CommandDef; args: Record<string, unknown> } | null = null;
    for (const def of candidates) {
      const parsed = parseArguments(def, rest);
      if ("args" in parsed) {
        matched = { def, args: parsed.args };
        break;
      }
      failure = parsed.error;
    }
    if (matched === null) {
      log(`${failure} — usage: /${candidates[0].syntax}`, "warn");
      return;
    }
    try {
      await runRaw("return __ignis_run(...)", [matched.def.index, matched.args], TASK_TIMEOUT_MS);
    } catch (error) {
      if (commandGeneration === generation) reportError(error);
    } finally {
      if (commandGeneration === generation) {
        captureStorage();
        emitState();
      }
    }
  }

  async function triggerEvent(
    name: string,
    payload: Record<string, unknown> = {},
  ): Promise<void> {
    if (engine === null || !loaded) {
      log("No script is loaded. Run a lesson first.", "warn");
      return;
    }
    const eventGeneration = generation;
    const eventName = String(name);
    const subscribed = listeners
      .filter((listener) => listener.event === eventName)
      .sort((a, b) => b.priority - a.priority || a.id - b.id);
    const eventId = nextEventId++;
    const cancellable = CANCELLABLE_EVENTS.has(eventName);
    events.set(eventId, { cancelled: false });
    const ids = subscribed.map((listener) => listener.id);
    const receiveCancelled = subscribed.map((listener) => listener.receiveCancelled);
    try {
      await runRaw(
        "return __ignis_trigger(...)",
        [eventId, eventName, cancellable, ids, receiveCancelled, payload],
        TASK_TIMEOUT_MS,
      );
      const record = events.get(eventId);
      if (record?.cancelled === true) {
        const reason = record.reason === undefined ? "" : ` (${record.reason})`;
        log(`Event ${eventName} cancelled${reason}`, "sys");
      }
    } catch (error) {
      if (eventGeneration === generation) reportError(error);
    } finally {
      events.delete(eventId);
      if (eventGeneration === generation) {
        captureStorage();
        emitState();
      }
    }
  }

  function destroy(): void {
    destroyEpoch += 1;
    const destroyGeneration = ++generation;
    loaded = false;
    lastError = null;
    commands = [];
    listeners = [];
    events.clear();
    nextListenerId = 1;
    nextEventId = 1;
    storage.global = {};
    storage.player = {};
    storage.hp = PLAYER_START_HP;
    cancelSleeps();
    emitState();
    const previous = engine;
    engine = null;
    engineSlots = [];
    if (previous !== null) {
      const runs = [...activeRuns];
      const finish = (): void => {
        closeEngine(previous);
        if (destroyGeneration === generation) emitState();
      };
      if (runs.length === 0) finish();
      else void Promise.allSettled(runs).then(finish);
    }
  }

  return {
    reload: (luaCode) => {
      const epoch = destroyEpoch;
      return enqueue(() => (epoch === destroyEpoch ? load(luaCode) : Promise.resolve()));
    },
    runCommand,
    triggerEvent,
    getState: state,
    destroy,
  };
}

const PRELUDE = `
local api = __ignisApi
__ignisApi = nil

local initial = __ignis_initial_storage or {}
__ignis_initial_storage = nil

local function format(value)
  if type(value) == "string" then return value end
  return tostring(value)
end

function print(...)
  local parts = {}
  for index = 1, select("#", ...) do
    parts[index] = format(select(index, ...))
  end
  api.log(table.concat(parts, " "))
end

local player = {
  name = initial.playerName or "Steve",
  uuid = initial.playerUuid or "00000000-0000-0000-0000-000000000001",
  hp = tonumber(initial.hp) or 14,
  data = type(initial.playerData) == "table" and initial.playerData or {},
}

function player:sendMessage(message)
  api.message(tostring(message))
end

function player:heal(amount)
  local health = tonumber(amount) or 0
  self.hp = math.max(0, math.min(20, self.hp + health))
end

function player:hasPermission(_permission)
  return true
end

local mc = {}
mc.data = type(initial.global) == "table" and initial.global or {}

local commandFunctions = {}

function register(spec)
  if type(spec) ~= "table" then
    error("register expects a table", 2)
  end
  local syntax = spec[1]
  if type(syntax) ~= "string" then
    error("register expects the syntax string as the first element", 2)
  end
  local run = spec.run
  if run ~= nil and type(run) ~= "function" then
    error("register.run must be a function", 2)
  end
  local index = api.register(syntax, spec.permission)
  commandFunctions[index] = run
end

local function resolveArguments(args)
  if type(args) ~= "table" then return {} end
  for key, value in pairs(args) do
    if type(value) == "table" and value.__ignis_player then
      args[key] = player
    end
  end
  return args
end

function __ignis_run(index, args)
  local run = commandFunctions[index]
  if type(run) ~= "function" then
    error("command has no handler", 2)
  end
  local ctx = {
    args = resolveArguments(args),
    player = player,
  }
  function ctx:reply(message)
    player:sendMessage(message)
  end
  return run(ctx)
end

local EVENT_ID = {}
local eventMethods = {}
eventMethods.__index = eventMethods

function eventMethods:cancel(reason)
  if not self.cancellable then
    error("event " .. tostring(self.name) .. " is not cancellable", 2)
  end
  api.event_cancel(rawget(self, EVENT_ID), reason and tostring(reason) or nil)
  self.cancelled = true
end

function eventMethods:isCancelled()
  local cancelled = api.event_is_cancelled(rawget(self, EVENT_ID))
  self.cancelled = cancelled
  return cancelled
end

local function makeEvent(eventId, name, cancellable, fields)
  local event = {}
  if type(fields) == "table" then
    for key, value in pairs(fields) do event[key] = value end
  end
  if event.player == nil then event.player = player end
  event.name = name
  event.cancellable = cancellable == true
  event.cancelled = false
  event[EVENT_ID] = eventId
  return setmetatable(event, eventMethods)
end

local listenerFunctions = {}

function mc.on(name, handler, options)
  if type(name) ~= "string" then
    error("mc.on expects an event name", 2)
  end
  if type(handler) ~= "function" then
    error("mc.on expects a function", 2)
  end
  local id = api.add_listener(name, options)
  listenerFunctions[id] = handler
  return id
end

function mc.off(id)
  if type(id) ~= "number" then return end
  listenerFunctions[id] = nil
  api.remove_listener(id)
end

function mc.emit(name, ...)
  if type(name) ~= "string" then
    error("mc.emit expects an event name", 2)
  end
  local allowed = true
  for _, id in ipairs(api.listeners_for(name)) do
    local handler = listenerFunctions[id]
    if handler then
      if handler(...) == false then
        allowed = false
      end
    end
  end
  return allowed
end

function mc.broadcast(message)
  api.broadcast(tostring(message))
end

_G.mc = mc

function __ignis_trigger(eventId, name, cancellable, ids, receiveCancelled, fields)
  local event = makeEvent(eventId, name, cancellable, fields)
  for index, id in ipairs(ids) do
    local handler = listenerFunctions[id]
    if handler then
      local cancelled = api.event_is_cancelled(eventId)
      event.cancelled = cancelled
      if not cancelled or receiveCancelled[index] then
        local ok, err = pcall(handler, event)
        if not ok then
          if cancellable then
            api.event_cancel(eventId, tostring(err))
            event.cancelled = true
          end
          api.script_error(tostring(err))
        end
      end
    end
  end
  return api.event_is_cancelled(eventId)
end

local ref = {}
local activeEffect = nil
local runEffect
local notify

local function track(dep)
  local effect = activeEffect
  if effect and not effect.dead and not effect.deps[dep] then
    effect.deps[dep] = true
    dep.subs[effect] = true
  end
end

local function clearDependencies(effect)
  for dep in pairs(effect.deps) do
    dep.subs[effect] = nil
  end
  effect.deps = {}
end

local queue = {}
local queued = {}
local flushing = false

local function schedule(effect)
  if effect.dead or effect.running or queued[effect] then return end
  queued[effect] = true
  queue[#queue + 1] = effect
end

local function flush()
  if flushing then return end
  flushing = true
  local index = 1
  while index <= #queue do
    local effect = queue[index]
    index = index + 1
    queued[effect] = nil
    runEffect(effect)
  end
  for i = 1, #queue do queue[i] = nil end
  flushing = false
end

notify = function(dep, oldValue, skipWatchers)
  for effect in pairs(dep.subs) do
    if effect.computed then effect.dirty = true end
    schedule(effect)
  end
  if not skipWatchers then
    local watchers = {}
    for index, watcher in ipairs(dep.watchers) do watchers[index] = watcher end
    for _, watcher in ipairs(watchers) do
      local ok, err = pcall(watcher.fn, dep.value, oldValue)
      if not ok then
        api.script_error("ref watcher: " .. tostring(err))
      end
    end
  end
  flush()
end

runEffect = function(effect)
  if effect.dead or effect.running then return end
  clearDependencies(effect)
  effect.running = true
  local previous = activeEffect
  activeEffect = effect
  local ok, value = pcall(effect.fn)
  activeEffect = previous
  effect.running = false
  if not ok then
    api.script_error((effect.computed and "ref computed: " or "ref effect: ") .. tostring(value))
    return
  end
  if effect.computed then
    effect.dirty = false
    local old = effect.value
    if not effect.hasValue or not rawequal(old, value) then
      local firstValue = not effect.hasValue
      effect.value = value
      effect.hasValue = true
      notify(effect, old, firstValue)
    end
  end
end

local refMethods = {}

function refMethods:get()
  track(self)
  return self.value
end

function refMethods:peek()
  return self.value
end

function refMethods:set(value)
  if rawequal(value, self.value) then return end
  local old = self.value
  self.value = value
  notify(self, old)
end

function refMethods:update(fn)
  self:set(fn(self.value))
end

function refMethods:inc(amount)
  self:set((tonumber(self.value) or 0) + (tonumber(amount) or 1))
end

function refMethods:dec(amount)
  self:inc(-(tonumber(amount) or 1))
end

function refMethods:mul(amount)
  self:set((tonumber(self.value) or 0) * (tonumber(amount) or 1))
end

function refMethods:div(amount)
  self:set((tonumber(self.value) or 0) / (tonumber(amount) or 1))
end

function refMethods:append(value)
  self:set(tostring(self.value) .. tostring(value))
end

function refMethods:toggle()
  self:set(not self.value)
end

local function addWatcher(target, fn)
  if type(fn) ~= "function" then
    error("watch expects a function", 2)
  end
  local watcher = { fn = fn }
  target.watchers[#target.watchers + 1] = watcher
  return function()
    for index, item in ipairs(target.watchers) do
      if item == watcher then
        table.remove(target.watchers, index)
        break
      end
    end
  end
end

refMethods.watch = addWatcher

local computedMethods = {}

function computedMethods:get()
  track(self)
  if not self.hasValue or self.dirty then
    runEffect(self)
  end
  return self.value
end

function computedMethods:peek()
  if not self.hasValue or self.dirty then
    runEffect(self)
  end
  return self.value
end

function computedMethods:set()
  error("computed refs are read-only", 2)
end

computedMethods.update = computedMethods.set
computedMethods.watch = addWatcher

function computedMethods:dispose()
  self.dead = true
  clearDependencies(self)
end

local refMetatable = { __index = refMethods }
local computedMetatable = { __index = computedMethods }

function ref.new(value)
  return setmetatable({
    value = value,
    subs = {},
    watchers = {},
  }, refMetatable)
end

function ref.computed(fn)
  if type(fn) ~= "function" then
    error("ref.computed expects a function", 2)
  end
  return setmetatable({
    computed = true,
    fn = fn,
    deps = {},
    subs = {},
    watchers = {},
    value = nil,
    hasValue = false,
    dirty = true,
    running = false,
    dead = false,
  }, computedMetatable)
end

function ref.effect(fn)
  if type(fn) ~= "function" then
    error("ref.effect expects a function", 2)
  end
  local effect = {
    fn = fn,
    deps = {},
    running = false,
    dead = false,
  }
  runEffect(effect)
  return function()
    if effect.dead then return end
    effect.dead = true
    clearDependencies(effect)
  end
end

function ref.isRef(value)
  if type(value) ~= "table" then return false end
  local metatable = getmetatable(value)
  return metatable == refMetatable or metatable == computedMetatable
end

local async = {}
local taskFunctions = {}
local taskCounter = 0

function async.sleep(ticks)
  local count = tonumber(ticks)
  if count == nil then
    error("async.sleep expects a number of ticks", 2)
  end
  coroutine.yield(api.sleep(math.max(0, count)))
end

function __ignis_exec_task(id)
  local task = taskFunctions[id]
  if task == nil then return end
  taskFunctions[id] = nil
  return task.fn(table.unpack(task.args, 1, task.args.n))
end

function async.task(fn, ...)
  if type(fn) ~= "function" then
    error("async.task expects a function", 2)
  end
  taskCounter = taskCounter + 1
  taskFunctions[taskCounter] = { fn = fn, args = table.pack(...) }
  api.start_task(taskCounter)
end

local modules = {
  ["core:ref"] = ref,
  ["async"] = async,
}

function require(name)
  local module = modules[name]
  if module ~= nil then return module end
  error("module '" .. tostring(name) .. "' is not available in the browser sandbox", 2)
end

function __ignis_snapshot()
  return {
    global = mc.data,
    player = player.data,
    hp = player.hp,
  }
end
`;
