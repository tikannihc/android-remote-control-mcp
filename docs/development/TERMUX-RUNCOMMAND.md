# Termux RUN_COMMAND Integration

Status: implementation in progress. This guide describes the approved architecture and verified transport foundation. It does not claim the MCP tools or managed process lifecycle are complete.

## Purpose and boundary

Termux RUN_COMMAND is a separate command-execution integration for Termux, not an extension of the existing Shell backend.

- Keep Termux separate from AppShellBackend, ShellProcessManager, android_shell_* and Shizuku/SU.
- Never represent Termux execution with elevated=true.
- Keep Termux authorization, approval, process identity, persistence and lifecycle independent from Shell.
- Keep Termux tools disabled by default until the dedicated policy and approval flow is implemented and verified.

## Device prerequisites

1. Termux must be installed and enabled. The verified development device used Termux F-Droid 0.118.3 on Android 16 / ARM64.
2. The Android Remote Control caller app must declare com.termux.permission.RUN_COMMAND.
3. The user must grant that dangerous permission to the exact caller package through Android App Info. A manifest declaration alone is not a grant.
4. Termux must have allow-external-apps=true in ~/.termux/termux.properties.
5. Verify the runtime permission independently. Do not infer it from allow-external-apps=true, package visibility, or a failed/empty dumpsys query.

The device previously had allow-external-apps=true. The RUN_COMMAND runtime grant remained UNKNOWN in the latest captured report. Do not change the Termux property unless a fresh check establishes it is required.

## Transport semantics

The client calls the explicit Termux service component:
- Package: com.termux
- Service: com.termux.app.RunCommandService
- Action: com.termux.RUN_COMMAND

A unique one-shot PendingIntent is supplied for result delivery. am startservice is not a substitute for this callback when command output and exit status are needed.

Foreground and background result shapes differ:
- Foreground mode returns a terminal-session transcript; stdout/stderr are not separate in the same way as background mode.
- Background mode returns stdout, stderr and exit code after the command completes.
- The combined result payload is bounded to approximately 100 KB. Termux reports original output lengths and truncation.
- A callback timeout does not prove that the Termux-side command has stopped.
- RUN_COMMAND is not an interactive persistent shell protocol and does not provide true live output streaming or command injection into an existing session.

## Approved managed-process direction

Managed background execution is intended to use a fixed, reviewed Termux-side wrapper, not arbitrary shell text assembled from MCP parameters.

1. Start a detached task and return an opaque task ID.
2. Persist task metadata, PID/process group, process-start identity, stdout/stderr file locations and final status under a private Termux state directory.
3. Retrieve status and bounded output pages through separate short-lived RUN_COMMAND invocations.
4. Validate task ID, paths, PID and process-start identity before any kill action. PID alone is insufficient because it can be reused.
5. Finalize and recover task state safely after app/server restart.
6. Keep output private by default; do not write task logs to shared storage unless a separately reviewed export is requested.

This lifecycle is a design target, not yet a verified implementation.

## Developer build and test commands

On Termux Android ARM64, run Android Gradle tasks only through the repository ARM64 wrapper or a runner that invokes it.

    bash scripts/termux-arm64-gradle.sh :app:compileFossDebugKotlin --console=plain

Focused Termux result/dispatcher test:

    TEST_CLASS="com.danielealbano.androidremotecontrolmcp.services.termux.TermuxRunCommandResultTest" bash scripts/termux-arm64-test.sh

Do not invoke raw ./gradlew for Android Gradle tasks on Termux ARM64. It can select the host Linux AAPT2 binary and fail before Kotlin tests execute. Desktop workflows continue using the normal Gradle wrapper/Makefile.

## Current verified milestone

- Manifest permission and package visibility declarations are present in the captured source.
- One-shot client, result parser, callback receiver and execution-ID dispatcher are present.
- The parser/dispatcher test suite has nine test functions and previously passed through scripts/termux-arm64-test.sh.
- The client has no production MCP call site in the latest captured source.
- Dedicated Termux policy/approval, managed lifecycle, MCP registration, integration tests, APK build/install and live Termux execution remain pending.
- Runtime RUN_COMMAND permission grant remains UNKNOWN.

## Safety and rollback

- Do not install a FOSS Debug APK over the Production package. They use different signing identities.
- Do not uninstall or replace Production, generate a replacement Production signing key, or change Production signing identity.
- Do not use screen control or Elevated Shell Helper for this workstream.
- Preserve all existing modifications and backups. Do not reset, clean, stash, delete, or overwrite unrelated files.
- Do not commit or push without separate approval.
