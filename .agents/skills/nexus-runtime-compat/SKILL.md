---
name: nexus-runtime-compat
description: Investigate Termux forks, Android ARM64 packages, bootstrap compatibility, and APK identity.
---

# nexus-runtime-compat

Read upstream Termux app and package build docs before changing paths. Pin upstream commits and record licenses. Verify distinct applicationId, UID, signing and bootstrap prefix; never mix packages built for different prefixes. Build only in disposable CI or separate project directories. Check basic shell, Python, Node and Git on a real device before promoting. Never uninstall or update the original Termux. Reference: https://github.com/termux/termux-packages/wiki/Building-packages
