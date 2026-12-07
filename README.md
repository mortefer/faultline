# Faultline

Car diagnostics for VAG cars (Audi, VW, Škoda, SEAT) from an Android phone, over the WiFi
hotspot of a **VNCI 6154A** diagnostic interface. No laptop, no dealer software.

> **Work in progress.** Expect rough edges. Use at your own risk.

## What it does

- Lists the control modules in the car, as reported by the gateway and found on the CAN bus
- Reads each module's identification: part number, software and hardware version, system name, serial
- Reads fault codes (UDS and KWP/TP2.0 modules) and shows their state: active, intermittent, pending, stored
- Clears fault codes, one module at a time, with confirmation (ignition on, engine off)
- Keeps a garage: every scan is saved on the phone per car (by VIN) and can be reviewed later
- Records a full session log of the traffic to the interface, for troubleshooting

Supported cars: VAG cars from **2012 onwards**, including the older TP2.0/KWP modules
fitted to them.

## Safety

Faultline only **reads** from the car. The single exception is clearing fault codes, which
you start yourself and confirm. The core library enforces this with an allowlist of
diagnostic services: anything else (coding, adaptations, security access, flashing, resets,
actuator tests) is refused before it reaches the interface. A clear is sent once and never
retried automatically.

## Project layout

| Module | What |
|---|---|
| `core/` | Plain Kotlin/JVM library, no Android: discovery, lock channel, TLS, framing, UDS and KWP/TP2.0, gateway list, fault decoding, safety policy |
| `cli/` | Command-line tool for macOS/Linux/Windows that uses `core/` against a real interface |
| `app/` | Android app (Jetpack Compose) that uses `core/` |
| `tools/` | Python helpers for protocol research (capture decoding, demo data) |
| `docs/` | Protocol description and research notes |

## Building

Requirements: JDK 17 and the Android SDK (command-line tools are enough; Android Studio is
optional). Set `ANDROID_HOME` or create `local.properties` with `sdk.dir=...`.

```sh
./gradlew build ktlintCheck          # everything, plus the Kotlin style check
./gradlew :app:assembleDebug         # Android APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew :cli:installDist           # CLI: cli/build/install/faultline/bin/faultline
```

The app targets Android 10 (API 29) and later.

### Fault code descriptions

Faultline does not ship fault code descriptions. Without them the app still shows every
code with its standard (SAE) form, VAG number and status, just without the text. If you
have a description table of your own, put it at `errors/fault_codes_db.csv`; it is
bundled into your local build only and is ignored by git.

## Using it

### Android app

1. Plug the VNCI into the car's OBD port and switch the ignition on.
2. Open Faultline and tap Connect. The app joins the interface's WiFi
   (default password `12345678`, changeable in Settings) and asks the system for approval once.
3. Scan the car, open a module to see its identification and faults, clear if needed.

A demo mode with recorded data from a real car is available in Settings, so the app can be
tried without an interface.

### Command line

Join the VNCI's WiFi with your computer, then:

```sh
B=cli/build/install/faultline/bin/faultline
$B info                      # interface status: battery voltage, ignition
$B modules                   # module list from the gateway, the bus scan and TP2.0
$B ident --address 17        # identification of one module (17 = instruments)
$B dtc --address 01          # fault codes of one module (01 = engine)
$B clear --address 5F        # clear the fault codes of one module (asks you to type CLEAR)
$B --help                    # all commands and options
```

Every run writes a wire log to `logs/`.

## How the protocol was worked out

The VNCI talks to diagnostic software over TCP, with the diagnostic channel inside TLS. Its
protocol was reconstructed for interoperability by capturing and decrypting the traffic between
the interface and the manufacturer's diagnostic software on a test car, then reimplementing the
client from scratch. No vendor code, keys or databases are included in this project.

- [docs/PROTOCOL.md](docs/PROTOCOL.md): the protocol (discovery, lock channel, TLS, framing,
  links, communication parameters, requests and responses)
- [docs/FINDINGS.md](docs/FINDINGS.md): research notes with the evidence behind each fact

## Disclaimer

Faultline is an independent project, not affiliated with or endorsed by Volkswagen AG, Audi AG
or any interface manufacturer. All trademarks belong to their owners. Diagnostic work on a car
carries risk; the software is provided without warranty of any kind.

## License

[Apache License 2.0](LICENSE)
