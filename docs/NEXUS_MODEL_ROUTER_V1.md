# Nexus Model Router V1

Opt-in automatic reasoning in Nexus Chat. The selected model and service tier remain unchanged. The router selects only a reasoning level advertised by the selected model. Simple greetings and short definitions may use a lower effort; long or explicitly complex tasks may raise effort to medium or high. Ambiguous requests use the manual setting. Local-only requests, slash commands, attachments and GMGN snapshot requests retain their existing handling. No automatic xhigh escalation, cross-model switching, additional provider calls or changes to trading permissions.

Routing uses lexical heuristics, not semantic difficulty measurement. It can misclassify. Faster response or reduced quota use is not guaranteed. The manual effort remains configurable; disabling automatic reasoning restores manual selection. The displayed per-turn effort is the requested value, not verified provider consumption.

## Validation

The 16 isolated Kotlin smoke assertions ran successfully on a JVM using exact uploaded ModelRouter.kt and ModelRouterSmoke.kt blobs, with a fixture containing the two relevant ChatPresentation predicates. Verified Git blob IDs: 52cb88de485cac04580aacf62ab04d32b9f8ab52 and 7be73e1c96a3c111fe2f831b802584def2960289. Full Android compilation, device behavior, Codex latency and quota measurements remain pending.

## Acceptance

Open chat model settings, enable automatic reasoning, inspect the suggested effort for a greeting and a complex diagnostic, submit ordinary messages, and verify the requested effort shown in the Codex status. Disable automatic reasoning and verify the manual setting. Confirm local commands and attachment handling are unchanged. Keep this candidate separate from the last device-tested build.
