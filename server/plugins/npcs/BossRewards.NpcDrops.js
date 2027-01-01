"use strict";

const { createHash } = require("node:crypto");
const Overrides = require("../world/RewardOverrides");

const rowKeys = new WeakMap();
function rowKey(row) {
  if (!rowKeys.has(row)) {
    const key = JSON.stringify([row.item_id, row.shared_table, row.name, row.weight, row.out_of, row.quantity]);
    rowKeys.set(row, createHash("sha256").update(key).digest("hex").slice(0, 20));
  }
  return rowKeys.get(row);
}

function poolKey(table, kind, group) {
  return table.table_id && table.boss ? `boss:${table.table_id}:${kind}:${group}` : null;
}

function chance(pool, rate) {
  return pool ? Overrides.scale(pool, "access", "chance", rate) : rate;
}

function weight(pool, row, rate) {
  return pool ? Overrides.scale(pool, rowKey(row), "weight", rate) : rate;
}

function quantity(pool, row) {
  return pool ? Overrides.quantity(pool, rowKey(row), row) : row;
}

/** Preserve the existing group's total while changing the relative item weights. */
function relativeWeights(pool, rows, rates) {
  if (!pool) return rates;
  const adjusted = rows.map((row, index) => weight(pool, row, rates[index]));
  if (adjusted.every((value, index) => value === rates[index])) return rates;
  const from = rates.reduce((sum, value) => sum + value, 0);
  const to = adjusted.reduce((sum, value) => sum + value, 0);
  return to ? adjusted.map(value => value * from / to) : rates;
}

function editorPools(tables) {
  const encountered = new Set();
  const pools = [];
  function add(table, kind, key, rows, rate) {
    const id = poolKey(table, kind, key);
    if (!id || encountered.has(id) || !rows?.length) return;
    encountered.add(id);
    const edits = new Map(rows.map(row => [rowKey(row), {
      id: rowKey(row), label: row.name || row.shared_table || "Empty slot",
      base: row.out_of > 0 ? `${row.weight}/${row.out_of}` : `Weight ${row.weight}`,
      defaults: { weight: 1, ...(Number.isInteger(row.item_id) && Array.isArray(row.quantity)
        ? { min: row.quantity[0], max: row.quantity[1] } : {}) },
    }]));
    if (rate) edits.set("access", { id: "access", label: "Group access chance", base: rate, defaults: { chance: 1 } });
    pools.push({
      id, label: `${table.wiki_page || table.label || table.table_id} · ${String(key).replaceAll("_", " ")}`,
      rows: [...edits.values()],
    });
  }
  for (const group of tables.values()) for (const table of group) {
    if (!table.boss) continue;
    for (const stage of table.reward_chain?.stages ?? []) {
      add(table, "ordered", stage.key, stage.entries, stage.weight < stage.out_of ? `${stage.weight}/${stage.out_of} before progression` : null);
    }
    const groups = new Map();
    for (const row of table.entries ?? []) {
      if (!row.roll_group || (!row.pre_roll && !row.separate_roll)) continue;
      const kind = row.pre_roll ? "pre" : "separate";
      const id = poolKey(table, kind, row.roll_group);
      if (!groups.has(id)) groups.set(id, { kind, key: row.roll_group, rows: [], first: row });
      groups.get(id).rows.push(row);
    }
    for (const { kind, key, rows, first } of groups.values()) {
      add(table, kind, key, rows, kind === "pre" ? `${first.group_access_weight}/${first.group_access_out_of}` : null);
    }
    (table.tertiary_groups ?? []).forEach((group, index) =>
      add(table, "tertiary", String(index + 1), group.entries, "Based on the original exclusive drop rates"));
  }
  return pools;
}

module.exports = { poolKey, chance, weight, quantity, relativeWeights, editorPools };
