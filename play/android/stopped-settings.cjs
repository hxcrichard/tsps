"use strict";

const http = require("node:http");
const path = require("node:path");

const load = file => require(path.resolve(file));
load("dist/Server.js").Server.installProductionPathResolver();

const { WorldConfigStore } = load("dist/game/definition/WorldConfigStore");
const { WorldConfigCatalog } = load("dist/plugins/WorldConfigCatalog");
const { CachePipeline } = load("dist/game/cache/CachePipeline");
const { CacheDefinitions } = load("dist/game/cache/CacheDefinitions");
const { createRequestHandler, HttpError } = load("plugins/tools/worldadmin/Http.WorldAdmin");
const { npcDropRoutes } = load("plugins/tools/worldadmin/NpcDrops.WorldAdmin");
const { rewardRoutes } = load("plugins/tools/worldadmin/Rewards.WorldAdmin");

const definitions = path.resolve("data/definitions");
const plugins = path.resolve("plugins");
const token = process.env.WORLD_ADMIN_TOKEN;
if (!token || token.length < 24) throw new Error("Missing settings access token.");

const core = {
    CacheDefinitions,
    ItemIdentifiers: load("dist/util/ItemIdentifiers").ItemIdentifiers,
    NpcIdentifiers: load("dist/util/NpcIdentifiers").NpcIdentifiers,
    ItemDefinition: { forId: id => ({ getName: () => CacheDefinitions.getItem(id)?.name }) },
};
const listeners = new Map();
const api = {
    core,
    onCustomEvent(name, listener) {
        if (!listeners.has(name)) listeners.set(name, []);
        listeners.get(name).push(listener);
    },
    emitCustomEvent(name, event) {
        for (const listener of listeners.get(name) ?? []) listener(event);
    },
};

function registerEditors() {
    load("plugins/npcs/NpcDrops.plugin").registerEditors(api);
    load("plugins/npcs/Pets.plugin").registerEditor(api);
    for (const file of [
        "treasuretrails/RewardCaskets.plugin",
        "treasuretrails/beginner/Rewards.BeginnerTreasureTrails",
        "minigames/cox/Rewards.ChambersOfXeric",
        "minigames/tob/Rewards.TheatreOfBlood",
        "minigames/toa/Loot.TombsOfAmascut",
    ]) {
        const { editorCatalog } = load("plugins/" + file);
        api.onCustomEvent("rewards:editor-catalog", event => editorCatalog(event, core));
    }
}

function config() {
    const layers = WorldConfigStore.read(definitions);
    return { layers, catalog: WorldConfigCatalog.build(plugins, layers) };
}

function change({ localHash, changes }, save) {
    const { layers, catalog } = config();
    if (layers.localError || layers.localHash !== localHash) {
        throw new HttpError(409, "The settings changed or could not be read. Reload the panel.");
    }
    const plan = WorldConfigStore.plan(layers, changes, catalog);
    if (!save || plan.errors.length) {
        return { status: save ? 400 : 200, body: plan };
    }
    try {
        WorldConfigStore.write(definitions, plan.nextLocal, localHash);
    } catch (error) {
        throw new HttpError(/changed since loaded|fix it by hand/.test(error.message) ? 409 : 500, error.message);
    }
    return { status: 200, body: { applied: "written", restartNeeded: true, plan } };
}

async function start() {
    let cacheReady = false;
    if (process.env.TSPS_SETTINGS_CACHE === "1") {
        // Use the existing cache only. Browser-host mode prevents automatic downloads.
        process.env.BROWSER_HOST = "1";
        try {
            await CachePipeline.initialize();
            registerEditors();
            cacheReady = true;
        } catch (error) {
            console.error("Settings cache:", error.message);
        }
    }

    const port = 49602;
    const server = http.createServer(createRequestHandler({ token, port: () => port, loopback: true }, {
        settingsOnly: true,
        catalog() {
            const { catalog, layers } = config();
            const { localHash, localExists, localError } = layers;
            return { status: 200, body: {
                catalog, layers: { localHash, localExists, localError }, cacheReady,
                offlinePluginEditing: true, settingsOnly: true, mode: "manual",
                serverStatus: "stopped", onlinePlayers: 0,
            } };
        },
        preview: body => change(body, false),
        apply: body => change(body, true),
        async dispatch(request, response, url) {
            if (url.pathname === "/api/settings-ready" && request.method === "GET") {
                response.writeHead(204).end();
                return true;
            }
            if (url.pathname === "/api/npc-drops" || url.pathname === "/api/rewards") {
                if (!cacheReady) throw new HttpError(409, "Import the game cache to edit NPC drops and rewards.");
                return await npcDropRoutes(request, response, url, api) || await rewardRoutes(request, response, url, api);
            }
            return false;
        },
    }, WorldConfigStore.worldSettingKeys()));
    server.listen(port, "127.0.0.1");
}

start().catch(error => {
    console.error(error);
    process.exitCode = 1;
});
