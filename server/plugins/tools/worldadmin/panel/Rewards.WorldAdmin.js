"use strict";

const at = id => document.getElementById(id);
const labels = { weight: "Weight multiplier", chance: "Chance multiplier", amount: "Quantity multiplier", min: "Minimum quantity", max: "Maximum quantity" };
let category;
let view;
let selected;
let editRow;
let saving = false;
let version = 0;

function node(tag, text) {
  const element = document.createElement(tag);
  if (text) element.textContent = text;
  return element;
}

function button(text, action) {
  const element = node("button", text);
  element.type = "button";
  element.onclick = action;
  return element;
}

async function request(kind, body) {
  const response = await fetch("/api/rewards?category=" + encodeURIComponent(kind), body ? {
    method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  } : {});
  const result = await response.json();
  if (!response.ok) throw new Error(result.error || "Request failed.");
  return result;
}

async function load(kind) {
  const current = ++version;
  category = kind;
  selected = null;
  at("rows").replaceChildren();
  at("pool-controls").hidden = true;
  at("filter").value = "";
  for (const tab of at("categories").children) tab.setAttribute("aria-pressed", String(tab.dataset.category === kind));
  at("status").textContent = "Loading reward pools…";
  try {
    const result = await request(kind);
    if (current !== version) return;
    view = result;
    if (!view.pools.length) {
      at("status").textContent = "No reward pools are available in this world.";
      return;
    }
    selected = view.pools[0].id;
    at("status").textContent = "";
    renderPools();
  } catch (error) {
    if (current === version) at("status").textContent = error.message;
  }
}

function renderPools() {
  at("pool-controls").hidden = false;
  const options = at("pools");
  options.replaceChildren(...view.pools.map(pool => {
    const option = node("option", pool.label + (pool.changed ? " · edited" : ""));
    option.value = pool.id;
    return option;
  }));
  options.value = selected;
  renderRows();
}

function renderRows() {
  const pool = view.pools.find(item => item.id === selected);
  const target = at("rows");
  target.replaceChildren();
  if (!pool) return;
  if (pool.description) target.append(node("p", pool.description));
  const reset = button("Reset this pool", () => {
    if (confirm("Reset " + pool.label + " to its defaults?")) void save({ action: "reset" });
  });
  reset.disabled = !pool.changed;
  target.append(reset);
  const query = at("filter").value.trim().toLowerCase();
  const results = pool.rows.filter(row => row.label.toLowerCase().includes(query));
  if (!results.length) target.append(node("p", "No matching rewards."));
  for (const row of results.slice(0, 100)) {
    const section = node("section");
    section.append(node("h3", row.label));
    const values = Object.entries(row.values).map(([key, value]) => labels[key] + " " + value +
      (value !== row.defaults[key] ? " (default " + row.defaults[key] + ")" : ""));
    section.append(node("p", [row.base, ...values].filter(Boolean).join(" · ")));
    section.append(button("Edit", () => openEditor(row)));
    target.append(section);
  }
  if (results.length > 100) target.append(node("p", "Showing the first 100. Filter items to see other rewards."));
}

function openEditor(row) {
  editRow = row;
  at("title").textContent = row.label;
  at("error").textContent = "";
  at("fields").replaceChildren(...Object.entries(row.values).map(([field, value]) => {
    const label = node("label", labels[field] + " (default " + row.defaults[field] + ")");
    const input = node("input");
    input.name = field;
    input.type = "number";
    const quantity = field === "min" || field === "max";
    input.min = quantity ? 1 : 0.01;
    input.max = quantity ? 2147483647 : 100;
    input.step = quantity ? 1 : "any";
    input.value = value;
    input.required = true;
    label.append(input);
    return label;
  }));
  at("edit").showModal();
}

async function save(change) {
  if (saving) return;
  saving = true;
  const current = version;
  try {
    const result = await request(category, { pool: selected, revision: view.revision, ...change });
    if (current !== version) return;
    view = result;
    if (at("edit").open) at("edit").close();
    at("status").textContent = "Saved to this world.";
    renderPools();
  } catch (error) {
    if (current === version) at(at("edit").open ? "error" : "status").textContent = error.message;
  } finally {
    saving = false;
  }
}
for (const tab of at("categories").children) tab.onclick = () => load(tab.dataset.category);
at("pools").onchange = () => { selected = at("pools").value; at("filter").value = ""; renderRows(); };
at("filter").oninput = renderRows;
at("cancel").onclick = () => at("edit").close();
at("edit-form").onsubmit = event => {
  event.preventDefault();
  const values = Object.fromEntries([...at("fields").querySelectorAll("input")].map(input => [input.name, input.valueAsNumber]));
  void save({ action: "save", row: editRow.id, values });
};
void load("boss");
