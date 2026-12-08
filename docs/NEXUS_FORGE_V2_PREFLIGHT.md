# Nexus Forge V2 — candidate preflight
2026-12-08. Base c2cd3a700e4f35164fed7d615ace2802a53ba5a2 (Context Optimization). Latest owner-tested functional reference is 467028a9 (15/15).

An authenticated, owner-initiated POST /forge/preflight, under the existing operation lock, inspects the actual local candidate. Non-persisting modes of existing candidate/source inspections preserve the manifest. Checks current Git scope and pinned HEAD, recorded plan checksum, Guardian readiness, and existing static source contract. For applied chat-ui candidates, checks the current reviewed source digest against recorded 23-case JVM test evidence. Reports resource/toolchain availability before recommending test or build preview; build base must remain in existing PINS. No new build pins, source editing contracts, actions or authority. Documentation candidates still require manual document review.

Existing Forge task details include an explicit inspection button, a recommended next stage and blocking codes. Recommendations are point-in-time and advisory, not proof of readiness or permission to run. No automatic dispatch, model call, source write, test, build, install or merge. Existing approval gates and revalidation remain mandatory. The historical reviewed Kotlin edit is still narrowly restricted and the old build pin may prevent builds on current bases. This increment does not implement unrestricted self-development.

Eight isolated Python unit tests executed successfully in Linux (0.001 s); they test the deterministic stage decision on fixture facts, not actual Git/HTTP inspection or Android.
Verified tested Git blobs:
- tools/nexus_forge_preflight.py 8916d313e1bcedfc1e122e71de6fda4541419c37
- tools/test_nexus_forge_preflight.py 54a3c362db3c50f2f26dfb0ba73d7e07e4a0b489
Reproduce: python -m unittest discover -s tools -p 'test_nexus_forge_preflight.py'.

Device gate: build the stacked Router, Batch, Context and Forge preflight candidate. Inspect a harmless existing or newly prepared docs candidate, verify source and manifest remain unchanged, check paused Guardian and unexpected changes, and confirm old pin restrictions remain. Full regression, actual Git preflight integration, Android build and device validation pending. Keep draft.
