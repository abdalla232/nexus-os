"use strict";

const {io} = require("socket.io-client");

const pools = process.argv.slice(2);
const account = /^[1-9A-HJ-NP-Za-km-z]{32,44}$/;
if (pools.length < 1 || pools.length > 2 || new Set(pools).size !== pools.length ||
    !pools.every(pool => account.test(pool))) process.exit(2);

const socket = io("https://sol.shrine.trade", {
    transports: ["websocket"],
    reconnectionDelay: 3000,
    reconnectionDelayMax: 15000,
    timeout: 10000
});
const confirmed = new Set();
let generation = 0;
const observer = process.env.NEXUS_SHRINE_OBSERVER === "1";

function send(message) {
    if (!process.stdout.write(JSON.stringify(message) + "\n")) {
        socket.disconnect();
        process.exit(3);
    }
}

socket.on("connect", () => {
    const current = ++generation;
    confirmed.clear();
    send({kind: "CONNECT"});
    function subscribe(pool, attempt) {
        if (generation !== current || !socket.connected || confirmed.has(pool)) return;
        socket.timeout(10000).emit("subscribe_trades", {pool}, (error, ack) => {
            if (generation !== current || !socket.connected) return;
            const ok = !error && ack?.ok === true && ack.pool === pool && !ack.error;
            if (ok) confirmed.add(pool);
            send({kind: "SUB_ACK", pool, ok});
            if (!ok && observer && error && attempt < 3) {
                setTimeout(() => subscribe(pool, attempt + 1), 3000 * (attempt + 1)).unref();
            }
        });
    }
    for (const pool of pools) subscribe(pool, 0);
});
socket.on("disconnect", () => {
    generation++;
    confirmed.clear();
    send({kind: "DISCONNECT"});
});
socket.on("connect_error", error => {
    const message = String(error?.message || "").toLowerCase();
    const reason = message.includes("timeout") ? "CONNECT_TIMEOUT" : message.includes("websocket") ? "WEBSOCKET_ERROR" : "CONNECT_ERROR";
    send(observer ? {kind: "CONNECT_ERROR", reason} : {kind: "CONNECT_ERROR"});
});
socket.on("trade", trade => {
    if (!trade || typeof trade !== "object" || !confirmed.has(trade.pool)) return;
    const {pool, mint, wallet, signature, protocol, timestamp, is_buy, token_amount, quote_amount} = trade;
    if (![mint, wallet].every(v => typeof v === "string" && account.test(v)) ||
        typeof signature !== "string" || signature.length < 64 || signature.length > 88 ||
        protocol !== "PUMPSWAP" || !Number.isSafeInteger(timestamp) || typeof is_buy !== "boolean" ||
        ![token_amount, quote_amount].every(v => Number.isFinite(v) && v > 0)) return;
    send({kind: "TRADE", pool, mint, wallet, signature, protocol, timestamp,
          is_buy, token_amount, quote_amount});
});

const stop = () => { socket.disconnect(); process.exit(0); };
process.on("SIGTERM", stop);
process.on("SIGINT", stop);
process.stdin.resume();
process.stdin.on("end", stop);
setTimeout(stop, 16 * 60 * 1000).unref();
