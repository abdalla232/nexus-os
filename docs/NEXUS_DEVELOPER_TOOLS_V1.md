# Nexus Developer Tools V1

Adds three fixed job capabilities. They are disabled by default, require existing Guardian permission and explicit approval, and use the existing bounded job worker and receipts. Available in chat, Workflow Builder and Missions.

- `/check project`: AST parse Python files immediately inside `tools` and `tools/nexus_market` in the current Nexus checkout. At most 256 files, 512 KiB per file, 16 MiB total, 10-second job timeout. No execution of scanned source. Reports at most eight path/line issues; incomplete scan or syntax errors are not semantic success.
- `/test project`: runs the three fixed reviewed regression modules for Workflow Builder, Orchestrator and Missions (20 test methods at this revision). 25-second job timeout, temporary HOME and fixtures, aggregate results. Not the entire suite and not a live-device test.
- `/check build`: checks fixed existing Java 17, Gradle 8.9, Android SDK 35, AAPT2 and apksigner paths, 10-second job timeout. Does not verify executable versions or perform a build, install or package download.

No arbitrary paths, shell commands, other projects, network operations, APK installation, trading, or additional background worker. Current checkout only. Job transport completion is distinct from semantic success; incomplete results stop workflows or missions.

## Migration and rollback

The new bridge accepts the previous Guardian rule schema, preserves prior permissions and pause state, and adds three disabled rules. Before starting it, stop the old bridge after jobs finish and preserve private copies of `~/nexus-builder/manager-data/guardian.json` and `jobs.json` if present. Older bridge versions can reject expanded permissions and new job IDs. Do not silently restore stale files over newer work. No automatic rollback or permission elevation.

## Validation

Added ten regression tests for bounded parsing, symlinks, size limits, fixed test selection, semantic status, build-path checks, invalid actions and migration. Updated the catalog-size assertion. These tests have not been executed in this session. Full Python regression, Android build, on-device tool execution and the stacked Orchestrator/Mission increments remain pending. Last owner-reported working candidate: Core V3, PR69. No new APK produced here.
