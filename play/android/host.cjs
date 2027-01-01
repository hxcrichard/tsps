"use strict";

const path = require("node:path");
const net = require("node:net");
const http = require("node:http");
const { pathToFileURL } = require("node:url");
const readline = require("node:readline");

process.env.TSPS_SUPERVISED = "1";
process.env.AGENT_MCP = "0";
process.env.TSPS_WEB_BASE_PATH = "/play";
process.env.CACHE_DIR = path.resolve("caches");

const { Server } = require(path.resolve("dist/Server.js"));
const { World } = require(path.resolve("dist/game/World.js"));
const { getWorldDefinition } = require(path.resolve("dist/game/definition/WorldDefinition.js"));
const commands = readline.createInterface({ input: process.stdin });
let started = false;
let stopRequested = false;
commands.on("line", command => {
    if (command !== "stop") return;
    stopRequested = true;
    if (started) Server.shutdown("Stopped from TSPS Local");
});

function exposeOnLoopback(host, port) {
    const listener = net.createServer(client => {
        const upstream = net.connect({ host, port });
        client.on("error", () => upstream.destroy());
        upstream.on("error", () => client.destroy());
        client.on("close", () => upstream.destroy());
        upstream.on("close", () => client.destroy());
        client.pipe(upstream).pipe(client);
    });
    return new Promise((resolve, reject) => {
        listener.once("error", reject);
        listener.listen(port, "127.0.0.1", resolve);
    });
}

void (async () => {
    const webPort = Number(process.env.PORT || 3000);
    const gamePort = Number(process.env.WEBSOCKET_PORT || 43594);
    if (process.env.HOST !== "127.0.0.1") await exposeOnLoopback(process.env.HOST, webPort);
    if (process.env.WEBSOCKET_BIND_HOST !== "127.0.0.1") {
        await exposeOnLoopback(process.env.WEBSOCKET_BIND_HOST, gamePort);
    }
    await Server.main(["1"]);
    started = true;
    if (stopRequested) Server.shutdown("Stopped from TSPS Local");
    process.env.TSPS_JOIN_WORLD = getWorldDefinition().name;
    await import(pathToFileURL(path.join(process.env.TSPS_CLIENT_ROOT, "scripts/serve-build.mjs")).href);
    http.createServer((request, response) => {
        if (request.method !== "GET" || request.url !== "/status" ||
            request.headers.authorization !== `Bearer ${process.env.WORLD_ADMIN_TOKEN}`) {
            response.writeHead(404).end();
            return;
        }
        const players = [];
        World.forEachNetworkPlayer(player => {
            if (!player.isPlayerBot()) players.push(player.getDisplayName());
        });
        response.writeHead(200, { "Content-Type": "application/json", "Cache-Control": "no-store" });
        response.end(JSON.stringify({ name: getWorldDefinition().name, players }));
    }).listen(49601, "127.0.0.1");
})().catch(error => {
    console.error(error);
    process.exit(1);
});
