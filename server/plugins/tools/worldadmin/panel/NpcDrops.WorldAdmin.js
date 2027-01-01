"use strict";

const at = id => document.getElementById(id);
let npc;
let editing;
let chosenItem;
let saving = false;
let loadingNpc = 0;

function element(tag, value, className) {
  const node = document.createElement(tag);
  if (value) node.textContent = value;
  if (className) node.className = className;
  return node;
}

function button(value, run) {
  const control = element("button", value);
  control.type = "button";
  control.onclick = run;
  return control;
}

async function request(query, payload) {
  const response = await fetch("/api/npc-drops" + query, payload ? {
    method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(payload),
  } : {});
  const result = await response.json();
  if (!response.ok) throw new Error(result.error || "The request failed.");
  return result;
}

async function search(input, output, key, select) {
  output.replaceChildren();
  const query = input.value.trim();
  if (!query) return;
  try {
    const result = await request("?" + key + "=" + encodeURIComponent(query));
    if (query !== input.value.trim()) return;
    if (!result.matches.length) output.append(element("small", "No matches."));
    for (const match of result.matches) output.append(button(match.name + " · " + match.id, () => select(match)));
  } catch (error) { output.append(element("small", error.message)); }
}

async function openNpc(match) {
  const load = ++loadingNpc;
  at("matches").replaceChildren();
  at("status").textContent = "Loading " + match.name + "…";
  try {
    const result = await request("?npc=" + match.id);
    if (load !== loadingNpc) return;
    npc = result;
    at("status").textContent = "";
    render();
  } catch (error) {
    if (load === loadingNpc) at("status").textContent = error.message;
  }
}

function render() {
  const details = at("details");
  const reset = button("Reset NPC to defaults", () => {
    if (confirm("Reset every custom drop for " + npc.name + "?")) void change({ action: "reset" });
  });
  reset.disabled = !npc.custom;
  details.replaceChildren(element("h2", npc.name + " · " + npc.npcId), reset);
  for (const table of npc.tables) {
    const section = element("section");
    section.append(element("h3", table.label), button("Add drop", () => edit(table)));
    if (table.special) section.append(element("p", "Reward chains and grouped rewards are managed separately."));
    for (const row of table.rows) {
      const card = element("div", "", "row");
      const text = element("div", row.name);
      const amount = row.amount[0] === row.amount[1] ? row.amount[0] : row.amount.join("–");
      const chance = row.always ? "Guaranteed" : row.weight + " / " + row.outOf;
      text.append(element("small", row.category + " · quantity " + amount + " · " + chance));
      card.append(text);
      if (row.editable) {
        const actions = element("div", "", "toolbar");
        actions.append(button("Edit", () => edit(table, row)), button("Remove", () => {
          if (confirm("Remove " + row.name + " from this table?")) {
            void change({ action: "remove", table: table.id, field: row.field, index: row.index });
          }
        }));
        card.append(actions);
      } else {
        card.append(element("small", "Shared or grouped"));
      }
      section.append(card);
    }
    details.append(section);
  }
}

function updateChance() {
  const { row, table } = editing;
  const kind = at("kind").value;
  const main = row ? row.main : kind === "main";
  const guaranteed = row ? row.always : kind === "guaranteed";
  at("chance").hidden = guaranteed;
  at("weight").disabled = guaranteed;
  at("pool").disabled = main || guaranteed;
  at("pool-label").hidden = main;
  if (main) at("pool").value = table.mainPool || 1;
  at("hint").textContent = main ? "Main-table weight is relative to the other entries in this pool." : "";
}

function edit(table, row) {
  editing = { table, row };
  chosenItem = null;
  at("edit-title").textContent = row ? "Edit " + row.name : "Add drop";
  at("new-item").hidden = Boolean(row);
  at("item-query").value = "";
  at("item-matches").replaceChildren();
  at("item-picked").textContent = "Choose an item";
  at("edit-error").textContent = "";
  at("kind").value = "main";
  at("min").value = row?.amount[0] ?? 1;
  at("max").value = row?.amount[1] ?? 1;
  at("weight").value = row?.weight ?? 1;
  at("pool").value = row?.outOf ?? 100;
  updateChance();
  at("edit-dialog").showModal();
}

async function change(edit, fromDialog = false) {
  if (saving) return;
  saving = true;
  at("edit-save").disabled = true;
  const current = npc;
  try {
    const result = await request("", { npcId: current.npcId, revision: current.revision, edit });
    if (fromDialog) at("edit-dialog").close();
    if (npc === current) {
      npc = result;
      render();
      at("status").textContent = "Saved to this world.";
    }
  } catch (error) {
    at(fromDialog ? "edit-error" : "status").textContent = error.message;
  } finally {
    at("edit-save").disabled = false;
    saving = false;
  }
}

at("search").onsubmit = event => {
  event.preventDefault();
  void search(at("query"), at("matches"), "q", openNpc);
};
at("item-search").onclick = () => search(at("item-query"), at("item-matches"), "item", match => {
  chosenItem = match.id;
  at("item-picked").textContent = match.name + " · " + match.id;
  at("item-matches").replaceChildren();
});
at("item-query").onkeydown = event => {
  if (event.key === "Enter") { event.preventDefault(); at("item-search").click(); }
};
at("kind").onchange = updateChance;
at("edit-cancel").onclick = () => at("edit-dialog").close();
at("edit-form").onsubmit = event => {
  event.preventDefault();
  const { row, table } = editing;
  if (!row && chosenItem === null) {
    at("edit-error").textContent = "Choose an item first.";
    return;
  }
  void change({
    action: row ? "edit" : "add", table: table.id, field: row?.field, index: row?.index,
    itemId: chosenItem, kind: at("kind").value,
    values: Object.fromEntries(["min", "max", "weight", "pool"].map(key => [key === "pool" ? "outOf" : key, at(key).valueAsNumber])),
  }, true);
};
