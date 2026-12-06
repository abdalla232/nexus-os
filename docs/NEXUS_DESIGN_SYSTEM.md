# Nexus OS — professional workspace candidate (V30)

Owner requested an app-wide professional trading-application visual quality
instead of the previous large Sage/Mint glass cards. This branch is a candidate
on top of the API Intelligence candidate (V29), not a released APK.

## Shared design
- Native Compose, portrait-first, Arabic RTL and English LTR. No webview.
- Neutral graphite/navy dark palette, white/cool-gray light palette, consistent
  dividers, 8–16dp component radii, restrained accents and denser typography.
  Respect an explicitly saved dark/light preference and accent. Dark is the
  default when no dark preference is saved; select Dark in Settings if needed.
- Shared shell, headings, icons and cards; bottom navigation: Home, Market,
  Trade, Nexus AI, More. Existing tools, activity, Guardian and settings remain
  accessible in More/Apps. AI keeps its dedicated composer layout.
- Market section tabs link GMGN, Meme Desk, manual Paper and AutoTrade.
  These switch screens, not keep a running session alive. Existing lifecycle,
  lease and stop behavior is unchanged.
- Home prioritizes the trading terminal and real module/task/bridge state;
  it does not display invented token prices, balances or chart series.
- GMGN discovery shows a divided market list with logos, price and change,
  capitalization, liquidity, volumes and existing lifecycle data.
- AutoTrade has more compact cards, enlarged chart, semantic gain/loss colors,
  and session stop/pause/start controls near the top before the research tabs.
  All existing owner confirmation, payloads, limits and risk logic remain.
- Paper preserves its separate virtual wallet and chart, makes unknown wallet
  state explicit, and uses the same shared visual system.
- Nexus AI uses a compact model header and a single-row composer; existing
  chat/session/model and task approval behavior is unchanged.
- API Anything results in Agent and Jobs are structured metrics and preview
  rows with optional original JSON. No new upstream permissions or API calls.

## Required verification
Source review only. No Android compile, screenshot, layout, runtime or latency
claims for V30. Build with the project's pinned Gradle/JDK/AAPT2 environment;
verify dark/light and Arabic/English, 360dp and larger screens, IME, large font,
all navigation and accessibility, chart gestures, session cancellation,
wallet persistence, approvals, and the V29 API Anything smoke tests. Do not
promote to stable without device evidence. Remaining individual modules
(Forge, Guardian, Files, Tools, Recovery, Supervisor, Terminal) inherit shared
theme and navigation but still need detailed workflow-specific screen passes.
No backend or database schema changes relative to V29.
