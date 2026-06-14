# Android unit tests

Fast, deterministic JUnit tests for the background-mode native bridge.

## What is tested

`BackgroundModeState` — the Android-free decision core extracted from
`BackgroundMode`. It owns the enable/disable + foreground/background state
machine, decides when to bind/unbind the foreground service, and decides which
events (`activate` / `deactivate` / `failure`) go back to JS.

The tests reproduce the field bugs as regressions:

- repeated enable/disable and background/foreground (no duplicate events),
- switching foreground/background **too fast** (events stay strictly ordered),
- a bind whose result arrives **after** the user disabled / returned to
  foreground — "recovery stuck in the middle" (never reports a stale `activate`),
- bind/unbind failure and unexpected service death (never wedges; recovers),
- the JS snippet sent to the web view stays byte-for-byte compatible and the
  reported active state always matches the real bound state.

## Why a plain `java` project (no emulator / Robolectric)

`BackgroundModeState` has **zero Android imports**, so the entire logic runs on
a normal JVM. That makes the tricky concurrency/ordering cases *deterministic*
instead of flaky: operation results are injected explicitly rather than racing a
real service binder. Only `BackgroundModeState.java` is compiled from the plugin
sources (see `build.gradle`); the Android-coupled files are excluded.

## Run

```bash
cd tests/android
gradle test          # or: ./gradlew test
```

Report: `build/reports/tests/test/index.html`.

On a failing test the transition log is printed to stdout (via a JUnit
`TestWatcher`), so you can see exactly which step the state machine stopped on.

> Requires a JDK and Gradle. These tests are standalone and do **not** need the
> Android SDK or a Cordova app.
