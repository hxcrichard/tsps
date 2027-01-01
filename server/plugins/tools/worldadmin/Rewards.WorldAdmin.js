"use strict";

const { HttpError, readJson, send } = require("./Http.WorldAdmin");
const { originAllowed } = require("./Access.WorldAdmin");
const Overrides = require("../../world/RewardOverrides");

const CATEGORIES = new Set(["boss", "pet", "casket", "raid"]);

async function rewardRoutes(request, response, url, api) {
  if (url.pathname !== "/api/rewards") return false;
  const category = url.searchParams.get("category");
  if (!CATEGORIES.has(category)) throw new HttpError(400, "Choose a reward category.");
  if (!["GET", "POST"].includes(request.method)) throw new HttpError(405, "Method not allowed");
  let body;
  if (request.method === "POST") {
    if (!originAllowed(request)) throw new HttpError(403, "Cross-origin request refused");
    if (api.core.Server?.isShuttingDown?.()) throw new HttpError(409, "The world is stopping.");
    body = await readJson(request);
  }
  const event = { category, pools: [] };
  api.emitCustomEvent("rewards:editor-catalog", event);
  if (!body) {
    send(response, 200, Overrides.describe(event.pools));
    return true;
  }
  const saved = Overrides.edit(event.pools, body);
  send(response, saved.status, saved.body ?? { error: saved.error });
  return true;
}
module.exports = { rewardRoutes };
