# Aegis

Aegis is a personal on-device Android assistant: one switch, a floating
progress icon, parameterized playbooks executed and verified on the phone,
helpers that start only when needed and a clean-off state with a shutdown
receipt. The cloud side only plans new tasks and repairs playbooks; routine
work runs locally.

## Repository layout

- `app/src/main` — Android app source (Java, no Gradle; manual
  aapt2 → javac → d8 → zipalign → apksigner pipeline in `build.sh`).
- `tests/` + `test_*.py` — JVM logic tests and offline fault-injection
  tests (bubble/progress, shutdown receipt, helper freeze, agent registry).
- `relay/` — Cloudflare Worker relay (secrets are environment bindings,
  never committed).
- `client.py`, `aegis_progress.py` — lead-side client and canonical
  progress emitter. Local config lives in `config.json` /
  `relay-config.json`, both gitignored; see `config.example.json`.
- `prompts/` — Code/UI/Debug role prompts and lessons.

## Build & test

GitHub Actions (`.github/workflows/android.yml`) runs the bulk of testing:
JVM/Python tests plus an Android emulator (KVM) build, install, launch and
screenshot smoke test on every push/PR. Shizuku AARs are fetched from Maven
Central and verified against `libs/shizuku/SHA256SUMS` by
`scripts/fetch-shizuku.sh`; native libraries and local models are not
committed and are provisioned on-device.

Real-device testing is reserved for what an emulator cannot prove:
HyperOS overlay behavior, banking-app clean-off, Shizuku/helper freeze,
battery/heat and real touch operation.

Local build needs JDK 17 and Android SDK build-tools 34 / platform 34:

```sh
AEGIS_PROGRESS=0 ./build.sh
AEGIS_PROGRESS=0 ./run_tests.sh
```

## Safety

No root. Payment, sending messages, deletion, passwords/OTP always require
the owner's explicit confirmation. Turning Aegis off must return the phone
to its pre-on state; a hashed shutdown receipt is verified on next start.
