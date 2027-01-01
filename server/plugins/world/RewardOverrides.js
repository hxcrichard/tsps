"use strict";

const fs = require("node:fs");
const path = require("node:path");
const { createHash, randomUUID } = require("node:crypto");

const FILENAME = "reward-overrides.local.json";
const LIMIT = 2147483647;
const FIELDS = {
  weight: [0.01, 100], chance: [0.01, 100], amount: [0.01, 100],
  min: [1, LIMIT], max: [1, LIMIT],
};
let snapshot;

function filePath() {
  return path.resolve("data/definitions", FILENAME);
}

function parse(file) {
  const raw = fs.existsSync(file) ? fs.readFileSync(file, "utf8") : "";
  const data = raw ? JSON.parse(raw) : {};
  if (!data || typeof data !== "object" || Array.isArray(data)) throw new Error("Invalid reward settings file.");
  return { file, raw, data };
}

function loaded() {
  const file = filePath();
  if (snapshot?.file !== file) {
    try { snapshot = parse(file); }
    catch (error) {
      console.warn("[reward-settings] Using defaults: " + error.message);
      snapshot = { file, raw: "", data: {} };
    }
  }
  return snapshot;
}

function own(object, key) {
  return object && Object.hasOwn(object, key) ? object[key] : undefined;
}

function valid(field, value) {
  if (!Object.hasOwn(FIELDS, field)) return false;
  const [lo, hi] = FIELDS[field];
  return Number.isFinite(value) && value >= lo && value <= hi &&
    (!(field === "min" || field === "max") || Number.isInteger(value));
}

function value(pool, row, field, fallback) {
  const saved = own(own(own(loaded().data, pool), row), field);
  return valid(field, saved) ? saved : fallback;
}

function scale(pool, row, field, base) {
  return base * value(pool, row, field, 1);
}

function quantityRange(pool, row, [minimum, maximum]) {
  const min = value(pool, row, "min", minimum);
  const max = value(pool, row, "max", maximum);
  return min <= max ? [min, max] : [minimum, maximum];
}

function quantity(pool, row, item) {
  if (!Array.isArray(item.quantity)) return item;
  const [min, max] = quantityRange(pool, row, item.quantity);
  if (min === item.quantity[0] && max === item.quantity[1]) return item;
  return { ...item, quantity: [min, max], quantity_alternatives: undefined, quantity_selection: undefined };
}

function amount(pool, row, base) {
  return Math.min(LIMIT, Math.max(1, Math.floor(scale(pool, row, "amount", base))));
}

function revision(raw) {
  return createHash("sha256").update(raw).digest("hex");
}

function describe(pools) {
  const current = parse(filePath());
  return {
    revision: revision(current.raw),
    pools: pools.map(pool => ({
      ...pool, changed: Boolean(own(current.data, pool.id)),
      rows: pool.rows.map(row => ({
        ...row, values: Object.fromEntries(Object.entries(row.defaults).map(([field, fallback]) => {
          const saved = own(own(own(current.data, pool.id), row.id), field);
          return [field, valid(field, saved) ? saved : fallback];
        })),
      })),
    })),
  };
}

function edit(pools, body) {
  const current = parse(filePath());
  if (body.revision !== revision(current.raw)) return { status: 409, error: "Reward settings changed. Reload and try again." };
  const pool = pools.find(group => group.id === body.pool);
  if (!pool) return { status: 404, error: "Unknown reward pool." };
  if (body.action === "reset") {
    delete current.data[pool.id];
  } else if (body.action === "save") {
    const row = pool.rows.find(item => item.id === body.row);
    const values = body.values;
    if (!row || !values || typeof values !== "object" || Array.isArray(values)) {
      return { status: 400, error: "Choose a reward row and enter its settings." };
    }
    const keys = Object.keys(row.defaults);
    if (Object.keys(values).length !== keys.length || keys.some(key => !Object.hasOwn(values, key) || !valid(key, values[key]))) {
      return { status: 400, error: "Multipliers must be within 0.01–100 and quantities must be positive whole numbers." };
    }
    if (values.min !== undefined && values.max !== undefined && values.min > values.max) {
      return { status: 400, error: "Minimum quantity must be no more than maximum quantity." };
    }
    const changes = Object.fromEntries(keys.filter(key => values[key] !== row.defaults[key]).map(key => [key, values[key]]));
    const overrides = { ...own(current.data, pool.id) };
    if (Object.keys(changes).length) overrides[row.id] = changes;
    else delete overrides[row.id];
    if (Object.keys(overrides).length) current.data[pool.id] = overrides;
    else delete current.data[pool.id];
  } else {
    return { status: 400, error: "Unknown reward edit." };
  }
  const raw = JSON.stringify(current.data, null, 2) + "\n";
  const temporary = `${current.file}.${randomUUID()}.tmp`;
  try {
    fs.writeFileSync(temporary, raw, { flag: "wx" });
    fs.renameSync(temporary, current.file);
  } finally {
    fs.rmSync(temporary, { force: true });
  }
  snapshot = { ...current, raw };
  return { status: 200, body: describe(pools) };
}

module.exports = { describe, edit, value, scale, quantityRange, quantity, amount };
