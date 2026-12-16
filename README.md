# LiteIME

LiteIME is a keypad-first Android IME for hardware phones. It provides T9-style text entry, symbols and emoji panels, and optional hold-to-talk Deepgram dictation.

## Modules

- `app`: Android IME service, setup screens, Room/DataStore integration, asset generation
- `input-core`: hardware key recognition, keymaps, and IME actions
- `typing-core`: T9 composition, predictive suggestions, and lexicon ranking
- `stt-deepgram`: streaming speech-to-text client for Deepgram

## Build

```bash
./gradlew assembleDebug
```

## Test

```bash
./gradlew test
```

## Repo Notes

- The generated lexicon assets are built from `dictionary-source/` during `preBuild`.
- `local.properties`, build outputs, and IDE state are ignored and should stay out of git.
- No license has been selected yet for the project source. Third-party dictionary attribution is documented in `NOTICE` and `dictionary-source/README.md`.
