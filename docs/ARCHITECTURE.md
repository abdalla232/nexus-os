# Nexus architecture decision 001: native first
Status: accepted design, implementation incomplete.

The application preview is com.nexus.os.preview, a separate Android package with no requested permissions and no HTTP server. It contains the native shell, preferences, tasks and basic device metrics. Codex, runtime, Forge, Guardian and Recovery are explicit future components, not functioning services.

Final architecture: native Shell/Core communicates with independently packaged runtime (proposed com.nexus.runtime) using narrowly scoped authenticated IPC. Evaluate upstream Termux and rebuild affected bootstrap/packages for the new prefix before integrating; never replace or touch com.termux. Use a dedicated developer identity and build workspace for Forge, with candidate artifacts passed to Guardian/Recovery for independent checks. Use separate Android UIDs and validate access denial; no claim of security until demonstrated. Keep secrets outside Git and do not expose an arbitrary command endpoint.

Codex adapter: evaluate version-matched CLI/app-server protocol in an isolated test directory first. Separate process availability, handshake, authentication and successful scoped task evidence.

Release: preview debug APK is not a production release. Require CI build, package identity and install alongside original Termux, UI/RTL checks, then runtime and agent tests.
