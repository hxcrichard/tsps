const fs = require("node:fs");
const { createHash, randomUUID } = require("node:crypto");

const FIELDS = ["entries", "tertiary"];
const MAX_AMOUNT = 2147483647;
const bases = new Map();
let names = new Map();
let current;
let live;

function apply(npcId) {
  const edits = current.npcs?.[npcId];
  live.set(npcId, bases.get(npcId).map(table => {
    const patch = edits?.[table.table_id];
    if (!patch || !FIELDS.every(field => Array.isArray(patch[field]) &&
        patch[field].every(row => row && typeof row === "object" && !Array.isArray(row)))) return table;
    return { ...table, entries: structuredClone(patch.entries), tertiary: structuredClone(patch.tertiary) };
  }));
}

function load(custom, tables, npcs) {
  bases.clear();
  current = custom;
  live = tables;
  names = new Map([...tables.keys()].map(id => [id, npcs[id]?.name ?? String(id)]));
  for (const [id, rows] of tables) bases.set(id, rows);
  for (const id of bases.keys()) if (current.npcs?.[id]) apply(id);
}

function failure(message, status = 400) {
  return { status, body: { error: message } };
}

function success(body) {
  return { status: 200, body };
}

function findRows(map, query) {
  query = query.trim().toLowerCase();
  if (!query) return [];
  const result = [];
  const id = /^\d+$/.test(query) ? Number(query) : null;
  if (id !== null) {
    if (map.has(id)) result.push({ id, name: map.get(id) });
    return result;
  }
  for (const [id, name] of map) {
    if (name && name.toLowerCase().includes(query)) result.push({ id, name });
    if (result.length === 50) break;
  }
  return result;
}

function itemRow(row) {
  return Number.isInteger(row.item_id) && !row.roll_group && !row.shared_table && !row.nothing;
}

function view(npcId, revision) {
  return {
    npcId, name: names.get(npcId), revision,
    custom: Object.keys(current.npcs?.[npcId] ?? {}).length > 0,
    tables: live.get(npcId).map(table => ({
      id: table.table_id, label: table.label || table.table_name || table.table_id,
      mainPool: table.main_max_roll,
      special: Boolean(table.reward_chain || table.tertiary_groups?.length),
      rows: FIELDS.flatMap(field => (table[field] ?? []).map((row, index) => ({
        field, index, itemId: row.item_id ?? null, name: row.name || row.shared_table || "Empty slot",
        category: row.section || (field === "tertiary" ? "Independent" : "Main"),
        amount: Array.isArray(row.quantity) ? row.quantity : [1, 1],
        weight: row.weight ?? 1, outOf: row.out_of ?? 1, always: row.always === true,
        main: field === "entries" && !row.always && !row.pre_roll && !row.separate_roll,
        editable: itemRow(row),
      }))),
    })),
  };
}

function bytes(file) {
  return fs.existsSync(file) ? fs.readFileSync(file, "utf8") : "";
}

function hash(text) {
  return createHash("sha256").update(text).digest("hex");
}

function update(row, values, field, table) {
  const { min, max, weight, outOf } = values ?? {};
  if (!Number.isInteger(min) || !Number.isInteger(max) || min < 1 || min > max || max > MAX_AMOUNT) {
    return "Quantity must be a whole number or range from 1 to 2,147,483,647.";
  }
  if (!row.always) {
    const denominator = field === "entries" && !row.pre_roll && !row.separate_roll
      ? Number(table.main_max_roll) || 1 : outOf;
    if (!Number.isInteger(denominator) || denominator < 1 || denominator > MAX_AMOUNT ||
        !Number.isFinite(weight) || weight <= 0 || weight > denominator ||
        (field === "tertiary" && denominator <= 1)) return "Enter a valid chance, with weight no larger than the pool.";
    row.weight = weight;
    row.out_of = denominator;
    row.rarity = weight / denominator;
  }
  if (!Array.isArray(row.quantity) || row.quantity[0] !== min || row.quantity[1] !== max) {
    row.quantity = [min, max];
    delete row.quantity_alternatives;
    delete row.quantity_selection;
    delete row.quantity_raw;
  }
  return null;
}

function save(file, npcId, revision, edit, cache) {
  const disk = bytes(file);
  if (revision !== hash(disk)) return failure("The drop settings changed. Reload this NPC and try again.", 409);
  const next = disk ? JSON.parse(disk) : {};
  next.npcs ??= {};
  if (edit?.action === "reset") {
    delete next.npcs[npcId];
  } else {
    const table = live.get(npcId).find(candidate => candidate.table_id === edit?.table);
    if (!table) return failure("Choose a drop table for this NPC.");
    const rows = Object.fromEntries(FIELDS.map(field => [field, structuredClone(table[field] ?? [])]));
    let field = edit.field;
    let row;
    if (edit.action === "add") {
      if (!["main", "independent", "guaranteed"].includes(edit.kind)) return failure("Choose a drop type.");
      const id = edit.itemId;
      if (!Number.isInteger(id) || !cache.hasItem(id)) return failure("Choose an item from the game cache.");
      field = edit.kind === "independent" ? "tertiary" : "entries";
      row = { item_id: id, name: cache.getItem(id).name, ...(edit.kind === "guaranteed" ? { always: true } : {}) };
      if (rows[field].length >= 500) return failure("This table already has 500 rows.");
      rows[field].push(row);
    } else {
      if (!FIELDS.includes(field) || !Number.isInteger(edit.index)) return failure("Choose a drop row.");
      row = rows[field][edit.index];
      if (!row || !itemRow(row)) return failure("This row is part of a shared table or special reward group.");
      if (edit.action === "remove") rows[field].splice(edit.index, 1);
      else if (edit.action !== "edit") return failure("Unknown drop edit.");
    }
    if (edit.action !== "remove") {
      const invalid = update(row, edit.values, field, table);
      if (invalid) return failure(invalid);
    }
    next.npcs[npcId] ??= {};
    next.npcs[npcId][table.table_id] = rows;
  }

  const data = JSON.stringify(next);
  const temporary = `${file}.${randomUUID()}.tmp`;
  try {
    fs.writeFileSync(temporary, data, { flag: "wx" });
    fs.renameSync(temporary, file);
  } finally {
    fs.rmSync(temporary, { force: true });
  }
  current = next;
  apply(npcId);
  return success(view(npcId, hash(data)));
}

function handle(event, file, cache) {
  if (event.action === "search") return success({ matches: findRows(names, event.query) });
  if (event.action === "items") return success({ matches: findRows(cache.getObjNames(), event.query) });
  if (!bases.has(event.npcId)) return failure("This NPC has no editable drop table.", 404);
  if (event.action === "read") return success(view(event.npcId, hash(bytes(file))));
  if (event.action === "save") return save(file, event.npcId, event.revision, event.edit, cache);
  return failure("Unknown drop editor action.");
}

module.exports = { load, handle };
