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

## V30 — Nexus Pro candidate (2026-12-06)

Owner requested a professional trading-platform appearance throughout the app, following the dark emerald AutoTrade and Codex reference mockups. The images are visual references, not verified market data or actual screenshots of the implementation.

- Shared dark charcoal/teal semantic palette, tighter shapes, high-contrast hierarchy, restrained icon tiles and unified bottom navigation. One-time migration chooses dark mode; user can still select light mode or their previous accent. No other preference reset.
- Home prioritizes the market terminal, AutoTrade, GMGN and manual paper wallet while preserving the original modules, pinned shortcuts, search, clock and tasks.
- Codex adds a branded session panel, quick commands (fill input only), distinct conversation cards and command composer. Actual API Anything job results are projected as structured fields with original raw log available. No invented titles, status or results.
- AutoTrade places its actual paper-wallet equity, cash, net and realized P&L, drawdown and session status above the chart. Larger observed candlesticks with a reference line; session controls precede order-flow analysis on the terminal page. Preserve existing source units, missing data markers, chart interactions, approval and lifecycle checks.
- Existing Forge, Guardian, GMGN, Paper, tools and other modules inherit common Material3 theme and navigation. Individual module-specific layout redesigns, API Explorer and device accessibility/performance QA remain outstanding.
- No Python/Node backend changes, bridge protocol changes, ledger migrations, trading strategy changes or added dependencies in this V30 UI candidate. Existing V29 API Anything installation remains required for its operations.
- Build, on-device rendering, keyboard/RTL, screen navigation and trading acceptance not yet verified by the editing environment. Verify regression tests and signed debug APK before promoting; review all modules on the reference phone.

### V30.1 device-feedback correction
The owner's V30 screenshots show black headings on dark backgrounds, a tall repeated AutoTrade status card, chart below the initial viewport, scientific-notation quote and excessive precision with trailing negative signs in RTL. Set root and custom card content colors explicitly; compact home and session summary; retain realized P&L/drawdown in Portfolio; display SOL price as a decimal with eight significant digits and percentage metrics to two decimals. Preserve raw backend values, source units and approval/lease logic. V30 ran on the owner phone; V30.1 changes have not been built or visually validated yet.

### V30.2 — Codex readability pass
Owner screenshot showed a GMGN candles analysis prompt rendered as a large raw JSON chat bubble, black headings and timing labels, and a tall two-row composer. Exact GMGN research envelopes now use a compact read-only summary, with an explicit original-data dialog and copy action. Drafts remain editable; normal prompts remain normal. Existing transmitted prompts and local conversation history are unchanged. The summary handles truncated envelopes without pretending the JSON is complete. Header/model and timing are compact; send/stop share a single-row composer. V30.1 root content color fix remains included. Four standalone Kotlin checks of the snapshot recognition/action extraction logic passed in the editing environment; Android Compose compilation and device layout remain unverified. No backend changes.


## Build 55 — native design system

- Lavender and gray are the default for fresh preferences. Saved accent and density choices are preserved. The Sage/Mint glass geometry, charcoal hierarchy and portrait navigation carry forward through shared Compose surfaces, typography, shapes and semantic status colors.
- Home puts market entry points and bridge status first, then shortcuts and a compact module grid. The fixed dock anchors navigation during scrolling and includes the active market destination. The module grid expands with an Android animation that follows the system animator scale. English and Arabic use Android system fonts and font scaling.
- Charts show only provider candles, observed samples, and recorded paper execution evidence. Paper execution marks indicate time within a candle bucket. Price and volume keep the chart source and currency. Historical gaps remain visible. Manual paper chart summaries show whether estimated P&L comes from stale marks.
- Shrine Live refreshes UI status in the foreground, more slowly when idle. This controls the display refresh. Observation session lifetime continues under the existing bridge rules. Skills inventory is loaded on entry and no longer polls the job ledger. The existing approvals and rate limits govern market reads and paper operations.
- In Codex, the tools menu links to provider status and the project skill inventory. Forge evidence is fetched when the owner opens the candidate records dialog. It shows recorded milestones, scoped changed files and test results for Forge candidates. The chat engine retains its existing command and approval contracts.

## Build 56 — visual refinement candidate

- The Build 55 reference governs the design. Translucent lavender and charcoal glass surfaces, an ambient accent gradient, a compact dock and the original Nexus monogram carry through both themes. Existing accent, density, clock and widget choices stay in the same preference store.
- Home shows device time and battery, the actual bridge state, task count and module entry points. Apps uses a four-column launcher. Press and hold for shortcut options or open the pinned section editor to pin, unpin and move shortcuts. The old shortcut set initializes the ordered list without dropping saved pins.
- The trading terminal opens on the chart, ahead of the portfolio and mission summaries. Shrine keeps observation setup collapsible and uses the pool's native quote. Chart readouts identify historical, mixed and observed candles, expose exact displayed values and leave unsupported historical volume unavailable. Token identity uses already received metadata matched to the exact mint.
- The design is a review candidate pending the owner's visual approval.
