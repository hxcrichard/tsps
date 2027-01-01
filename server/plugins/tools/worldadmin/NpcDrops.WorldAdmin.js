const { HttpError, readJson, send } = require("./Http.WorldAdmin");
const { originAllowed } = require("./Access.WorldAdmin");

async function npcDropRoutes(request, response, url, api) {
  if (url.pathname !== "/api/npc-drops") return false;
  let event;
  if (request.method === "GET") {
    const npc = url.searchParams.get("npc");
    if (npc !== null) {
      if (!/^\d{1,9}$/.test(npc)) throw new HttpError(400, "Invalid NPC id.");
      event = { action: "read", npcId: Number(npc) };
    } else {
      const items = url.searchParams.has("item");
      const query = url.searchParams.get(items ? "item" : "q") || "";
      event = { action: items ? "items" : "search", query: query.slice(0, 100) };
    }
  } else if (request.method === "POST") {
    if (!originAllowed(request)) throw new HttpError(403, "Cross-origin request refused");
    if (api.core.Server?.isShuttingDown?.()) throw new HttpError(409, "The world is stopping.");
    const body = await readJson(request);
    if (!Number.isSafeInteger(body.npcId) || body.npcId < 0 || typeof body.revision !== "string") {
      throw new HttpError(400, "Choose an NPC and reload its current drops.");
    }
    event = { action: "save", npcId: body.npcId, revision: body.revision, edit: body.edit };
  } else {
    throw new HttpError(405, "Method not allowed");
  }
  api.emitCustomEvent("npc-drops:editor", event);
  if (!event.result) throw new HttpError(409, "Enable the NPC Drops plugin to use the editor.");
  send(response, event.result.status, event.result.body);
  return true;
}
module.exports = { npcDropRoutes };
