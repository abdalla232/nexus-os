"""Fixed public read paths used by the Termux market worker."""
import base64
import datetime
import http.client
import json
import ssl
import time
from decimal import Decimal

from nexus_gmgn import ALPHABET, valid_mint

PUMPSWAP = "pAMMBay6oceH9fJKBRHGP5D4bD4sWpmSwMn52FMfXEA"
WSOL = "So11111111111111111111111111111111111111112"
POOL_DISCRIMINATOR = bytes.fromhex("f19a6d0411b16dbc")
RPC_HOST = "api.mainnet-beta.solana.com"
TOKEN_PROGRAMS = {
    "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA",
    "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb",
}


def request_json(host, path, payload=None):
    body = json.dumps(payload).encode() if payload is not None else None
    conn = http.client.HTTPSConnection(host, timeout=5, context=ssl.create_default_context())
    try:
        conn.request("POST" if body else "GET", path, body, {
            "Content-Type": "application/json", "User-Agent": "NexusOS-MarketResearch/1",
        })
        response = conn.getresponse()
        if response.status != 200:
            raise ValueError("PROVIDER_HTTP")
        deadline = time.monotonic()+5
        raw = bytearray()
        while time.monotonic() < deadline:
            chunk = response.read1(16384)
            if not chunk:
                return json.loads(raw)
            raw.extend(chunk)
            if len(raw) > 524288:
                raise ValueError("PROVIDER_SIZE")
        raise ValueError("PROVIDER_TIMEOUT")
    finally:
        conn.close()


def rpc(method, params):
    account_methods = {"getAccountInfo", "getMultipleAccounts"}
    if method not in account_methods | {"getSignaturesForAddress", "getTransaction"}:
        raise ValueError("RPC_NOT_ALLOWED")
    response = request_json(RPC_HOST, "/", dict(jsonrpc="2.0", id=1, method=method, params=params))
    if response.get("id") != 1 or response.get("error") or "result" not in response:
        raise ValueError("RPC_SCHEMA")
    result = response["result"]
    if method in account_methods and type(result.get("context", {}).get("slot")) is not int:
        raise ValueError("RPC_SLOT")
    return result


def base58(raw):
    number = int.from_bytes(raw, "big")
    result = ""
    while number:
        number, remainder = divmod(number, 58)
        result = ALPHABET[remainder] + result
    return "1"*(len(raw)-len(raw.lstrip(b"\0"))) + result


class PoolMintError(ValueError):
    """Stable public POOL_MINT code with a specific, safe diagnostic."""
    def __init__(self, reason):
        super().__init__("POOL_MINT")
        self.reason = reason


def inspect_pool(mint, pool, read=rpc):
    """Verify exact PumpSwap account and both mint/vault identities, not a symbol."""
    if not valid_mint(mint) or not valid_mint(pool) or mint == WSOL:
        raise ValueError("POOL_IDENTITY")
    result = read("getAccountInfo", [pool, dict(encoding="base64", commitment="confirmed")])
    account = result["value"]
    if not account or account.get("owner") != PUMPSWAP or account["data"][1] != "base64":
        raise ValueError("POOL_OWNER")
    raw = base64.b64decode(account["data"][0], validate=True)
    if len(raw) < 203 or raw[:8] != POOL_DISCRIMINATOR:
        raise ValueError("POOL_LAYOUT")
    left, right = base58(raw[43:75]), base58(raw[75:107])
    if left == right:
        raise PoolMintError("IDENTICAL_POOL_MINTS")
    if mint not in (left,right):
        raise PoolMintError("SELECTED_MINT_NOT_IN_POOL")
    left_vault,right_vault=base58(raw[139:171]),base58(raw[171:203])
    if left_vault==right_vault:
        raise ValueError("POOL_VAULTS")
    forward=left==mint
    return dict(mint=mint,pool=pool,base_vault=left_vault if forward else right_vault,
                quote_vault=right_vault if forward else left_vault,quote_mint=right if forward else left,
                token_first=forward,verified_slot=result["context"]["slot"])


def verify_pool(mint, pool, read=rpc):
    result=inspect_pool(mint,pool,read)
    if not result["token_first"]:
        raise PoolMintError("REVERSED_POOL_UNSUPPORTED")
    if result["quote_mint"] != WSOL:
        raise PoolMintError("NON_SOL_QUOTE_UNSUPPORTED")
    return dict(mint=mint,pool=pool,base_vault=result["base_vault"],
                sol_vault=result["quote_vault"],verified_slot=result["verified_slot"])


def quote_reserves(pool, read=rpc):
    """Read both vault balances in native units; no inference from price symbols."""
    result=read("getMultipleAccounts",[[pool["base_vault"],pool["quote_vault"]],
        dict(encoding="jsonParsed",commitment="confirmed",minContextSlot=pool["verified_slot"])])
    slot=result["context"]["slot"]
    rows=result["value"]
    if len(rows)!=2 or slot<pool["verified_slot"]:
        raise ValueError("VAULT_SCHEMA")
    balances=[]
    for row,expected in zip(rows,(pool["mint"],pool["quote_mint"])):
        if not row or row.get("owner") not in TOKEN_PROGRAMS:
            raise ValueError("VAULT_PROGRAM")
        parsed=row["data"]["parsed"]
        info=parsed["info"]
        token=info["tokenAmount"]
        decimals,amount=token["decimals"],token["amount"]
        if (parsed.get("type")!="account" or info["mint"]!=expected or info["owner"]!=pool["pool"]
                or type(decimals) is not int or not 0<=decimals<=18
                or (expected==WSOL and decimals!=9)
                or not isinstance(amount,str) or len(amount)>20 or not amount.isascii()
                or not amount.isdecimal() or not 0<int(amount)<2**64):
            raise ValueError("VAULT_IDENTITY")
        balances.append(Decimal(amount).scaleb(-decimals))
    return dict(slot=slot,base_reserve=float(balances[0]),quote_reserve=float(balances[1]),
                quote_per_token=float(balances[1]/balances[0]))


def reserves(pool, read=rpc):
    result = read("getMultipleAccounts", [
        [pool["base_vault"], pool["sol_vault"]],
        dict(encoding="jsonParsed", commitment="confirmed", minContextSlot=pool["verified_slot"]),
    ])
    slot = result["context"]["slot"]
    rows = result["value"]
    if len(rows) != 2 or slot < pool["verified_slot"]:
        raise ValueError("VAULT_SCHEMA")
    balances = []
    for row, expected in zip(rows, (pool["mint"], WSOL)):
        if not row or row.get("owner") not in TOKEN_PROGRAMS:
            raise ValueError("VAULT_PROGRAM")
        parsed = row["data"]["parsed"]
        info = parsed["info"]
        token = info["tokenAmount"]
        decimals = token["decimals"]
        amount = token["amount"]
        if (parsed.get("type") != "account" or info["mint"] != expected or info["owner"] != pool["pool"]
                or type(decimals) is not int or not 0 <= decimals <= 18
                or (expected == WSOL and decimals != 9)
                or not isinstance(amount, str) or len(amount) > 20 or not amount.isascii()
                or not amount.isdecimal() or not 0 < int(amount) < 2**64):
            raise ValueError("VAULT_IDENTITY")
        balances.append(float(Decimal(amount).scaleb(-decimals)))
    return dict(slot=slot, base_reserve=balances[0], sol_reserve=balances[1])


def usd_rate():
    row = request_json("api.exchange.coinbase.com", "/products/SOL-USD/ticker")
    timestamp = datetime.datetime.fromisoformat(row["time"].replace("Z", "+00:00"))
    price = Decimal(row["price"])
    if timestamp.tzinfo is None or not price.is_finite() or not Decimal(".01") <= price <= 100000:
        raise ValueError("SOL_USD_SCHEMA")
    return dict(usd_per_sol=float(price), event_ms=int(timestamp.timestamp()*1000),
                source="COINBASE_EXCHANGE_SOL_USD")


def decode58(text, limit):
    if not isinstance(text, str) or not 1 <= len(text) <= limit or any(c not in ALPHABET for c in text):
        raise ValueError("BASE58")
    value = 0
    for char in text:
        value = value*58+ALPHABET.index(char)
    return b"\0"*(len(text)-len(text.lstrip("1"))) + value.to_bytes((value.bit_length()+7)//8, "big")


def liquidity_instructions(tx, signature, pool):
    """Classify observed finalized instructions for this exact pool and both vaults."""
    if (not tx or tx["meta"] is None or tx["meta"]["err"] is not None
            or tx["transaction"]["signatures"][0] != signature):
        raise ValueError("LIQUIDITY_TRANSACTION")
    instructions = tx["transaction"]["message"]["instructions"]
    inner = tx["meta"].get("innerInstructions") or []
    deposits = withdrawals = 0
    for ix in [*instructions, *(item for group in inner for item in group["instructions"])]:
        accounts = ix.get("accounts") or []
        if (ix.get("programId") != PUMPSWAP or not accounts or accounts[0] != pool["pool"]
                or pool["base_vault"] not in accounts or pool["sol_vault"] not in accounts):
            continue
        try:
            discriminator = decode58(ix.get("data"), 256)[:8]
        except ValueError:
            continue
        deposits += discriminator == bytes([242, 35, 198, 137, 82, 225, 242, 182])
        withdrawals += discriminator == bytes([183, 18, 70, 156, 148, 105, 161, 34])
    return deposits, withdrawals


def liquidity_sample(pool, read=rpc, active=lambda: True):
    """Bound the audit to four recent finalized signatures for the verified SOL vault."""
    if not active():
        raise ValueError("AUDIT_STOPPED")
    signatures = read("getSignaturesForAddress", [pool["sol_vault"], dict(limit=4, commitment="finalized")])
    if not isinstance(signatures, list) or len(signatures) > 4:
        raise ValueError("LIQUIDITY_SIGNATURES")
    scanned = deposits = withdrawals = unavailable = 0
    seen = set()
    for row in signatures:
        if not active():
            raise ValueError("AUDIT_STOPPED")
        signature = row["signature"]
        if row.get("err") is not None or signature in seen:
            continue
        if len(decode58(signature, 88)) != 64:
            raise ValueError("LIQUIDITY_SIGNATURE")
        seen.add(signature)
        try:
            tx = read("getTransaction", [signature, dict(encoding="jsonParsed", commitment="finalized",
                                                       maxSupportedTransactionVersion=0)])
            added, removed = liquidity_instructions(tx, signature, pool)
        except (OSError, ValueError, KeyError, TypeError, AttributeError, IndexError):
            unavailable += 1
            continue
        scanned += 1
        deposits += added
        withdrawals += removed
    return dict(scanned=scanned, deposits=deposits, withdrawals=withdrawals, unavailable=unavailable)
