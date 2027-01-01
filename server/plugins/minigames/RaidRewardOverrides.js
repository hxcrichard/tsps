"use strict";

const Overrides = require("../world/RewardOverrides");

function pool(id, label, rows, itemName, description) {
  return {
    id, label, ...(description ? { description } : {}),
    rows: rows.map(row => ({
      id: String(row.id), label: itemName(row.id), base: row.base,
      defaults: { weight: 1, ...(row.amount ? { amount: 1 } : {}) },
    })),
  };
}

function weight(id, itemId, base) {
  return Overrides.scale(id, String(itemId), "weight", base);
}

function amount(id, itemId, base) {
  return Overrides.amount(id, String(itemId), base);
}

module.exports = { pool, weight, amount };
