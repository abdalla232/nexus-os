# Nexus Project Engine V1

Opt in with `NEXUS_PROJECTS_ENABLED=1`. Open Scripts, expand Nexus Project Engine, and refresh. The authenticated loopback endpoints use existing Guardian readiness, resource admission and the shared nonblocking bridge lock. No Codex tools, automatic transmission, background scanning, execution or editing of existing projects.

The catalog includes the current Nexus checkout and up to eight named directories in `~/nexus-builder/projects-v1`. Creation uses a new lowercase slug and exclusive directory/file creation, with fixed README.md and main.py starter contents. It does not execute the starter or overwrite existing files. An interrupted creation may leave a partial directory; inspect it rather than retrying blindly. No arbitrary external project registration, deletion, or modification is provided.

The explorer allows bounded directory listings and previews of selected UTF-8 source/document file types, up to 16 KiB, with SHA-256. Relative paths, depth and entry limits are enforced; hidden names, selected sensitive filenames, symlinks, hard-linked files and nonregular files are rejected. Filename filtering is not secret detection. Source may contain secrets; local preview is not sent to Codex. The workspace is organizational separation, not a UID sandbox; the parent builder directory and local checkout remain trusted. Project directories are not included in Recovery V2 snapshots.

## Validation

Ran the 10 isolated Python unit tests in a Linux temporary directory: all passed. Verified exact uploaded source and test blob IDs ecc808ff3968b934a91e3d36c865868e93589d2c and adbebf6981296f9bf048890f58799564a1ce59f0. Android/Termux filesystem compatibility, bridge endpoint integration, Kotlin compilation, native rendering and full stacked regression have not been tested. PR70–72 also remain pending device QA. Preserve the old guardian.json and jobs.json before first starting the stacked bridge containing the PR72 permission migration.

## Termux QA correction

Owner's Core V4 device build at 13ddde901552c2e6d181185b0ae9e060aa6ef150 ran 484 Python tests in 19.886 seconds, with one failure and one error: the capability inventory still expected seven entries, and Python 3.14 on Android did not support Path.hardlink_to(). Updated the exact inventory assertion to the ten intended IDs while preserving default permission assertions. Split file-limit/encoding coverage from the hard-link integration test. A mandatory mocked fstat test exercises the actual hard-link rejection policy on every platform; the separate real-link integration test skips only when the OS/filesystem does not support or permits no hard links. Production code and access controls are unchanged. The corrected full suite and Android build have not yet been rerun on device.
