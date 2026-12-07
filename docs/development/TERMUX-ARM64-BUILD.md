# Termux ARM64 Build Setup

Status: Maintained workflow guide
Last reviewed: 2026-12-05
Scope: Local Android development, build preparation, and JVM unit tests on Termux ARM64

This guide documents the repository's Termux ARM64 build path. It is separate from
the normal desktop Gradle workflow.

## 1. Environment and prerequisites

The previously verified environment baseline was:

- Host: Android / Termux
- Architecture: aarch64
- Java: OpenJDK 21, with OpenJDK 17 available for Maven toolchain use
- Maven: 3.10.2
- Gradle wrapper: 9.7.1
- Android Gradle Plugin: 9.3.2
- Android compile SDK: 37
- Android SDK: `$HOME/android-sdk`

Treat these versions as the recorded verification baseline, not as an automatic
requirement to downgrade or replace a newer working installation.

The repository has `foss` and `gms` debug unit-test variants. The Termux
preparation script requires Python 3, Maven, the Java `jar` tool, JDK 17,
the ngrok Java submodule, and the Android SDK components described below.

## 2. Android SDK ARM64 compatibility

Some Android SDK Build Tools binaries supplied for this environment may be
x86-64, while Termux runs on ARM64.

The documented local workaround uses:

- Build Tools 36.0.0 `aidl` as a symlink to Build Tools 34.0.4 `aidl`
- The original Build Tools 36.0.0 binary preserved as
  `aidl.x86_64.backup`
- Termux-provided ARM64 `aapt2`, selected through
  `android.aapt2FromMavenOverride`

The preparation script validates the Build Tools 34.0.4 AIDL ELF machine
as AArch64 (183). If the Build Tools 36.0.0 AIDL is x86-64 (62), it preserves
the original binary before creating the symlink. If a symlink already exists,
the script checks its target and requires the original backup to remain present.

**Do not delete or overwrite the original AIDL backup.** The version substitution
is a local compatibility workaround, not a claim that Build Tools 34.0.4 and
36.0.0 are interchangeable.

The Gradle entry point separately verifies that the Termux `aapt2` executable
is available, runs its version command, checks its ELF machine value is 183,
and passes the override to Gradle exactly once.

## 3. Maven toolchain and ngrok Java artifacts

The ngrok submodule requests JDK 11 through `toolchains.xml`. The recorded
Termux setup uses JDK 17 to compile Java sources configured for Java 11
source and target compatibility.

The preparation script sets `JAVA_HOME`, `JAVA_11_HOME`, and
`JAVA_17_HOME` to the selected JDK 17 directory for the Maven commands.

Gradle requires these generated files:

- `vendor/ngrok-java/ngrok-java/target/ngrok-java-1.2.0-SNAPSHOT.jar`
- `vendor/ngrok-java/ngrok-java-native/target/ngrok-java-native-classes.jar`

When either JAR is missing, the preparation script performs the Java-only
Maven steps:

1. Compile `ngrok-java-native` with its required modules.
2. Package `ngrok-java`, skipping tests.
3. Package the native module's Java classes into its classes JAR.

It deliberately does not run Rust, Android NDK, or native `.so` build steps.
Generated artifacts remain in Maven `target/` directories and should not be
committed as source files.

## 4. Script responsibilities and execution order

The Termux workflow has three separate entry points:

### 4.1 Environment preparation

Run:

```bash
./scripts/termux-arm64-prepare.sh
```

This validates the ARM64 environment, JDK/Maven prerequisites, AIDL workaround,
AAPT2 architecture, and required ngrok Java artifacts. It prepares the local
environment; it does not invoke the repository Gradle build.

### 4.2 Central Gradle entry point

All Android Gradle invocations from Termux ARM64 helper scripts must use:

```bash
./scripts/termux-arm64-gradle.sh
```

The wrapper checks:

- Linux host and `aarch64` machine architecture
- Termux `PREFIX` at `/data/data/com.termux/files/usr`
- Executable Termux `aapt2` in `PATH`
- AAPT2 version command and AArch64 ELF machine value 183
- Executable repository `gradlew`

It then delegates to the repository's `gradlew` and supplies
`-Pandroid.aapt2FromMavenOverride=$AAPT2` once. Pass Gradle tasks and options
as ordinary arguments.

The wrapper does not run environment preparation. Call
`termux-arm64-prepare.sh` separately when AIDL or ngrok artifacts need
preparation.

Do not invoke raw `./gradlew` for Android Gradle tasks on Termux ARM64:
Gradle may select a host Linux AAPT2 binary that cannot run on Android.

### 4.3 Test runner

Run the default FOSS storage-provider test:

```bash
./scripts/termux-arm64-test.sh
```

The test runner:

1. Selects the requested variant and test class.
2. Creates a persistent log.
3. Runs `termux-arm64-prepare.sh`.
4. Runs the selected Gradle unit-test task through
   `termux-arm64-gradle.sh`, with `--stacktrace` and
   `--console=plain`.
5. Records the final exit code and log path.

The default settings are:

- `TEST_VARIANT=foss`
- `TEST_CLASS=com.danielealbano.androidremotecontrolmcp.services.storage.FileOperationProviderTest`
- `ARCMCP_LOG_DIR=$HOME/.local/state/arcmcp/reports`

Examples:

Select the GMS variant:

```bash
TEST_VARIANT=gms ./scripts/termux-arm64-test.sh
```

Run another test class:

```bash
TEST_CLASS=com.example.YourTest ./scripts/termux-arm64-test.sh
```

The supported variants are `foss` and `gms`. The runner writes a timestamped
log under `$HOME/.local/state/arcmcp/reports/` by default. Override the
directory with `ARCMCP_LOG_DIR`.

## 5. Desktop workflow boundary

Desktop Linux, macOS, and Windows workflows remain unchanged. Use the normal
repository `./gradlew` and existing Makefile targets on desktop.

The desktop Makefile must continue to use:

```make
GRADLE := ./gradlew
```

Do not route desktop builds through `termux-arm64-gradle.sh`. Conversely,
do not bypass the Termux wrapper for Android Gradle tasks on Termux ARM64.

## 6. Logs and diagnostics

The test runner's persistent log includes preparation output, Gradle output,
the Gradle stack trace on failure, and the final exit code.

A successful resource-merge task confirms that the task completed with exit
code 0. It does not, by itself, prove that every diagnostic message in the log
is harmless or absent.

Investigate any occurrence of `No package ID 7f found` in the complete log
before classifying it. Do not change resource identifiers, SDK versions, or
AAPT2 binaries solely on the basis of that message without inspecting its
surrounding log context.

For a failed run, retain the full log and report at least:

- The exact Gradle task and test filter
- Final exit code
- The first meaningful failure and relevant stack trace
- The persistent log path

## 7. Verification record

### 7.1 Previously recorded device verification

The earlier environment verification recorded:

- Termux ARM64 AIDL executable runs.
- Termux ARM64 AAPT2 executable runs.
- Maven compiled 15 Java class files in `ngrok-java-native`.
- Both required ngrok JAR files were generated.
- Gradle reached KSP after passing the AIDL task.
- `FileOperationProviderTest` FOSS: 73 tests, 0 failures, 0 errors, 0 skipped.
- `FileOperationProviderTest` GMS: 73 tests, 0 failures, 0 errors, 0 skipped.
- SAF append cancellation regression test passed in both variants.
- Total: 146 test executions across FOSS and GMS.

### 7.2 Regression review recorded on 2026-12-05

The following results were recorded during the current patch-recovery work:

- Focused Shizuku shell backend tests: 21 passed, 0 failures/errors/skipped.
- Focused Settings logging tests: 8 passed.
- Full FOSS Debug unit-test run: 3,921 tests; 3,919 passed, 1 failed during
  Cloudflare integration-test setup because `cloudflared` was unavailable
  on the host, and 1 was skipped.
- A subsequent full run excluding only the Cloudflare integration test class
  completed successfully: 3,920 tests, 3,919 passed, 0 failed/errors, 1 skipped.

The Cloudflare integration test behavior remains unverified by that
exclusion-based run. Do not describe the full unfiltered suite as completely
passing.

These are dated verification records for the worktree at the time of testing;
rerun the relevant tests after material source or build-workflow changes.

## 8. Scope and safety

- `local.properties` remains machine-local.
- SDK binaries and backups remain outside Git source control.
- Maven-generated JARs remain build outputs.
- These scripts do not modify production Kotlin source.
- The preparation script does not start Rust or Android NDK native builds.
- Preserve existing user modifications and local SDK backups.
- Do not replace the desktop Gradle entry point with the Termux wrapper.

## 9. Quick reference

| Goal | Command |
|---|---|
| Prepare Termux ARM64 environment | `./scripts/termux-arm64-prepare.sh` |
| Run default FOSS test | `./scripts/termux-arm64-test.sh` |
| Run GMS test | `TEST_VARIANT=gms ./scripts/termux-arm64-test.sh` |
| Run a selected test class | `TEST_CLASS=com.example.YourTest ./scripts/termux-arm64-test.sh` |
| Invoke a Gradle task on Termux ARM64 | `./scripts/termux-arm64-gradle.sh <task> [options]` |
| Use Gradle on desktop | `./gradlew <task> [options]` |
