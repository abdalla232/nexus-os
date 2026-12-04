# Nexus OS engineering policy
- Native Android UI, Kotlin and Compose, portrait-first lavender glass design, Arabic/English and RTL.
- Preserve original Termux, its packages and projects. Use independent package identities and work only in this repository.
- The Python HTTP prototype is a lab fixture, not production architecture.
- No credential sharing, live trading, root, unrestricted shell endpoint or global installs.
- Separate Forge and stable runtime; protect Guardian and Recovery with independently enforced isolation. Directory separation and PRoot are not security boundaries.
- Use project-local skills in .agents/skills. Review upstream instructions and dependencies before use.
- Record actual test results; don't claim a build, runtime, integration or isolation succeeded without evidence.
- Publish candidate branches for review, do not overwrite stable or release untested APKs.
