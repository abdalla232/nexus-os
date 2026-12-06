# Nexus OS — master UI reference

Owner approved the Sage/Mint glass-style mobile mockups (Paper, AutoTrade and Technical Analysis). This document records their visual rules; the raster reference is not embedded in this commit.

- Native portrait Compose, Arabic RTL and English LTR. No webview or actual live-money trading.
- Sage background, emerald primary accent, soft pale surfaces, 18–28dp rounded corners, low elevations, thin borders, readable text. Preserve existing color preference; green is default for new installs. Dark palette remains supported.
- Shared header icon surfaces, compact dock, section hierarchy, glass-like cards and clear primary/secondary action labels. Use 48dp minimum targets where possible. No purely decorative fake controls.
- Wallets show only verified local ledger data. Disconnected is not zero. Research wallet remains distinct from manual paper ledger.
- Paper chart embedded in trade form and Chart tab; choose open position chart via icon. Explicit start/stop, foreground only, no automatic trades. Chart preview is read-only and does not update ledger marks; mark polling and chart polling are mutually exclusive. Start/stop may be temporarily disabled during a request to avoid overlapping actions.
- Auto research chart consumes existing quote observations and schedules one candle request after the price delay at most once per 30s attempt. Sequential, no additional concurrent polling. A candle request can lengthen the quote cycle. No change to policy or ledger.
- 30s/1m/5m/15m/1h. Closed candles from GMGN, unfilled gaps, volume from source only. Provisional candle from observed retrieval-time samples only, transparent, not authoritative OHLC; provider source timestamp unknown. Show only when it matches the next closed-window bucket. Paper chart can show recorded entry line. EMA, OBV, zoom, full screen and trade markers are follow-up work. 
- App-wide theme, header and dock affect all screens; initial detailed layout work is limited to Paper and AutoTrade. Other modules need individual review. 
- Existing Guardian, read-only API, 3s backend admission interval and account cooldown remain. Stop external bots sharing the account. No credentials in repository. Build and live device validation required before marking complete.
