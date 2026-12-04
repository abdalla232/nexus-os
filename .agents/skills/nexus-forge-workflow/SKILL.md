---
name: nexus-forge-workflow
description: Plan and execute a scoped Nexus Forge change without disturbing stable runtime.
---

# nexus-forge-workflow

Read AGENTS.md and architecture decisions. Start from a clean development branch or worktree, not active runtime. Identify affected components, acceptance tests and rollback path. Implement smallest coherent change, run relevant tests, review diff and secrets, then record evidence and prepare a candidate PR. Keep development and stable data separate. No unapproved release, global installs, trading changes or modifications of original Termux.
